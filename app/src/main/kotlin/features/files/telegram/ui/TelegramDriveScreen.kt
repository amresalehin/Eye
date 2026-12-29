package com.amresalehin.emre.files.telegram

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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Audiotrack
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.amresalehin.emre.gallery.home.rememberGalleryFlingBehavior
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.core.ui.EmreTextField
import com.amresalehin.emre.files.explorer.FileEntry
import com.amresalehin.emre.files.explorer.FileExplorerEngine
import com.amresalehin.emre.files.explorer.FileExplorerHardening
import com.amresalehin.emre.files.explorer.FileOpenStrategy
import com.amresalehin.emre.files.explorer.FileViewerMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

internal enum class TelegramDriveTab(val label: String) {
    DRIVE("Drive"),
    MEDIA("Media"),
    STARRED("Starred"),
    TRANSFERS("Transfers"),
    SETTINGS("Settings")
}

private data class FolderNavNode(
    val chatId: Long?,
    val virtualParentId: String,
    val title: String
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TelegramDriveScreen(
    isVisible: Boolean = true,
    onOpenMediaInViewer: (MediaItem, List<MediaItem>) -> Unit,
    onOpenFileInViewer: (FileEntry, FileViewerMode) -> Unit,
    onMessage: (String) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val graph = remember(context) { TelegramDriveGraph.get(context) }
    val repository = graph.driveRepository
    val transferRepo = graph.transferRepository

    val authStep by repository.authStep.collectAsState()
    val authError by repository.authError.collectAsState()
    val isSyncing by repository.isSyncing.collectAsState()
    val transfersMap by transferRepo.transfers.collectAsState()
    val savedChatId by repository.savedMessagesChatIdFlow.collectAsState()

    var activeTab by remember { mutableStateOf(TelegramDriveTab.DRIVE) }
    var searchExpanded by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    val navStack = remember {
        mutableStateListOf(FolderNavNode(chatId = null, virtualParentId = "0", title = "Telegram Drive"))
    }
    val currentNode = navStack.last()

    var selectedIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var showCreateMenu by remember { mutableStateOf(false) }
    var showViewOptionsSheet by remember { mutableStateOf(false) }
    var viewMode by remember {
        mutableStateOf(
            runCatching {
                TelegramViewMode.valueOf(repository.secureStore.getString("tg_view_mode", TelegramViewMode.LIST.name) ?: TelegramViewMode.LIST.name)
            }.getOrDefault(TelegramViewMode.LIST)
        )
    }
    var gridColumns by remember {
        mutableStateOf(repository.secureStore.getInt("tg_grid_cols", 3).coerceIn(2, 4))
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
    val flingBehavior = rememberGalleryFlingBehavior()
    var createFolderMode by remember { mutableStateOf<String?>(null) } // "channel", "virtual", "secure"
    var renameTarget by remember { mutableStateOf<TelegramDriveItem?>(null) }
    var shareTarget by remember { mutableStateOf<TelegramDriveItem.File?>(null) }
    var deleteConfirmItems by remember { mutableStateOf<List<TelegramDriveItem>?>(null) }
    var moveTargets by remember { mutableStateOf<List<TelegramDriveItem.File>?>(null) }

    val items by remember(currentNode, searchQuery, savedChatId) {
        repository.observeItems(currentNode.chatId, currentNode.virtualParentId, searchQuery)
    }.collectAsState(initial = emptyList())

    val allFiles by remember { repository.observeAllFiles() }.collectAsState(initial = emptyList())
    val starredItems by remember { repository.observeStarredItems() }.collectAsState(initial = emptyList())
    val allFolders by remember { repository.observeAllFolders() }.collectAsState(initial = emptyList())

    // ---- File & Folder Launchers ----
    val uploadPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            scope.launch(Dispatchers.IO) {
                uris.forEach { uri ->
                    val copied = copyUriToScopedCache(context, uri)
                    if (copied != null) {
                        repository.uploadFile(
                            filePath = copied.first.absolutePath,
                            originalFileName = copied.second,
                            chatId = currentNode.chatId,
                            virtualFolderId = currentNode.virtualParentId.takeIf { it != "0" },
                            deleteSourceAfter = true,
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

    val exportManifestLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            scope.launch(Dispatchers.IO) {
                runCatching {
                    val json = repository.exportManifestToJson()
                    context.contentResolver.openOutputStream(uri)?.use { it.write(json.toByteArray()) }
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
            scope.launch(Dispatchers.IO) {
                val text = runCatching {
                    context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                }.getOrNull()
                val ok = !text.isNullOrBlank() && repository.importManifestFromJson(text)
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

    fun openCloudFileInEmre(file: TelegramDriveItem.File) {
        val hasLocalCache = !file.localPath.isNullOrEmpty() && File(file.localPath).exists()
        val canStream = !hasLocalCache && !file.isEncrypted && !file.isSplit &&
            (file.isVideo || (file.isAudio && file.size > 5L * 1024L * 1024L))
        if (canStream) {
            onMessage("Streaming ${file.name}...")
            repository.prepareStreamUrl(
                file = file,
                onError = { err -> scope.launch(Dispatchers.Main) { onMessage(err) } },
                onReady = { streamUrl ->
                    scope.launch(Dispatchers.Main) {
                        val streamItem = MediaItem(
                            id = file.id,
                            uri = streamUrl,
                            name = file.name,
                            mimeType = file.mimeType.ifBlank { TelegramDriveFileUtils.getMimeType(file.name) },
                            dateAddedSeconds = (file.createdAt / 1000L).coerceAtLeast(0L),
                            dateTakenMillis = file.createdAt.coerceAtLeast(0L),
                            sizeBytes = file.size,
                            width = 0,
                            height = 0,
                            relativePath = "Telegram Drive",
                            isVideo = true,
                            dateModifiedSeconds = (file.createdAt / 1000L).coerceAtLeast(0L)
                        )
                        onOpenMediaInViewer(streamItem, listOf(streamItem))
                    }
                }
            )
            return
        }

        onMessage("Preparing ${file.name}...")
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

    val visibleItems = remember(items, sortOrder, fileFilter) {
        applyTelegramViewOptions(items, sortOrder, fileFilter)
    }
    val activeTransfersCount = remember(transfersMap) {
        transfersMap.values.count { !TelegramTransferStatus.isTerminal(it.status) }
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
            TelegramDriveAuthView(
                step = authStep,
                error = authError,
                onSaveApi = { id, hash -> repository.saveApiCredentials(id, hash) },
                onSubmitPhone = { repository.submitPhoneNumber(it) },
                onSubmitCode = { repository.submitAuthCode(it) },
                onSubmitPassword = { repository.submitTwoFactorPassword(it) },
                onResetApi = { repository.clearApiCredentials() },
                showResetApi = !repository.hasBuiltInApiCredentials,
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .padding(top = 72.dp)
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .padding(top = 72.dp)
            ) {
                if (activeTab == TelegramDriveTab.DRIVE && navStack.size > 1) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        navStack.forEachIndexed { idx, node ->
                            val isCurrent = idx == navStack.lastIndex
                            MonochromePill(
                                label = node.title,
                                selected = isCurrent,
                                onClick = {
                                    if (!isCurrent) {
                                        while (navStack.size > idx + 1) {
                                            navStack.removeAt(navStack.lastIndex)
                                        }
                                        selectedIds = emptySet()
                                    }
                                }
                            )
                        }
                    }
                }

                when (activeTab) {
                    TelegramDriveTab.DRIVE -> {
                        PullToRefreshBox(
                            isRefreshing = isSyncing,
                            onRefresh = { repository.fetchFiles(currentNode.chatId) },
                            modifier = Modifier.fillMaxSize()
                        ) {
                            if (visibleItems.isEmpty()) {
                                EmptyCenterNotice(
                                    text = if (searchQuery.isNotBlank()) "No matching files" else "Folder is empty"
                                )
                            } else if (viewMode == TelegramViewMode.GRID) {
                                LazyVerticalGrid(
                                    columns = GridCells.Fixed(gridColumns),
                                    flingBehavior = flingBehavior,
                                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 112.dp),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.fillMaxSize()
                                ) {
                                    items(
                                        visibleItems,
                                        key = { "${it.parentChatId}_${it.id}" },
                                        contentType = { if (it is TelegramDriveItem.Folder) "folder" else "file" }
                                    ) { item ->
                                        DriveGridCard(
                                            item = item,
                                            selected = item.id in selectedIds,
                                            onClick = {
                                                if (selectedIds.isNotEmpty()) {
                                                    selectedIds = if (item.id in selectedIds) selectedIds - item.id else selectedIds + item.id
                                                } else {
                                                    when (item) {
                                                        is TelegramDriveItem.Folder -> {
                                                            if (item.isVirtual) {
                                                                navStack.add(
                                                                    FolderNavNode(
                                                                        chatId = currentNode.chatId,
                                                                        virtualParentId = item.virtualId ?: "0",
                                                                        title = item.name
                                                                    )
                                                                )
                                                            } else {
                                                                navStack.add(
                                                                    FolderNavNode(
                                                                        chatId = item.telegramChatId,
                                                                        virtualParentId = "0",
                                                                        title = item.name
                                                                    )
                                                                )
                                                                repository.fetchFiles(item.telegramChatId)
                                                            }
                                                        }
                                                        is TelegramDriveItem.File -> openCloudFileInEmre(item)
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
                                LazyColumn(
                                    modifier = Modifier.fillMaxSize(),
                                    flingBehavior = flingBehavior,
                                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 112.dp),
                                    verticalArrangement = Arrangement.spacedBy(if (viewMode == TelegramViewMode.COMPACT) 6.dp else 8.dp)
                                ) {
                                    items(
                                        visibleItems,
                                        key = { "${it.parentChatId}_${it.id}" },
                                        contentType = { if (it is TelegramDriveItem.Folder) "folder" else "file" }
                                    ) { item ->
                                        DriveItemRow(
                                            item = item,
                                            compact = viewMode == TelegramViewMode.COMPACT,
                                            selected = item.id in selectedIds,
                                            onClick = {
                                                if (selectedIds.isNotEmpty()) {
                                                    selectedIds = if (item.id in selectedIds) {
                                                        selectedIds - item.id
                                                    } else {
                                                        selectedIds + item.id
                                                    }
                                                } else {
                                                    when (item) {
                                                        is TelegramDriveItem.Folder -> {
                                                            if (item.isVirtual && item.virtualId != null) {
                                                                navStack.add(
                                                                    FolderNavNode(
                                                                        chatId = currentNode.chatId,
                                                                        virtualParentId = item.virtualId,
                                                                        title = item.name
                                                                    )
                                                                )
                                                            } else {
                                                                navStack.add(
                                                                    FolderNavNode(
                                                                        chatId = item.telegramChatId,
                                                                        virtualParentId = "0",
                                                                        title = item.name
                                                                    )
                                                                )
                                                                repository.fetchFiles(item.telegramChatId)
                                                            }
                                                        }
                                                        is TelegramDriveItem.File -> openCloudFileInEmre(item)
                                                    }
                                                }
                                            },
                                            onLongClick = {
                                                selectedIds = selectedIds + item.id
                                            },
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
                                            onMove = if (item is TelegramDriveItem.File) { { moveTargets = listOf(item) } } else null,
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
                            }
                        }
                    }

                    TelegramDriveTab.MEDIA -> {
                        val mediaFiles = remember(allFiles) { allFiles.filter { it.isMedia } }
                        if (mediaFiles.isEmpty()) {
                            EmptyCenterNotice("No photos or videos synced")
                        } else {
                            LazyVerticalGrid(
                                columns = GridCells.Fixed(gridColumns),
                                flingBehavior = flingBehavior,
                                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 112.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.fillMaxSize()
                            ) {
                                items(mediaFiles, key = { "${it.parentChatId}_${it.id}" }, contentType = { "media" }) { file ->
                                    Surface(
                                        onClick = { openCloudFileInEmre(file) },
                                        shape = RoundedCornerShape(10.dp),
                                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                                        modifier = Modifier.aspectRatio(1f)
                                    ) {
                                        Box(Modifier.fillMaxSize()) {
                                            val previewSource = file.thumbnailPath ?: file.localPath
                                            if (!previewSource.isNullOrEmpty()) {
                                                val imgReq = remember(previewSource) {
                                                    ImageRequest.Builder(context)
                                                        .data(File(previewSource))
                                                        .size(256)
                                                        .crossfade(120)
                                                        .build()
                                                }
                                                AsyncImage(
                                                    model = imgReq,
                                                    contentDescription = file.name,
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier.fillMaxSize()
                                                )
                                            } else {
                                                Icon(
                                                    imageVector = if (file.isVideo) Icons.Outlined.Videocam else Icons.Outlined.Image,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier
                                                        .align(Alignment.Center)
                                                        .size(28.dp)
                                                )
                                            }
                                            if (file.isVideo || file.isEncrypted) {
                                                Surface(
                                                    shape = CircleShape,
                                                    color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.75f),
                                                    modifier = Modifier
                                                        .align(Alignment.BottomEnd)
                                                        .padding(6.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = if (file.isEncrypted) Icons.Outlined.Lock else Icons.Outlined.Videocam,
                                                        contentDescription = null,
                                                        tint = MaterialTheme.colorScheme.inverseOnSurface,
                                                        modifier = Modifier
                                                            .padding(4.dp)
                                                            .size(14.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    TelegramDriveTab.STARRED -> {
                        if (starredItems.isEmpty()) {
                            EmptyCenterNotice("No starred items")
                        } else {
                            LazyColumn(
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 112.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                items(starredItems, key = { "star_${it.parentChatId}_${it.id}" }) { item ->
                                    DriveItemRow(
                                        item = item,
                                        selected = false,
                                        onClick = {
                                            if (item is TelegramDriveItem.File) {
                                                openCloudFileInEmre(item)
                                            } else if (item is TelegramDriveItem.Folder) {
                                                activeTab = TelegramDriveTab.DRIVE
                                                navStack.add(
                                                    FolderNavNode(
                                                        chatId = if (item.isVirtual) currentNode.chatId else item.telegramChatId,
                                                        virtualParentId = if (item.isVirtual) item.virtualId ?: "0" else "0",
                                                        title = item.name
                                                    )
                                                )
                                            }
                                        },
                                        onLongClick = {},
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
                                        onMove = if (item is TelegramDriveItem.File) { { moveTargets = listOf(item) } } else null,
                                        onRename = { renameTarget = item },
                                        onShare = { if (item is TelegramDriveItem.File) shareTarget = item },
                                        onDelete = { deleteConfirmItems = listOf(item) }
                                    )
                                }
                            }
                        }
                    }

                    TelegramDriveTab.TRANSFERS -> {
                        val list = transfersMap.values.sortedByDescending { it.createdAt }
                        val hasFailed = list.any { TelegramTransferStatus.isFailed(it.status) }
                        Column(Modifier.fillMaxSize()) {
                            if (list.isNotEmpty()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
                                ) {
                                    if (hasFailed) {
                                        MonochromePill(
                                            label = "Retry Failed",
                                            selected = false,
                                            onClick = {
                                                val retried = transferRepo.retryAllFailed()
                                                onMessage(
                                                    if (retried > 0) "Retrying $retried transfer(s)"
                                                    else "No retryable transfers"
                                                )
                                            }
                                        )
                                    }
                                    MonochromePill(
                                        label = "Clear Completed",
                                        selected = false,
                                        onClick = { transferRepo.clearCompleted() }
                                    )
                                }
                            }
                            if (list.isEmpty()) {
                                EmptyCenterNotice("No transfers")
                            } else {
                                LazyColumn(
                                    modifier = Modifier.fillMaxSize(),
                                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 112.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    items(list, key = { it.remoteUniqueId }) { transfer ->
                                        TransferItemCard(
                                            transfer = transfer,
                                            onPause = { transferRepo.pauseTransfer(transfer.remoteUniqueId) },
                                            onResume = {
                                                if (!transferRepo.resumeTransfer(transfer.remoteUniqueId)) {
                                                    onMessage("Cannot resume this transfer")
                                                }
                                            },
                                            onRetry = {
                                                if (!transferRepo.retryTransfer(transfer.remoteUniqueId)) {
                                                    onMessage("Cannot retry this transfer")
                                                }
                                            },
                                            onCancel = { transferRepo.cancelTransfer(transfer.remoteUniqueId) }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    TelegramDriveTab.SETTINGS -> {
                        TelegramDriveSettingsTab(
                            repository = repository,
                            onExportManifest = { exportManifestLauncher.launch("emre-telegram-manifest.json") },
                            onImportManifest = { importManifestLauncher.launch(arrayOf("application/json", "*/*")) },
                            onPickBackupFolder = { backupFolderLauncher.launch(null) },
                            onPickDownloadFolder = { downloadFolderLauncher.launch(null) },
                            onMessage = onMessage
                        )
                    }
                }
            }
        }

        TelegramFloatingTopBar(
            title = topBarTitle,
            isReady = authStep == TelegramAuthStep.READY,
            activeTab = activeTab,
            selectedCount = selectedIds.size,
            canMoveSelected = items.filterIsInstance<TelegramDriveItem.File>().any { it.id in selectedIds },
            searchExpanded = searchExpanded,
            searchQuery = searchQuery,
            onSearchQueryChange = { searchQuery = it },
            onToggleSearch = {
                searchExpanded = !searchExpanded
                if (!searchExpanded) searchQuery = ""
            },
            onNavigateBack = {
                when {
                    selectedIds.isNotEmpty() -> selectedIds = emptySet()
                    searchExpanded -> {
                        searchExpanded = false
                        searchQuery = ""
                    }
                    activeTab != TelegramDriveTab.DRIVE -> activeTab = TelegramDriveTab.DRIVE
                    navStack.size > 1 -> navStack.removeAt(navStack.lastIndex)
                    else -> onBack()
                }
            },
            onMoveSelected = {
                moveTargets = items.filterIsInstance<TelegramDriveItem.File>().filter { it.id in selectedIds }
            },
            onDeleteSelected = {
                deleteConfirmItems = items.filter { it.id in selectedIds }
            },
            onOpenViewOptions = { showViewOptionsSheet = true },
            onSync = { repository.fetchFiles(currentNode.chatId) },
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
                    }
                }
            }

            TelegramFloatingNavigationBar(
                activeTab = activeTab,
                activeTransfersCount = activeTransfersCount,
                onSelectTab = { activeTab = it },
                modifier = Modifier.align(Alignment.BottomCenter)
            )
        }
    }

    if (showViewOptionsSheet) {
        TelegramViewOptionsBottomSheet(
            viewMode = viewMode,
            gridColumns = gridColumns,
            sortOrder = sortOrder,
            filter = fileFilter,
            onSelectViewMode = {
                viewMode = it
                repository.secureStore.saveString("tg_view_mode", it.name)
            },
            onSelectGridColumns = {
                gridColumns = it
                repository.secureStore.saveInt("tg_grid_cols", it)
            },
            onSelectSortOrder = {
                sortOrder = it
                repository.secureStore.saveString("tg_sort_order", it.name)
            },
            onSelectFilter = {
                fileFilter = it
                repository.secureStore.saveString("tg_file_filter", it.name)
            },
            onDismiss = { showViewOptionsSheet = false }
        )
    }

    // ---- Dialogs ----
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
            fileCount = filesToMove.size,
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
}

@Composable
private fun MoveToFolderDialog(
    fileCount: Int,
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
        title = {
            Text(if (fileCount == 1) "Move File" else "Move $fileCount Files")
        },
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
    selected: Boolean,
    compact: Boolean = false,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onDownload: () -> Unit,
    onToggleStar: () -> Unit,
    onMove: (() -> Unit)? = null,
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
                } else if (item is TelegramDriveItem.File && !item.thumbnailPath.isNullOrEmpty()) {
                    val rowContext = LocalContext.current
                    val thumbReq = remember(item.thumbnailPath) {
                        ImageRequest.Builder(rowContext)
                            .data(File(item.thumbnailPath))
                            .size(160)
                            .crossfade(100)
                            .build()
                    }
                    AsyncImage(
                        model = thumbReq,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    val icon = when (item) {
                        is TelegramDriveItem.Folder -> if (item.isSecure) Icons.Outlined.Lock else Icons.Outlined.Folder
                        is TelegramDriveItem.File -> when {
                            item.isImage -> Icons.Outlined.Image
                            item.isVideo -> Icons.Outlined.Videocam
                            item.isAudio -> Icons.Outlined.Audiotrack
                            item.mimeType == "application/pdf" -> Icons.Outlined.PictureAsPdf
                            else -> Icons.Outlined.Description
                        }
                    }
                    Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface)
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
                        append(if (item.isVirtual) "Virtual folder" else "Channel folder")
                        if (item.isSecure) append(" · Encrypted")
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
                    DropdownMenuItem(
                        text = { Text("Save to Downloads") },
                        onClick = { menuExpanded = false; onDownload() }
                    )
                    DropdownMenuItem(
                        text = { Text(if (item.isStarred) "Unstar" else "Star") },
                        onClick = { menuExpanded = false; onToggleStar() }
                    )
                    if (onMove != null) {
                        DropdownMenuItem(
                            text = { Text("Move to…") },
                            leadingIcon = { Icon(Icons.Outlined.DriveFileMove, contentDescription = null) },
                            onClick = { menuExpanded = false; onMove() }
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
private fun TransferItemCard(
    transfer: TelegramTransferInfo,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onRetry: () -> Unit,
    onCancel: () -> Unit
) {
    val isTerminal = TelegramTransferStatus.isTerminal(transfer.status)
    val isPaused = TelegramTransferStatus.isPaused(transfer.status)
    val isFailed = TelegramTransferStatus.isFailed(transfer.status)

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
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
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    if (!isTerminal && !isPaused) {
                        IconButton(onClick = onPause, modifier = Modifier.size(30.dp)) {
                            Icon(Icons.Outlined.Pause, contentDescription = "Pause", modifier = Modifier.size(18.dp))
                        }
                    }
                    if (isPaused) {
                        IconButton(onClick = onResume, modifier = Modifier.size(30.dp)) {
                            Icon(Icons.Outlined.PlayArrow, contentDescription = "Resume", modifier = Modifier.size(18.dp))
                        }
                    }
                    if (isFailed) {
                        IconButton(onClick = onRetry, modifier = Modifier.size(30.dp)) {
                            Icon(Icons.Outlined.Refresh, contentDescription = "Retry", modifier = Modifier.size(18.dp))
                        }
                    }
                    if (!isTerminal) {
                        IconButton(onClick = onCancel, modifier = Modifier.size(30.dp)) {
                            Icon(Icons.Outlined.Close, contentDescription = "Cancel", modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = transfer.status,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "${(transfer.progress * 100).toInt()}% · ${TelegramDriveFileUtils.formatSize(transfer.totalSize)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (!TelegramTransferStatus.isTerminal(transfer.status)) {
                LinearProgressIndicator(
                    progress = { transfer.progress.coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp),
                    color = MaterialTheme.colorScheme.onSurface,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHigh
                )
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
