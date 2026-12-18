package com.amresalehin.emregallery.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CompareArrows
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Notes
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Slideshow
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.SortByAlpha
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.ViewAgenda
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.request.videoFrameMillis
import coil.size.Precision
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.files.FileEntry
import com.amresalehin.emregallery.files.FileExplorerEngine
import com.amresalehin.emregallery.files.FileExplorerHardening
import com.amresalehin.emregallery.files.FileOpenStrategy
import com.amresalehin.emregallery.rclone.RcloneAbout
import com.amresalehin.emregallery.rclone.RcloneActiveTransfer
import com.amresalehin.emregallery.rclone.RcloneConfigStep
import com.amresalehin.emregallery.rclone.RcloneEngine
import com.amresalehin.emregallery.rclone.RcloneEntry
import com.amresalehin.emregallery.rclone.RcloneProviderPreset
import com.amresalehin.emregallery.rclone.RcloneProviderPresets
import com.amresalehin.emregallery.rclone.RcloneRemote
import com.amresalehin.emregallery.rclone.RcloneSavedTask
import com.amresalehin.emregallery.rclone.RcloneServeInstance
import com.amresalehin.emregallery.rclone.RcloneServeManager
import com.amresalehin.emregallery.rclone.RcloneTaskDirection
import com.amresalehin.emregallery.rclone.RcloneTransferManager
import com.amresalehin.emregallery.rclone.RcloneTransferMode
import com.amresalehin.emregallery.rclone.RcloneVersionInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

private enum class RcloneTab(val label: String, val icon: ImageVector) {
    REMOTES("Remotes", RcloneIcons.RcloneLogo),
    TRANSFERS("Tasks", Icons.Default.CompareArrows),
    CONFIG("Config", Icons.Default.Description),
    RPC("RPC", Icons.Default.Tune)
}

private enum class RcloneSortOrder(val label: String) {
    NAME_ASC("Name (A–Z)"),
    NAME_DESC("Name (Z–A)"),
    SIZE_DESC("Size (Largest)"),
    MODIFIED_DESC("Modified (Newest)")
}

private sealed interface RcloneRoute {
    data object Root : RcloneRoute
    data class RemoteBrowser(val remote: RcloneRemote, val path: String = "") : RcloneRoute
    data class RemoteDetails(val remote: RcloneRemote) : RcloneRoute
    data object AddProviderPicker : RcloneRoute
    data class ConfigureProvider(
        val preset: RcloneProviderPreset,
        val editingRemoteName: String? = null,
        val initialParams: Map<String, String> = emptyMap()
    ) : RcloneRoute
    data class EditTask(
        val existing: RcloneSavedTask? = null,
        val prefillRemoteName: String? = null,
        val prefillRemotePath: String = ""
    ) : RcloneRoute
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RcloneScreen(
    localStorageRoot: String,
    isVisible: Boolean = true,
    onOpenMediaInViewer: (MediaItem, List<MediaItem>) -> Unit,
    onOpenFileInViewer: (FileEntry, FileViewerMode) -> Unit,
    onMessage: (String) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val transferState by RcloneTransferManager.state.collectAsState()
    val activeServers by RcloneServeManager.servers.collectAsState()

    var route by remember { mutableStateOf<RcloneRoute>(RcloneRoute.Root) }
    var activeTab by remember { mutableStateOf(RcloneTab.REMOTES) }
    var searchQuery by remember { mutableStateOf("") }
    var isAvailable by remember { mutableStateOf(true) }
    var versionInfo by remember { mutableStateOf<RcloneVersionInfo?>(null) }
    var remotes by remember { mutableStateOf<List<RcloneRemote>>(emptyList()) }
    var savedTasks by remember { mutableStateOf<List<RcloneSavedTask>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var isRefreshingDirectory by remember { mutableStateOf(false) }
    var directoryLoadJob by remember { mutableStateOf<Job?>(null) }
    var directoryLoadSeq by remember { mutableStateOf(0L) }
    var prefetchJob by remember { mutableStateOf<Job?>(null) }
    var prewarmJob by remember { mutableStateOf<Job?>(null) }
    var openFileJob by remember { mutableStateOf<Job?>(null) }
    var openingSeq by remember { mutableStateOf(0L) }
    var openingFileName by remember { mutableStateOf<String?>(null) }
    var openingProgressBytes by remember { mutableStateOf(0L) }
    var openingTotalBytes by remember { mutableStateOf(0L) }

    // Remote browser state
    var entries by remember { mutableStateOf<List<RcloneEntry>>(emptyList()) }
    var sortOrder by remember { mutableStateOf(RcloneSortOrder.NAME_ASC) }
    var isGridView by remember { mutableStateOf(false) }
    var showSortMenu by remember { mutableStateOf(false) }
    var selectedEntryPaths by remember { mutableStateOf<Set<String>>(emptySet()) }
    var browserFabExpanded by remember { mutableStateOf(false) }
    var propertiesSheetEntry by remember { mutableStateOf<RcloneEntry?>(null) }

    // Config editor & Round Sync import/export state
    var configText by remember { mutableStateOf("") }
    var savedConfigText by remember { mutableStateOf("") }
    var savingConfig by remember { mutableStateOf(false) }
    var pendingImportUri by remember { mutableStateOf<Uri?>(null) }

    // RPC console state
    var rpcMethod by remember { mutableStateOf("core/version") }
    var rpcPayload by remember { mutableStateOf("{}") }
    var rpcOutput by remember { mutableStateOf("") }
    var rpcRunning by remember { mutableStateOf(false) }

    // Lightweight action dialogs (rename, new folder, delete confirm only)
    var showNewFolderDialog by remember { mutableStateOf(false) }
    var renameTargetEntry by remember { mutableStateOf<RcloneEntry?>(null) }
    var pendingDeleteRemote by remember { mutableStateOf<RcloneRemote?>(null) }
    var pendingDeleteEntry by remember { mutableStateOf<RcloneEntry?>(null) }
    var pendingBatchDelete by remember { mutableStateOf(false) }

    fun loadRemotes() {
        scope.launch {
            isLoading = remotes.isEmpty()
            val available = withContext(Dispatchers.IO) {
                RcloneEngine.isAvailable(context)
            }
            isAvailable = available
            coroutineScope {
                val tasksDeferred = async(Dispatchers.IO) { RcloneEngine.loadSavedTasks(context) }
                val configDeferred = async(Dispatchers.IO) { RcloneEngine.readConfigText(context) }
                val versionDeferred = if (available) async { RcloneEngine.getVersion(context) } else null
                val remotesDeferred = if (available) async { RcloneEngine.listRemotes(context) } else null

                if (remotesDeferred != null) {
                    remotesDeferred.await()
                        .onSuccess { loadedRemotes ->
                            remotes = loadedRemotes
                            prewarmJob?.cancel()
                            prewarmJob = scope.launch(Dispatchers.IO) {
                                RcloneEngine.prewarmRemotes(context, loadedRemotes)
                            }
                        }
                        .onFailure { onMessage(it.message ?: "Failed to load remotes") }
                }
                if (versionDeferred != null) {
                    versionInfo = versionDeferred.await()
                }
                savedTasks = tasksDeferred.await()
                val loadedConfig = configDeferred.await()
                configText = loadedConfig
                savedConfigText = loadedConfig
            }
            isLoading = false
        }
    }

    fun loadRemoteDirectory(remote: RcloneRemote, path: String, forceRefresh: Boolean = false) {
        val cleanPath = RcloneEngine.normalizeSubPath(path)
        val sameLocation = (route as? RcloneRoute.RemoteBrowser)?.let {
            it.remote.name == remote.name && it.path == cleanPath
        } == true
        route = RcloneRoute.RemoteBrowser(remote, cleanPath)
        searchQuery = ""
        selectedEntryPaths = emptySet()
        browserFabExpanded = false

        val loadSeq = directoryLoadSeq + 1L
        directoryLoadSeq = loadSeq
        directoryLoadJob?.cancel()
        prefetchJob?.cancel()

        fun scheduleSubdirPrefetch(loaded: List<RcloneEntry>) {
            prefetchJob?.cancel()
            if (loaded.any { it.isDir }) {
                prefetchJob = scope.launch(Dispatchers.IO) {
                    RcloneEngine.prefetchSubdirectories(context, remote.name, loaded)
                }
            }
        }

        val wantModTime = sortOrder == RcloneSortOrder.MODIFIED_DESC
        val memCached = if (!forceRefresh) RcloneEngine.getCachedEntries(remote.name, cleanPath) else null
        val memSatisfiesSort = memCached != null && (!wantModTime || memCached.entries.none { !it.isDir && it.modTime.isBlank() })
        if (memCached != null) {
            entries = memCached.entries
            isLoading = false
            if (memCached.isFresh && memSatisfiesSort) {
                isRefreshingDirectory = false
                scheduleSubdirPrefetch(memCached.entries)
                return
            }
            isRefreshingDirectory = true
        } else if (forceRefresh && sameLocation && entries.isNotEmpty()) {
            isLoading = false
            isRefreshingDirectory = true
        } else {
            entries = emptyList()
            isLoading = true
            isRefreshingDirectory = false
        }

        directoryLoadJob = scope.launch {
            try {
                var effectiveCached = memCached
                if (!forceRefresh && effectiveCached == null) {
                    val diskCached = withContext(Dispatchers.IO) {
                        RcloneEngine.getCachedEntries(remote.name, cleanPath, context)
                    }
                    if (diskCached != null && loadSeq == directoryLoadSeq) {
                        effectiveCached = diskCached
                        entries = diskCached.entries
                        isLoading = false
                        val diskSatisfiesSort = !wantModTime || diskCached.entries.none { !it.isDir && it.modTime.isBlank() }
                        if (diskCached.isFresh && diskSatisfiesSort) {
                            isRefreshingDirectory = false
                            scheduleSubdirPrefetch(diskCached.entries)
                            return@launch
                        }
                        isRefreshingDirectory = true
                    }
                }
                RcloneEngine.listEntries(
                    context = context,
                    remoteName = remote.name,
                    remotePath = cleanPath,
                    forceRefresh = forceRefresh || effectiveCached != null,
                    includeModTime = wantModTime
                )
                    .onSuccess { loaded ->
                        if (loadSeq == directoryLoadSeq) {
                            entries = loaded
                            scheduleSubdirPrefetch(loaded)
                        }
                    }
                    .onFailure {
                        if (loadSeq == directoryLoadSeq) {
                            onMessage(it.message ?: "Failed to list ${remote.name}:/$cleanPath")
                        }
                    }
            } finally {
                if (loadSeq == directoryLoadSeq) {
                    isLoading = false
                    isRefreshingDirectory = false
                }
            }
        }
    }

    fun openEditRemote(remote: RcloneRemote) {
        scope.launch {
            val preset = RcloneProviderPresets.ALL.firstOrNull { it.type.equals(remote.type, ignoreCase = true) }
                ?: RcloneProviderPreset(
                    type = remote.type,
                    displayName = remote.type.uppercase(Locale.ROOT),
                    defaultRemoteName = remote.name,
                    category = "Custom"
                )
            val params = RcloneEngine.getRemoteConfig(context, remote.name).getOrDefault(emptyMap())
            route = RcloneRoute.ConfigureProvider(
                preset = preset,
                editingRemoteName = remote.name,
                initialParams = params
            )
        }
    }

    fun runSavedTask(task: RcloneSavedTask) {
        val cleanSub = RcloneEngine.normalizeSubPath(task.remotePath)
        val remoteFs = "${RcloneEngine.normalizeRemoteFs(task.remoteName)}$cleanSub"
        RcloneTransferManager.startFolderTransfer(
            context = context,
            mode = task.mode,
            localFolder = task.localPath,
            remoteFsPath = remoteFs,
            direction = task.direction,
            resync = task.mode == RcloneTransferMode.BISYNC && task.bisyncResync,
            onFinished = { res ->
                res.onSuccess { msg -> onMessage("${task.title}: $msg") }
                    .onFailure { err -> onMessage(err.message ?: "${task.title} failed") }
            }
        )
        onMessage("Started ${task.title}")
    }

    fun cancelOpeningFile() {
        openingSeq += 1L
        openFileJob?.cancel()
        openFileJob = null
        openingFileName = null
        openingProgressBytes = 0L
        openingTotalBytes = 0L
    }

    fun streamRemoteMedia(
        remote: RcloneRemote,
        target: RcloneEntry,
        orderedEntries: List<RcloneEntry> = entries
    ) {
        openingSeq += 1L
        val seq = openingSeq
        openFileJob?.cancel()
        openingFileName = target.name
        openingProgressBytes = 0L
        openingTotalBytes = 0L
        openFileJob = scope.launch {
            try {
                val serverRes = RcloneServeManager.ensureHttpServer(context, remote.name)
                if (seq != openingSeq) return@launch
                serverRes
                    .onSuccess { server ->
                        val (targetItem, list) = withContext(Dispatchers.Default) {
                            val allMedia = orderedEntries.filter { it.isStreamableMedia }
                            val targetIdx = allMedia.indexOfFirst { it.path == target.path }
                            val windowed = if (allMedia.size > 200 && targetIdx >= 0) {
                                val start = (targetIdx - 100).coerceAtLeast(0)
                                val end = (start + 200).coerceAtMost(allMedia.size)
                                allMedia.subList(start, end)
                            } else {
                                allMedia.take(200)
                            }
                            val mapped = windowed.map { RcloneServeManager.toStreamMediaItem(server, it) }
                            val item = RcloneServeManager.toStreamMediaItem(server, target)
                            val finalList = if (mapped.any { it.uri == item.uri }) mapped else listOf(item)
                            item to finalList
                        }
                        if (seq == openingSeq) {
                            openingFileName = null
                            onOpenMediaInViewer(targetItem, list)
                        }
                    }
                    .onFailure { err ->
                        if (seq == openingSeq) {
                            openingFileName = null
                            onMessage(err.message ?: "Failed to start local stream")
                        }
                    }
            } catch (ce: CancellationException) {
                throw ce
            } finally {
                if (seq == openingSeq) {
                    openingFileName = null
                    openingProgressBytes = 0L
                    openingTotalBytes = 0L
                }
            }
        }
    }

    fun openRemoteFile(
        remote: RcloneRemote,
        entry: RcloneEntry,
        forceExternal: Boolean = false,
        orderedEntries: List<RcloneEntry> = entries
    ) {
        if (entry.isDir) {
            cancelOpeningFile()
            loadRemoteDirectory(remote, entry.path)
            return
        }
        if (entry.isStreamableMedia && !forceExternal) {
            streamRemoteMedia(remote, entry, orderedEntries)
            return
        }
        openingSeq += 1L
        val seq = openingSeq
        openFileJob?.cancel()
        openingFileName = entry.name
        openingProgressBytes = 0L
        openingTotalBytes = entry.size.coerceAtLeast(0L)
        openFileJob = scope.launch {
            try {
                val cachedFileRes = RcloneEngine.openRemoteFileToPreviewCache(
                    context = context,
                    remoteName = remote.name,
                    entry = entry,
                    onProgress = { downloaded, total ->
                        if (seq == openingSeq) {
                            openingProgressBytes = downloaded
                            if (total > 0L) openingTotalBytes = total
                        }
                    }
                )
                if (seq != openingSeq) return@launch
                openingFileName = null
                openingProgressBytes = 0L
                openingTotalBytes = 0L
                cachedFileRes
                    .onSuccess { file ->
                        val fileEntry = withContext(Dispatchers.IO) {
                            FileExplorerEngine.toFileEntry(file)
                        }
                        if (seq != openingSeq) return@onSuccess
                        if (forceExternal) {
                            if (!FileExplorerEngine.openWithSystemApp(context, fileEntry)) {
                                onMessage("No app found to open ${entry.name}")
                            }
                            return@onSuccess
                        }
                        when (FileExplorerHardening.resolveOpenStrategy(fileEntry)) {
                            FileOpenStrategy.GALLERY_VIEWER -> {
                                val localItem = MediaItem(
                                    id = file.absolutePath.hashCode().toLong(),
                                    uri = Uri.fromFile(file).toString(),
                                    name = entry.name,
                                    mimeType = fileEntry.mimeType.ifBlank { entry.mimeType.ifBlank { "image/*" } },
                                    dateAddedSeconds = (file.lastModified() / 1000L).coerceAtLeast(0L),
                                    dateTakenMillis = file.lastModified().coerceAtLeast(0L),
                                    sizeBytes = file.length(),
                                    width = 0,
                                    height = 0,
                                    relativePath = "${remote.name}:/${entry.path.substringBeforeLast('/', "")}",
                                    isVideo = entry.isVideo,
                                    dateModifiedSeconds = (file.lastModified() / 1000L).coerceAtLeast(0L)
                                )
                                onOpenMediaInViewer(localItem, listOf(localItem))
                            }
                            FileOpenStrategy.PDF_VIEWER,
                            FileOpenStrategy.GANDER_VIEWER -> onOpenFileInViewer(fileEntry, FileViewerMode.DOCUMENT)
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
                    .onFailure { err ->
                        if (seq == openingSeq) {
                            onMessage(err.message ?: "Failed to open ${entry.name}")
                        }
                    }
            } catch (ce: CancellationException) {
                throw ce
            } finally {
                if (seq == openingSeq) {
                    openingFileName = null
                    openingProgressBytes = 0L
                    openingTotalBytes = 0L
                }
            }
        }
    }

    fun copyText(label: String, text: String, toast: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
        onMessage(toast)
    }

    fun executeImportUri(uri: Uri, merge: Boolean) {
        scope.launch {
            isLoading = true
            RcloneEngine.importFromUri(context, uri, merge)
                .onSuccess { summary ->
                    RcloneServeManager.stopAll(context)
                    val count = summary.remoteNames.size
                    val taskPart = if (summary.importedTaskCount > 0) " and ${summary.importedTaskCount} task(s)" else ""
                    val action = if (summary.merged) "Merged" else "Imported"
                    onMessage("$action $count remote(s)$taskPart — ready to use")
                    route = RcloneRoute.Root
                    activeTab = RcloneTab.REMOTES
                    loadRemotes()
                }
                .onFailure { err ->
                    isLoading = false
                    onMessage(err.message ?: "Failed to import config file")
                }
        }
    }

    val importFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            if (remotes.isEmpty() && configText.isBlank()) {
                executeImportUri(uri, merge = false)
            } else {
                pendingImportUri = uri
            }
        }
    }

    val exportConfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                RcloneEngine.exportConfigToUri(context, uri)
                    .onSuccess { onMessage("Exported rclone.conf") }
                    .onFailure { onMessage(it.message ?: "Failed to export rclone.conf") }
            }
        }
    }

    val exportZipLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                RcloneEngine.exportBackupZipToUri(context, uri)
                    .onSuccess { onMessage("Exported full backup (.zip)") }
                    .onFailure { onMessage(it.message ?: "Failed to export backup zip") }
            }
        }
    }

    fun launchImportFilePicker() {
        importFileLauncher.launch(arrayOf("*/*"))
    }

    LaunchedEffect(Unit) {
        loadRemotes()
    }

    // Dedicated full-screen Round Sync subscreens
    when (val currentRoute = route) {
        is RcloneRoute.AddProviderPicker -> {
            RcloneAddProviderScreen(
                isVisible = isVisible,
                onSelectProvider = { preset ->
                    route = RcloneRoute.ConfigureProvider(preset)
                },
                onImportConfig = { launchImportFilePicker() },
                onBack = { route = RcloneRoute.Root }
            )
            return
        }

        is RcloneRoute.ConfigureProvider -> {
            RcloneConfigureProviderScreen(
                preset = currentRoute.preset,
                editingRemoteName = currentRoute.editingRemoteName,
                initialParams = currentRoute.initialParams,
                isVisible = isVisible,
                onBack = {
                    route = if (currentRoute.editingRemoteName != null) {
                        RcloneRoute.Root
                    } else {
                        RcloneRoute.AddProviderPicker
                    }
                },
                onImportConfig = { launchImportFilePicker() },
                onMessage = onMessage,
                onCompleted = { savedName ->
                    val wasEdit = currentRoute.editingRemoteName != null
                    route = RcloneRoute.Root
                    activeTab = RcloneTab.REMOTES
                    onMessage(if (wasEdit) "Updated $savedName" else "Added remote $savedName")
                    loadRemotes()
                }
            )
            return
        }

        is RcloneRoute.RemoteDetails -> {
            RcloneRemoteDetailsScreen(
                remote = currentRoute.remote,
                activeServe = activeServers[currentRoute.remote.name],
                isVisible = isVisible,
                onBrowse = { loadRemoteDirectory(currentRoute.remote, "") },
                onEdit = { openEditRemote(currentRoute.remote) },
                onNewTask = {
                    route = RcloneRoute.EditTask(
                        existing = null,
                        prefillRemoteName = currentRoute.remote.name,
                        prefillRemotePath = ""
                    )
                },
                onToggleStream = {
                    scope.launch {
                        val serving = activeServers[currentRoute.remote.name]
                        if (serving != null) {
                            RcloneServeManager.stopRemoteServer(context, currentRoute.remote.name)
                            onMessage("Stopped local stream for ${currentRoute.remote.name}")
                        } else {
                            RcloneServeManager.ensureHttpServer(context, currentRoute.remote.name)
                                .onSuccess { onMessage("Serving ${currentRoute.remote.name} at http://${it.addr}") }
                                .onFailure { onMessage(it.message ?: "Failed to start stream") }
                        }
                    }
                },
                onCopyUrl = { url -> copyText("Rclone Serve URL", url, "Copied stream URL") },
                onDelete = {
                    route = RcloneRoute.Root
                    pendingDeleteRemote = currentRoute.remote
                },
                onBack = { route = RcloneRoute.Root }
            )
            return
        }

        is RcloneRoute.EditTask -> {
            RcloneEditTaskScreen(
                remotes = remotes,
                localStorageRoot = localStorageRoot,
                existingTask = currentRoute.existing,
                prefillRemoteName = currentRoute.prefillRemoteName,
                prefillRemotePath = currentRoute.prefillRemotePath,
                isVisible = isVisible,
                onSave = { task, runImmediately ->
                    val updated = if (savedTasks.any { it.id == task.id }) {
                        savedTasks.map { if (it.id == task.id) task else it }
                    } else {
                        listOf(task) + savedTasks
                    }
                    savedTasks = updated
                    RcloneEngine.saveTasks(context, updated)
                    route = RcloneRoute.Root
                    activeTab = RcloneTab.TRANSFERS
                    if (runImmediately) {
                        runSavedTask(task)
                    } else {
                        onMessage("Saved task ${task.title}")
                    }
                },
                onBack = {
                    route = RcloneRoute.Root
                    activeTab = RcloneTab.TRANSFERS
                }
            )
            return
        }

        else -> Unit
    }

    val browserRoute = route as? RcloneRoute.RemoteBrowser
    val activeRemote = browserRoute?.remote
    val currentRemotePath = browserRoute?.path.orEmpty()
    val inSelectionMode = activeRemote != null && selectedEntryPaths.isNotEmpty()

    BackHandler(enabled = isVisible && activeRemote != null) {
        if (browserFabExpanded) {
            browserFabExpanded = false
            return@BackHandler
        }
        if (selectedEntryPaths.isNotEmpty()) {
            selectedEntryPaths = emptySet()
            return@BackHandler
        }
        val remote = activeRemote ?: return@BackHandler
        if (currentRemotePath.isNotEmpty()) {
            loadRemoteDirectory(remote, currentRemotePath.substringBeforeLast('/', ""))
        } else {
            cancelOpeningFile()
            directoryLoadSeq += 1L
            directoryLoadJob?.cancel()
            prefetchJob?.cancel()
            isLoading = false
            isRefreshingDirectory = false
            route = RcloneRoute.Root
            entries = emptyList()
            searchQuery = ""
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            openFileJob?.cancel()
        }
    }

    val currentRemoteServer = activeRemote?.let { activeServers[it.name] }
    val hasPreviewableEntries = remember(entries) { entries.any { it.isImage || it.isVideo } }
    LaunchedEffect(activeRemote?.name, hasPreviewableEntries) {
        val remote = activeRemote ?: return@LaunchedEffect
        if (hasPreviewableEntries && activeServers[remote.name] == null) {
            RcloneServeManager.ensureHttpServer(context, remote.name)
        }
    }
    val showBottomBar = activeRemote == null

    val topTitle = when {
        inSelectionMode -> "${selectedEntryPaths.size} selected"
        activeRemote != null -> {
            val sub = currentRemotePath.substringAfterLast('/')
            if (sub.isNotBlank()) sub else activeRemote.name
        }
        activeTab == RcloneTab.REMOTES -> "Rclone"
        else -> activeTab.label
    }
    val topSubtitle = when {
        inSelectionMode -> activeRemote?.name
        activeRemote != null && currentRemoteServer != null ->
            "${activeRemote.name}:/$currentRemotePath · Streaming"
        activeRemote != null -> "${activeRemote.name}:/$currentRemotePath"
        activeTab == RcloneTab.REMOTES && versionInfo != null -> "${remotes.size} remotes · ${versionInfo!!.version}"
        activeTab == RcloneTab.TRANSFERS -> "${savedTasks.size} saved tasks"
        !isAvailable -> "Runtime not built"
        else -> null
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .testTag("rclone_screen"),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            FileToolFloatingTopBar(
                title = topTitle,
                subtitle = topSubtitle,
                onBack = {
                    if (inSelectionMode) {
                        selectedEntryPaths = emptySet()
                    } else if (activeRemote != null) {
                        if (currentRemotePath.isNotEmpty()) {
                            loadRemoteDirectory(activeRemote, currentRemotePath.substringBeforeLast('/', ""))
                        } else {
                            cancelOpeningFile()
                            directoryLoadSeq += 1L
                            directoryLoadJob?.cancel()
                            prefetchJob?.cancel()
                            isLoading = false
                            isRefreshingDirectory = false
                            route = RcloneRoute.Root
                            entries = emptyList()
                            searchQuery = ""
                        }
                    } else {
                        onBack()
                    }
                },
                searchQuery = if (!inSelectionMode && (activeRemote != null || activeTab == RcloneTab.REMOTES)) searchQuery else null,
                onSearchQueryChange = if (!inSelectionMode && (activeRemote != null || activeTab == RcloneTab.REMOTES)) { q -> searchQuery = q } else null,
                searchPlaceholder = if (activeRemote != null) "Search files…" else "Search remotes…",
                actions = {
                    when {
                        inSelectionMode && activeRemote != null -> {
                            IconButton(onClick = {
                                selectedEntryPaths = if (selectedEntryPaths.size == entries.size) {
                                    emptySet()
                                } else {
                                    entries.map { it.path }.toSet()
                                }
                            }) {
                                Icon(Icons.Default.SelectAll, contentDescription = "Select all", tint = MaterialTheme.colorScheme.onSurface)
                            }
                            IconButton(onClick = {
                                val selectedFiles = entries.filter { !it.isDir && it.path in selectedEntryPaths }
                                if (selectedFiles.isEmpty()) {
                                    onMessage("Select files to download")
                                } else {
                                    val dstDir = File(localStorageRoot, "Download/Rclone/${activeRemote.name}")
                                    RcloneTransferManager.startDownloadFiles(
                                        context = context,
                                        remoteName = activeRemote.name,
                                        files = selectedFiles,
                                        localDestDir = dstDir,
                                        onFinished = { res ->
                                            res.onSuccess { onMessage(it) }
                                                .onFailure { onMessage(it.message ?: "Download failed") }
                                        }
                                    )
                                    selectedEntryPaths = emptySet()
                                    val label = if (selectedFiles.size == 1) selectedFiles.first().name else "${selectedFiles.size} files"
                                    onMessage("Downloading $label…")
                                }
                            }) {
                                Icon(Icons.Default.Download, contentDescription = "Download selected", tint = MaterialTheme.colorScheme.onSurface)
                            }
                            IconButton(onClick = { pendingBatchDelete = true }) {
                                Icon(Icons.Default.Delete, contentDescription = "Delete selected", tint = MaterialTheme.colorScheme.onSurface)
                            }
                        }

                        activeRemote != null -> {
                            if (currentRemoteServer != null) {
                                IconButton(onClick = {
                                    scope.launch {
                                        RcloneServeManager.stopRemoteServer(context, activeRemote.name)
                                        onMessage("Stopped local stream for ${activeRemote.name}")
                                    }
                                }) {
                                    Icon(Icons.Default.Stop, contentDescription = "Stop local stream", tint = MaterialTheme.colorScheme.onSurface)
                                }
                            }
                            Box {
                                IconButton(onClick = { showSortMenu = true }) {
                                    Icon(Icons.Default.SortByAlpha, contentDescription = "Sort", tint = MaterialTheme.colorScheme.onSurface)
                                }
                                DropdownMenu(expanded = showSortMenu, onDismissRequest = { showSortMenu = false }) {
                                    RcloneSortOrder.entries.forEach { order ->
                                        DropdownMenuItem(
                                            text = { Text(order.label) },
                                            trailingIcon = if (sortOrder == order) {
                                                { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                                            } else null,
                                            onClick = {
                                                sortOrder = order
                                                showSortMenu = false
                                                if (order == RcloneSortOrder.MODIFIED_DESC &&
                                                    activeRemote != null &&
                                                    entries.any { !it.isDir && it.modTime.isBlank() }
                                                ) {
                                                    loadRemoteDirectory(activeRemote, currentRemotePath, forceRefresh = true)
                                                }
                                            }
                                        )
                                    }
                                }
                            }
                            IconButton(onClick = { isGridView = !isGridView }) {
                                Icon(
                                    imageVector = if (isGridView) Icons.Default.ViewAgenda else Icons.Default.GridView,
                                    contentDescription = if (isGridView) "List view" else "Grid view",
                                    tint = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            IconButton(onClick = { loadRemoteDirectory(activeRemote, currentRemotePath, forceRefresh = true) }) {
                                Icon(Icons.Default.Refresh, contentDescription = "Refresh", tint = MaterialTheme.colorScheme.onSurface)
                            }
                        }

                        else -> {
                            IconButton(onClick = { loadRemotes() }) {
                                Icon(Icons.Default.Refresh, contentDescription = "Refresh", tint = MaterialTheme.colorScheme.onSurface)
                            }
                        }
                    }
                }
            )
        },
        bottomBar = {
            if (showBottomBar) {
                RcloneBottomNavigationBar(
                    activeTab = activeTab,
                    onSelectTab = { activeTab = it },
                    modifier = Modifier
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                )
            }
        },
        floatingActionButton = {
            when {
                activeRemote != null && !inSelectionMode -> {
                    // Round Sync–style FAB Speed Dial inside File Explorer
                    Column(
                        horizontalAlignment = Alignment.End,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.navigationBarsPadding()
                    ) {
                        AnimatedVisibility(visible = browserFabExpanded) {
                            Column(
                                horizontalAlignment = Alignment.End,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                RcloneSpeedDialItem(
                                    label = if (currentRemoteServer != null) "Stop HTTP serve" else "Serve via HTTP",
                                    icon = if (currentRemoteServer != null) Icons.Default.Stop else Icons.Default.Language,
                                    onClick = {
                                        browserFabExpanded = false
                                        scope.launch {
                                            if (currentRemoteServer != null) {
                                                RcloneServeManager.stopRemoteServer(context, activeRemote.name)
                                                onMessage("Stopped HTTP server for ${activeRemote.name}")
                                            } else {
                                                RcloneServeManager.ensureHttpServer(context, activeRemote.name)
                                                    .onSuccess { copyText("Serve URL", "http://${it.addr}", "Serving at http://${it.addr} (copied)") }
                                                    .onFailure { onMessage(it.message ?: "Failed to start serve") }
                                            }
                                        }
                                    }
                                )
                                RcloneSpeedDialItem(
                                    label = "Sync this folder",
                                    icon = Icons.Default.CompareArrows,
                                    onClick = {
                                        browserFabExpanded = false
                                        route = RcloneRoute.EditTask(
                                            existing = null,
                                            prefillRemoteName = activeRemote.name,
                                            prefillRemotePath = currentRemotePath
                                        )
                                    }
                                )
                                RcloneSpeedDialItem(
                                    label = "New folder",
                                    icon = Icons.Default.CreateNewFolder,
                                    onClick = {
                                        browserFabExpanded = false
                                        showNewFolderDialog = true
                                    }
                                )
                            }
                        }
                        FloatingActionButton(
                            onClick = { browserFabExpanded = !browserFabExpanded },
                            shape = RoundedCornerShape(18.dp),
                            containerColor = MaterialTheme.colorScheme.inverseSurface,
                            contentColor = MaterialTheme.colorScheme.inverseOnSurface
                        ) {
                            Icon(
                                imageVector = if (browserFabExpanded) Icons.Default.Close else Icons.Default.Add,
                                contentDescription = "Folder actions"
                            )
                        }
                    }
                }

                activeRemote == null && activeTab == RcloneTab.REMOTES -> {
                    FloatingActionButton(
                        onClick = { route = RcloneRoute.AddProviderPicker },
                        shape = RoundedCornerShape(18.dp),
                        containerColor = MaterialTheme.colorScheme.inverseSurface,
                        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                        modifier = Modifier.testTag("rclone_add_remote_button")
                    ) {
                        Icon(Icons.Default.Add, contentDescription = "Add remote")
                    }
                }

                activeRemote == null && activeTab == RcloneTab.TRANSFERS -> {
                    FloatingActionButton(
                        onClick = {
                            if (remotes.isEmpty()) {
                                onMessage("Add a remote first")
                            } else {
                                route = RcloneRoute.EditTask(existing = null, prefillRemoteName = remotes.first().name)
                            }
                        },
                        shape = RoundedCornerShape(18.dp),
                        containerColor = MaterialTheme.colorScheme.inverseSurface,
                        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                        modifier = Modifier.testTag("rclone_add_task_button")
                    ) {
                        Icon(Icons.Default.Add, contentDescription = "New sync task")
                    }
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            transferState.activeTransfer?.let { active ->
                RcloneActiveTransferBanner(
                    transfer = active,
                    onCancel = { RcloneTransferManager.cancelActiveJob(context) },
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                )
            }

            if (!isAvailable && activeTab != RcloneTab.CONFIG) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.ErrorOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "libemre_rclone.so unavailable",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Run scripts/build_rclone_android.sh before assembling to bundle Rclone.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            when {
                activeRemote != null -> {
                    RcloneBreadcrumbBar(
                        remoteName = activeRemote.name,
                        currentPath = currentRemotePath,
                        onNavigate = { targetPath -> loadRemoteDirectory(activeRemote, targetPath) }
                    )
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
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = { cancelOpeningFile() },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Cancel opening",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }

                    val filteredSorted = remember(entries, searchQuery, sortOrder) {
                        val q = searchQuery.trim()
                        if (q.isEmpty() && sortOrder == RcloneSortOrder.NAME_ASC) {
                            entries
                        } else {
                            val base = if (q.isEmpty()) entries else entries.filter { it.name.contains(q, ignoreCase = true) }
                            val comparator = when (sortOrder) {
                                RcloneSortOrder.NAME_ASC -> compareByDescending<RcloneEntry> { it.isDir }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
                                RcloneSortOrder.NAME_DESC -> compareByDescending<RcloneEntry> { it.isDir }.thenByDescending(String.CASE_INSENSITIVE_ORDER) { it.name }
                                RcloneSortOrder.SIZE_DESC -> compareByDescending<RcloneEntry> { it.isDir }.thenByDescending { it.size }
                                RcloneSortOrder.MODIFIED_DESC -> compareByDescending<RcloneEntry> { it.isDir }.thenByDescending { it.modTime }
                            }
                            base.sortedWith(comparator)
                        }
                    }

                    fun toggleSelection(entry: RcloneEntry) {
                        selectedEntryPaths = if (entry.path in selectedEntryPaths) {
                            selectedEntryPaths - entry.path
                        } else {
                            selectedEntryPaths + entry.path
                        }
                    }

                    if (isLoading) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(strokeWidth = 2.dp)
                        }
                    } else if (filteredSorted.isEmpty()) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Folder,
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
                    } else {
                        val gridState = remember(activeRemote.name, currentRemotePath) { LazyGridState() }
                        val listState = remember(activeRemote.name, currentRemotePath) { LazyListState() }

                        LaunchedEffect(activeRemote.name, currentRemotePath, isGridView, filteredSorted) {
                            if (filteredSorted.none { it.isDir }) return@LaunchedEffect
                            snapshotFlow {
                                val visible = if (isGridView) {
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

                        if (isGridView) {
                            LazyVerticalGrid(
                                columns = GridCells.Fixed(2),
                                state = gridState,
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 92.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                itemsIndexed(filteredSorted, key = { index, it -> "${it.isDir}:${it.path}:$index" }) { _, entry ->
                                    val selected = entry.path in selectedEntryPaths
                                    RcloneEntryGridCard(
                                        entry = entry,
                                        serveInstance = currentRemoteServer,
                                        selected = selected,
                                        inSelectionMode = inSelectionMode,
                                        onClick = {
                                            if (inSelectionMode) {
                                                toggleSelection(entry)
                                            } else {
                                                openRemoteFile(activeRemote, entry, orderedEntries = filteredSorted)
                                            }
                                        },
                                        onLongClick = { toggleSelection(entry) },
                                        onMore = { propertiesSheetEntry = entry }
                                    )
                                }
                            }
                        } else {
                            LazyColumn(
                                state = listState,
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 92.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                            itemsIndexed(filteredSorted, key = { index, it -> "${it.isDir}:${it.path}:$index" }) { _, entry ->
                                val selected = entry.path in selectedEntryPaths
                                RcloneEntryRow(
                                    entry = entry,
                                    serveInstance = currentRemoteServer,
                                    selected = selected,
                                    inSelectionMode = inSelectionMode,
                                    onClick = {
                                        if (inSelectionMode) {
                                            toggleSelection(entry)
                                        } else {
                                            openRemoteFile(activeRemote, entry, orderedEntries = filteredSorted)
                                        }
                                    },
                                    onLongClick = { toggleSelection(entry) },
                                    onStream = if (!inSelectionMode && entry.isStreamableMedia) {
                                        { streamRemoteMedia(activeRemote, entry, orderedEntries = filteredSorted) }
                                    } else null,
                                    onMore = { propertiesSheetEntry = entry }
                                )
                            }
                        }
                        }
                    }
                }

                activeTab == RcloneTab.REMOTES -> {
                    val filteredRemotes = remember(remotes, searchQuery) {
                        val q = searchQuery.trim().lowercase(Locale.ROOT)
                        if (q.isEmpty()) remotes
                        else remotes.filter {
                            it.name.lowercase(Locale.ROOT).contains(q) ||
                                it.type.lowercase(Locale.ROOT).contains(q)
                        }
                    }
                    if (isLoading) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(strokeWidth = 2.dp)
                        }
                    } else if (filteredRemotes.isEmpty()) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(24.dp),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier.size(64.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = RcloneIcons.RcloneLogo,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(30.dp)
                                    )
                                }
                            }
                            Spacer(Modifier.height(14.dp))
                            Text(
                                text = "No remotes yet",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "Connect Google Drive, OneDrive, Dropbox, S3, NAS, or import rclone.conf",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.height(16.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Button(
                                    onClick = { route = RcloneRoute.AddProviderPicker },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.inverseSurface,
                                        contentColor = MaterialTheme.colorScheme.inverseOnSurface
                                    )
                                ) {
                                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Add Remote")
                                }
                                OutlinedButton(onClick = { launchImportFilePicker() }) {
                                    Text("Import Config")
                                }
                            }
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 92.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            items(filteredRemotes, key = { it.name }) { remote ->
                                val isServing = activeServers.containsKey(remote.name)
                                RcloneRemoteCard(
                                    remote = remote,
                                    isServing = isServing,
                                    onOpen = { loadRemoteDirectory(remote, "") },
                                    onDetails = { route = RcloneRoute.RemoteDetails(remote) },
                                    onEdit = { openEditRemote(remote) },
                                    onNewTask = {
                                        route = RcloneRoute.EditTask(existing = null, prefillRemoteName = remote.name)
                                    },
                                    onToggleStream = {
                                        scope.launch {
                                            if (isServing) {
                                                RcloneServeManager.stopRemoteServer(context, remote.name)
                                                onMessage("Stopped local stream for ${remote.name}")
                                            } else {
                                                RcloneServeManager.ensureHttpServer(context, remote.name)
                                                    .onSuccess { onMessage("Serving ${remote.name} at http://${it.addr}") }
                                                    .onFailure { onMessage(it.message ?: "Failed to start stream") }
                                            }
                                        }
                                    },
                                    onDelete = { pendingDeleteRemote = remote }
                                )
                            }
                        }
                    }
                }

                activeTab == RcloneTab.TRANSFERS -> {
                    if (savedTasks.isEmpty()) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(24.dp),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier.size(64.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Default.CompareArrows,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(30.dp)
                                    )
                                }
                            }
                            Spacer(Modifier.height(14.dp))
                            Text(
                                text = "No sync tasks",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "Create reusable Copy, Sync, or Bisync tasks between device folders and remotes",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.height(16.dp))
                            Button(
                                enabled = remotes.isNotEmpty(),
                                onClick = {
                                    route = RcloneRoute.EditTask(
                                        existing = null,
                                        prefillRemoteName = remotes.firstOrNull()?.name
                                    )
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.inverseSurface,
                                    contentColor = MaterialTheme.colorScheme.inverseOnSurface
                                )
                            ) {
                                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Create Task")
                            }
                            transferState.lastStatusMessage?.let { status ->
                                Spacer(Modifier.height(14.dp))
                                Text(
                                    text = status,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 92.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            transferState.lastStatusMessage?.let { status ->
                                item(key = "last_transfer_status") {
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = MaterialTheme.colorScheme.surfaceContainer,
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = status,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(12.dp)
                                        )
                                    }
                                }
                            }
                            items(savedTasks, key = { it.id }) { task ->
                                RcloneSavedTaskCard(
                                    task = task,
                                    isBusy = transferState.activeTransfer != null,
                                    onRun = { runSavedTask(task) },
                                    onEdit = { route = RcloneRoute.EditTask(existing = task) },
                                    onDelete = {
                                        val updated = savedTasks.filterNot { it.id == task.id }
                                        savedTasks = updated
                                        RcloneEngine.saveTasks(context, updated)
                                        onMessage("Removed task ${task.title}")
                                    }
                                )
                            }
                        }
                    }
                }

                activeTab == RcloneTab.CONFIG -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (activeServers.isNotEmpty()) {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = "Active Local HTTP Serves (${activeServers.size})",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    activeServers.values.forEach { srv ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Column(Modifier.weight(1f)) {
                                                Text(srv.remoteName, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                                                Text(
                                                    "http://${srv.addr}",
                                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            IconButton(
                                                onClick = { copyText("Serve URL", "http://${srv.addr}", "Copied stream URL") },
                                                modifier = Modifier.size(34.dp)
                                            ) {
                                                Icon(Icons.Default.ContentCopy, contentDescription = "Copy URL", modifier = Modifier.size(16.dp))
                                            }
                                            IconButton(
                                                onClick = {
                                                    scope.launch {
                                                        RcloneServeManager.stopRemoteServer(context, srv.remoteName)
                                                        onMessage("Stopped ${srv.remoteName} serve")
                                                    }
                                                },
                                                modifier = Modifier.size(34.dp)
                                            ) {
                                                Icon(Icons.Default.Stop, contentDescription = "Stop", modifier = Modifier.size(18.dp))
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Column {
                                    Text(
                                        text = "Import & Export Backup",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = "Select an rclone.conf or Round Sync .zip backup to auto-configure remotes and tasks immediately.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Button(
                                    onClick = { launchImportFilePicker() },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.inverseSurface,
                                        contentColor = MaterialTheme.colorScheme.inverseOnSurface
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(Icons.Default.Folder, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("Import rclone.conf / .zip")
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedButton(
                                        enabled = configText.isNotBlank(),
                                        onClick = { exportConfLauncher.launch("rclone.conf") },
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Default.Description, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Export .conf")
                                    }
                                    OutlinedButton(
                                        enabled = configText.isNotBlank() || savedTasks.isNotEmpty(),
                                        onClick = { exportZipLauncher.launch("emre-rclone-backup.zip") },
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Default.Archive, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Export .zip")
                                    }
                                }
                            }
                        }

                        val hasConfigChanges = configText != savedConfigText
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    val pasted = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
                                    if (!pasted.isNullOrBlank()) {
                                        configText = if (configText.isBlank()) pasted else "$configText\n\n$pasted"
                                        onMessage("Pasted into rclone.conf — tap Save Changes to apply")
                                    } else {
                                        onMessage("Clipboard is empty")
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Paste")
                            }
                            OutlinedButton(
                                enabled = configText.isNotBlank(),
                                onClick = { copyText("rclone.conf", configText, "Copied rclone.conf") },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Copy")
                            }
                        }
                        OutlinedTextField(
                            value = configText,
                            onValueChange = { configText = it },
                            label = { Text(if (hasConfigChanges) "rclone.conf (unsaved changes)" else "rclone.conf") },
                            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                enabled = !savingConfig,
                                onClick = {
                                    scope.launch {
                                        val reloaded = RcloneEngine.readConfigText(context)
                                        configText = reloaded
                                        savedConfigText = reloaded
                                        onMessage("Reloaded rclone.conf")
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(if (hasConfigChanges) "Discard" else "Reload")
                            }
                            Button(
                                enabled = !savingConfig && hasConfigChanges,
                                onClick = {
                                    savingConfig = true
                                    scope.launch {
                                        RcloneEngine.writeConfigText(context, configText)
                                            .onSuccess {
                                                RcloneServeManager.stopAll(context)
                                                savedConfigText = configText
                                                savingConfig = false
                                                onMessage("Saved rclone.conf")
                                                loadRemotes()
                                            }
                                            .onFailure {
                                                savingConfig = false
                                                onMessage(it.message ?: "Failed to save config")
                                            }
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.inverseSurface,
                                    contentColor = MaterialTheme.colorScheme.inverseOnSurface
                                ),
                                modifier = Modifier.weight(1f)
                            ) {
                                if (savingConfig) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.inverseOnSurface
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text("Saving…")
                                } else {
                                    Text(if (hasConfigChanges) "Save Changes" else "Saved")
                                }
                            }
                        }
                    }
                }

                activeTab == RcloneTab.RPC -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        val quickMethods = remember {
                            listOf("core/version", "config/listremotes", "config/oauthstatus", "serve/list", "core/stats")
                        }
                        FileToolScrollableChoicePillRow(
                            options = quickMethods,
                            selectedOption = rpcMethod.takeIf { it in quickMethods },
                            labelFor = { it },
                            onSelect = {
                                rpcMethod = it
                                rpcPayload = "{}"
                            }
                        )
                        OutlinedTextField(
                            value = rpcMethod,
                            onValueChange = { rpcMethod = it },
                            label = { Text("RC Method") },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = rpcPayload,
                            onValueChange = { rpcPayload = it },
                            label = { Text("JSON Input") },
                            minLines = 3,
                            maxLines = 5,
                            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                enabled = !rpcRunning && rpcMethod.isNotBlank(),
                                onClick = {
                                    scope.launch {
                                        rpcRunning = true
                                        val res = RcloneEngine.runRawRpc(context, rpcMethod, rpcPayload)
                                        val formatted = runCatching {
                                            JSONObject(res.output).toString(2)
                                        }.getOrDefault(res.output)
                                        rpcOutput = "HTTP ${res.status}\n$formatted"
                                        rpcRunning = false
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.inverseSurface,
                                    contentColor = MaterialTheme.colorScheme.inverseOnSurface
                                ),
                                modifier = Modifier.weight(1f)
                            ) {
                                if (rpcRunning) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.inverseOnSurface
                                    )
                                } else {
                                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                }
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    when {
                                        rpcRunning -> "Running…"
                                        rpcMethod.isBlank() -> "Enter RC Method"
                                        else -> "Execute RPC"
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (rpcOutput.isNotBlank()) {
                                OutlinedButton(
                                    onClick = { copyText("Rclone RPC", rpcOutput, "Copied RPC output") }
                                ) {
                                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                        ) {
                            Text(
                                text = rpcOutput.ifBlank { "{}" },
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState())
                                    .padding(12.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    // Round Sync–style File Properties & Actions Bottom Sheet
    propertiesSheetEntry?.let { entry ->
        val remote = activeRemote
        if (remote != null) {
            ModalBottomSheet(
                onDismissRequest = { propertiesSheetEntry = null },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                containerColor = MaterialTheme.colorScheme.surfaceContainer
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.size(44.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(entryIconFor(entry), contentDescription = null, modifier = Modifier.size(22.dp))
                            }
                        }
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = entry.name,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${remote.name}:/${entry.path}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        if (!entry.isDir && entry.size >= 0L) {
                            Text("Size: ${formatBytes(entry.size)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (entry.mimeType.isNotBlank()) {
                            Text(entry.mimeType, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

                    if (!entry.isDir) {
                        RcloneSheetActionRow(
                            label = if (entry.isStreamableMedia) "Stream in viewer" else "Open directly",
                            icon = if (entry.isStreamableMedia) Icons.Default.PlayCircle else Icons.Default.Visibility
                        ) {
                            propertiesSheetEntry = null
                            openRemoteFile(remote, entry, forceExternal = false)
                        }
                        RcloneSheetActionRow("Open with another app", Icons.Default.Language) {
                            propertiesSheetEntry = null
                            openRemoteFile(remote, entry, forceExternal = true)
                        }
                    }
                    if (!entry.isDir) {
                        RcloneSheetActionRow("Download to device", Icons.Default.Download) {
                            propertiesSheetEntry = null
                            val dstDir = File(localStorageRoot, "Download/Rclone/${remote.name}")
                            RcloneTransferManager.startDownloadFile(
                                context = context,
                                remoteName = remote.name,
                                remotePath = entry.path,
                                localDestDir = dstDir,
                                fileName = entry.name,
                                onFinished = { res ->
                                    res.onSuccess { onMessage("Saved to Download/Rclone/${remote.name}/${entry.name}") }
                                        .onFailure { onMessage(it.message ?: "Download failed") }
                                }
                            )
                            onMessage("Downloading ${entry.name}…")
                        }
                        RcloneSheetActionRow("Rename", Icons.Default.Edit) {
                            propertiesSheetEntry = null
                            renameTargetEntry = entry
                        }
                    }
                    RcloneSheetActionRow("Create public link", Icons.Default.Share) {
                        propertiesSheetEntry = null
                        scope.launch {
                            RcloneEngine.publicLink(context, remote.name, entry.path)
                                .onSuccess { url -> copyText("Public Link", url, "Copied public link") }
                                .onFailure { err -> onMessage(err.message ?: "Public link unsupported on this remote") }
                        }
                    }
                    RcloneSheetActionRow("Delete", Icons.Default.Delete) {
                        propertiesSheetEntry = null
                        pendingDeleteEntry = entry
                    }
                    Spacer(Modifier.height(12.dp))
                }
            }
        }
    }

    if (showNewFolderDialog && activeRemote != null) {
        var folderName by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showNewFolderDialog = false },
            title = { Text("New Folder") },
            text = {
                OutlinedTextField(
                    value = folderName,
                    onValueChange = { folderName = it },
                    label = { Text("Folder name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                val cleanFolderName = folderName.trim()
                val validFolderName = cleanFolderName.isNotEmpty() &&
                    cleanFolderName != "." &&
                    cleanFolderName != ".." &&
                    !cleanFolderName.contains('/') &&
                    !cleanFolderName.contains('\\')
                TextButton(
                    enabled = validFolderName,
                    onClick = {
                        val targetRemote = activeRemote
                        val targetParent = currentRemotePath
                        val target = listOf(targetParent, cleanFolderName)
                            .filter { it.isNotEmpty() }
                            .joinToString("/")
                        showNewFolderDialog = false
                        scope.launch {
                            RcloneEngine.mkdir(context, targetRemote.name, target)
                                .onSuccess {
                                    onMessage("Created $cleanFolderName")
                                    val cur = route as? RcloneRoute.RemoteBrowser
                                    if (cur != null && cur.remote.name == targetRemote.name && cur.path == targetParent) {
                                        loadRemoteDirectory(targetRemote, targetParent, forceRefresh = true)
                                    }
                                }
                                .onFailure { onMessage(it.message ?: "Failed to create folder") }
                        }
                    }
                ) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { showNewFolderDialog = false }) { Text("Cancel") }
            }
        )
    }

    renameTargetEntry?.let { entry ->
        val remote = activeRemote
        if (remote != null) {
            var newName by remember(entry) { mutableStateOf(entry.name) }
            AlertDialog(
                onDismissRequest = { renameTargetEntry = null },
                title = { Text("Rename") },
                text = {
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it },
                        label = { Text("New name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                },
                confirmButton = {
                    val cleanNewName = newName.trim()
                    val validNewName = cleanNewName.isNotEmpty() &&
                        cleanNewName != "." &&
                        cleanNewName != ".." &&
                        !cleanNewName.contains('/') &&
                        !cleanNewName.contains('\\') &&
                        cleanNewName != entry.name
                    TextButton(
                        enabled = validNewName,
                        onClick = {
                            val targetParent = currentRemotePath
                            val parent = entry.path.substringBeforeLast('/', "")
                            val dstPath = listOf(parent, cleanNewName).filter { it.isNotEmpty() }.joinToString("/")
                            val fs = RcloneEngine.normalizeRemoteFs(remote.name)
                            renameTargetEntry = null
                            scope.launch {
                                RcloneEngine.moveFile(context, fs, entry.path, fs, dstPath)
                                    .onSuccess {
                                        onMessage("Renamed to $cleanNewName")
                                        val cur = route as? RcloneRoute.RemoteBrowser
                                        if (cur != null && cur.remote.name == remote.name && cur.path == targetParent) {
                                            loadRemoteDirectory(remote, targetParent, forceRefresh = true)
                                        }
                                    }
                                    .onFailure { onMessage(it.message ?: "Rename failed") }
                            }
                        }
                    ) { Text("Rename") }
                },
                dismissButton = {
                    TextButton(onClick = { renameTargetEntry = null }) { Text("Cancel") }
                }
            )
        }
    }

    pendingImportUri?.let { uri ->
        AlertDialog(
            onDismissRequest = { pendingImportUri = null },
            title = { Text("Import Configuration") },
            text = {
                Text(
                    "You already have remotes configured. Merge will keep your existing remotes and add or update the imported ones; Replace will overwrite your current config."
                )
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = {
                        pendingImportUri = null
                        executeImportUri(uri, merge = false)
                    }) { Text("Replace") }
                    Button(
                        onClick = {
                            pendingImportUri = null
                            executeImportUri(uri, merge = true)
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.inverseSurface,
                            contentColor = MaterialTheme.colorScheme.inverseOnSurface
                        )
                    ) { Text("Merge") }
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingImportUri = null }) { Text("Cancel") }
            }
        )
    }

    pendingDeleteRemote?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeleteRemote = null },
            title = { Text("Delete ${target.name}?") },
            text = { Text("Removes ${target.name} from rclone.conf. Cloud files are not deleted.") },
            confirmButton = {
                TextButton(onClick = {
                    pendingDeleteRemote = null
                    scope.launch {
                        RcloneServeManager.stopRemoteServer(context, target.name)
                        RcloneEngine.deleteRemote(context, target.name)
                            .onSuccess {
                                onMessage("Removed ${target.name}")
                                loadRemotes()
                            }
                            .onFailure { onMessage(it.message ?: "Failed to remove remote") }
                    }
                }) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteRemote = null }) { Text("Cancel") }
            }
        )
    }

    pendingDeleteEntry?.let { entry ->
        AlertDialog(
            onDismissRequest = { pendingDeleteEntry = null },
            title = { Text("Delete ${entry.name}?") },
            text = { Text("Permanently deletes this ${if (entry.isDir) "folder" else "file"} on ${activeRemote?.name}.") },
            confirmButton = {
                TextButton(onClick = {
                    pendingDeleteEntry = null
                    if (activeRemote != null) {
                        val targetRemote = activeRemote
                        val targetParent = currentRemotePath
                        scope.launch {
                            val res = if (entry.isDir) {
                                RcloneEngine.purgeDir(context, targetRemote.name, entry.path)
                            } else {
                                RcloneEngine.deleteFile(context, targetRemote.name, entry.path)
                            }
                            res.onSuccess {
                                onMessage("Deleted ${entry.name}")
                                val cur = route as? RcloneRoute.RemoteBrowser
                                if (cur != null && cur.remote.name == targetRemote.name && cur.path == targetParent) {
                                    loadRemoteDirectory(targetRemote, targetParent, forceRefresh = true)
                                }
                            }.onFailure { onMessage(it.message ?: "Delete failed") }
                        }
                    }
                }) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteEntry = null }) { Text("Cancel") }
            }
        )
    }

    if (pendingBatchDelete && activeRemote != null) {
        val targets = entries.filter { it.path in selectedEntryPaths }
        AlertDialog(
            onDismissRequest = { pendingBatchDelete = false },
            title = { Text("Delete ${targets.size} items?") },
            text = { Text("Permanently deletes the selected items on ${activeRemote.name}.") },
            confirmButton = {
                TextButton(onClick = {
                    val targetRemote = activeRemote
                    val targetParent = currentRemotePath
                    pendingBatchDelete = false
                    selectedEntryPaths = emptySet()
                    scope.launch {
                        var deleted = 0
                        targets.forEach { item ->
                            val res = if (item.isDir) {
                                RcloneEngine.purgeDir(context, targetRemote.name, item.path)
                            } else {
                                RcloneEngine.deleteFile(context, targetRemote.name, item.path)
                            }
                            if (res.isSuccess) deleted++
                        }
                        onMessage("Deleted $deleted of ${targets.size} items")
                        val cur = route as? RcloneRoute.RemoteBrowser
                        if (cur != null && cur.remote.name == targetRemote.name && cur.path == targetParent) {
                            loadRemoteDirectory(targetRemote, targetParent, forceRefresh = true)
                        }
                    }
                }) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { pendingBatchDelete = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun RcloneSheetActionRow(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(20.dp))
        Text(label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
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

/**
 * Floating capsule bottom navigation bar matching Emre Gallery's monochrome [TreeBottomNavigationBar] design.
 */
@Composable
private fun RcloneBottomNavigationBar(
    activeTab: RcloneTab,
    onSelectTab: (RcloneTab) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 6.dp,
        shadowElevation = 10.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = modifier
            .fillMaxWidth()
            .height(64.dp)
            .testTag("rclone_bottom_navigation_bar")
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            RcloneTab.entries.forEach { tab ->
                val selected = activeTab == tab
                val interactionSource = remember { MutableInteractionSource() }
                val isPressed by interactionSource.collectIsPressedAsState()
                val scale by animateFloatAsState(
                    targetValue = if (isPressed) 0.94f else 1.0f,
                    animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessHigh),
                    label = "rclone_nav_item_press"
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                        }
                        .clip(RoundedCornerShape(20.dp))
                        .clickable(
                            interactionSource = interactionSource,
                            indication = ripple(bounded = true, radius = 32.dp),
                            onClick = { onSelectTab(tab) }
                        )
                        .padding(vertical = 4.dp)
                        .testTag("rclone_nav_${tab.label.lowercase(Locale.ROOT)}"),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                            modifier = Modifier
                                .height(30.dp)
                                .width(if (selected) 52.dp else 36.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = tab.icon,
                                    contentDescription = tab.label,
                                    tint = if (selected) {
                                        MaterialTheme.colorScheme.onSecondaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = tab.label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = if (selected) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

private fun providerIconFor(type: String): ImageVector = RcloneIcons.forProvider(type)

private fun displayNameForRemoteType(type: String): String =
    RcloneProviderPresets.ALL.firstOrNull { it.type.equals(type, ignoreCase = true) }?.displayName
        ?: type.uppercase(Locale.ROOT)

@Composable
private fun RcloneRemoteCard(
    remote: RcloneRemote,
    isServing: Boolean,
    onOpen: () -> Unit,
    onDetails: () -> Unit,
    onEdit: () -> Unit,
    onNewTask: () -> Unit,
    onToggleStream: () -> Unit,
    onDelete: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        onClick = onOpen,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.size(44.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = providerIconFor(remote.type),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text = remote.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = displayNameForRemoteType(remote.type),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                    if (isServing) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.inverseSurface
                        ) {
                            Text(
                                text = "SERVING",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.inverseOnSurface,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                            )
                        }
                    }
                }
            }
            Box {
                IconButton(onClick = { menuExpanded = true }) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = "Remote actions",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false }
                ) {
                    DropdownMenuItem(
                        text = { Text("Browse files") },
                        onClick = { menuExpanded = false; onOpen() }
                    )
                    DropdownMenuItem(
                        text = { Text("Details & storage") },
                        onClick = { menuExpanded = false; onDetails() }
                    )
                    DropdownMenuItem(
                        text = { Text("Edit remote") },
                        onClick = { menuExpanded = false; onEdit() }
                    )
                    DropdownMenuItem(
                        text = { Text("New sync task") },
                        onClick = { menuExpanded = false; onNewTask() }
                    )
                    DropdownMenuItem(
                        text = { Text(if (isServing) "Stop HTTP serve" else "Serve via HTTP") },
                        onClick = { menuExpanded = false; onToggleStream() }
                    )
                    DropdownMenuItem(
                        text = { Text("Delete remote") },
                        onClick = { menuExpanded = false; onDelete() }
                    )
                }
            }
        }
    }
}

@Composable
private fun RcloneSavedTaskCard(
    task: RcloneSavedTask,
    isBusy: Boolean,
    onRun: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.size(42.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.CompareArrows,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = task.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${task.mode.label} · ${task.direction.label}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
                Text(
                    text = "${File(task.localPath).name.ifBlank { task.localPath }} ↔ ${task.remoteName}:/${task.remotePath}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(enabled = !isBusy, onClick = onRun) {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = "Run task",
                    tint = if (isBusy) MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f) else MaterialTheme.colorScheme.onSurface
                )
            }
            Box {
                IconButton(onClick = { menuExpanded = true }) {
                    Icon(Icons.Default.MoreVert, contentDescription = "Task options", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                    DropdownMenuItem(text = { Text("Run now") }, enabled = !isBusy, onClick = { menuExpanded = false; onRun() })
                    DropdownMenuItem(text = { Text("Edit task") }, onClick = { menuExpanded = false; onEdit() })
                    DropdownMenuItem(text = { Text("Delete task") }, onClick = { menuExpanded = false; onDelete() })
                }
            }
        }
    }
}

@Composable
private fun RcloneBreadcrumbBar(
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

private fun entryIconFor(entry: RcloneEntry): ImageVector {
    if (entry.isDir) return Icons.Default.Folder
    if (entry.isVideo) return Icons.Default.Videocam
    if (entry.isImage) return Icons.Default.Image
    val ext = entry.name.substringAfterLast('.', "").lowercase(Locale.ROOT)
    val mime = entry.mimeType.lowercase(Locale.ROOT)
    return when {
        entry.isAudio -> Icons.Default.Audiotrack
        ext == "pdf" || mime == "application/pdf" -> Icons.Default.PictureAsPdf
        ext in setOf("xls", "xlsx", "ods", "csv", "tsv") ||
            mime.contains("spreadsheet") || mime.contains("excel") || mime == "text/csv" ->
            Icons.Default.TableChart
        ext in setOf("ppt", "pptx", "odp", "key") ||
            mime.contains("presentation") || mime.contains("powerpoint") ->
            Icons.Default.Slideshow
        ext in setOf("epub", "mobi", "azw", "azw3", "fb2", "djvu", "cbz", "cbr") ||
            mime == "application/epub+zip" ->
            Icons.Default.MenuBook
        ext in setOf("doc", "docx", "odt", "rtf", "pages", "md", "markdown") ||
            mime.contains("wordprocessing") || mime.contains("msword") ||
            mime.contains("google-apps.document") ->
            Icons.Default.Description
        ext in setOf(
            "kt", "kts", "java", "py", "js", "jsx", "ts", "tsx", "c", "cpp", "h", "hpp",
            "cs", "go", "rs", "swift", "dart", "rb", "php", "json", "xml", "yaml", "yml",
            "toml", "html", "htm", "css", "scss", "sh", "bash", "ps1", "bat", "sql", "gradle", "tex"
        ) -> Icons.Default.Code
        ext in setOf("txt", "log", "ini", "cfg", "conf", "env", "properties", "srt", "vtt") ||
            mime.startsWith("text/") ->
            Icons.Default.Notes
        ext in setOf("apk", "apks", "xapk", "aab") ||
            mime == "application/vnd.android.package-archive" ->
            Icons.Default.Apps
        ext in setOf("zip", "rar", "7z", "tar", "gz", "bz2", "xz", "zst", "tgz") ->
            Icons.Default.Archive
        else -> Icons.Default.InsertDriveFile
    }
}

private const val MAX_PREVIEW_IMAGE_BYTES = 25L * 1024L * 1024L
private const val MAX_PREVIEW_VIDEO_BYTES = 512L * 1024L * 1024L

private fun canLoadRemotePreview(entry: RcloneEntry, serveInstance: RcloneServeInstance?): Boolean {
    if (serveInstance == null || entry.isDir) return false
    return when {
        entry.isImage -> entry.size <= 0L || entry.size <= MAX_PREVIEW_IMAGE_BYTES
        entry.isVideo -> entry.size <= 0L || entry.size <= MAX_PREVIEW_VIDEO_BYTES
        else -> false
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
private fun RcloneEntryRow(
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
                    Icon(
                        imageVector = when {
                            selected -> Icons.Default.CheckBox
                            inSelectionMode -> Icons.Default.CheckBoxOutlineBlank
                            else -> entryIconFor(entry)
                        },
                        contentDescription = null,
                        tint = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp)
                    )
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
                    overflow = TextOverflow.Ellipsis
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
                        maxLines = 1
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
                    Icon(Icons.Default.MoreVert, contentDescription = "Properties", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RcloneEntryGridCard(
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
                                    Icons.Default.MoreVert,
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
                        overflow = TextOverflow.Ellipsis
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
                            Icon(
                                imageVector = when {
                                    selected -> Icons.Default.CheckBox
                                    inSelectionMode -> Icons.Default.CheckBoxOutlineBlank
                                    else -> entryIconFor(entry)
                                },
                                contentDescription = null,
                                tint = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                    if (!inSelectionMode) {
                        IconButton(onClick = onMore, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Default.MoreVert, contentDescription = "Properties", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                        }
                    }
                }
                Text(
                    text = entry.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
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

@Composable
private fun RcloneActiveTransferBanner(
    transfer: RcloneActiveTransfer,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = transfer.label,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val detail = buildString {
                        if (transfer.totalBytes > 0L) {
                            append(formatBytes(transfer.bytes))
                            append(" / ")
                            append(formatBytes(transfer.totalBytes))
                        } else if (transfer.totalTransfers > 0) {
                            append("${transfer.transfers}/${transfer.totalTransfers} files")
                        } else {
                            append("Preparing…")
                        }
                        if (transfer.speedBytesPerSec > 1.0) {
                            append(" · ")
                            append(formatBytes(transfer.speedBytesPerSec.toLong()))
                            append("/s")
                        }
                    }
                    Text(
                        text = detail,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }
                IconButton(onClick = onCancel, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Default.Stop, contentDescription = "Cancel transfer", tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(18.dp))
                }
            }
            if (transfer.totalBytes > 0L || transfer.totalTransfers > 0) {
                LinearProgressIndicator(
                    progress = { transfer.fraction },
                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape)
                )
            } else {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape)
                )
            }
        }
    }
}

/**
 * Full-screen Round Sync–style Remote Details & Storage Quota subscreen.
 */
@Composable
private fun RcloneRemoteDetailsScreen(
    remote: RcloneRemote,
    activeServe: com.amresalehin.emregallery.rclone.RcloneServeInstance?,
    isVisible: Boolean = true,
    onBrowse: () -> Unit,
    onEdit: () -> Unit,
    onNewTask: () -> Unit,
    onToggleStream: () -> Unit,
    onCopyUrl: (String) -> Unit,
    onDelete: () -> Unit,
    onBack: () -> Unit
) {
    BackHandler(enabled = isVisible, onBack = onBack)
    val context = LocalContext.current
    var about by remember(remote) { mutableStateOf<RcloneAbout?>(null) }
    var loadingAbout by remember(remote) { mutableStateOf(true) }
    var aboutError by remember(remote) { mutableStateOf<String?>(null) }
    var refreshNonce by remember(remote) { mutableStateOf(0) }

    LaunchedEffect(remote, refreshNonce) {
        loadingAbout = true
        aboutError = null
        RcloneEngine.about(context, remote.name)
            .onSuccess { about = it }
            .onFailure { aboutError = it.message }
        loadingAbout = false
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .testTag("rclone_remote_details_screen"),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            FileToolFloatingTopBar(
                title = remote.name,
                subtitle = displayNameForRemoteType(remote.type),
                onBack = onBack
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Storage quota card
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(providerIconFor(remote.type), contentDescription = null, modifier = Modifier.size(18.dp))
                            Text("Storage Quota", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        }
                        if (!loadingAbout) {
                            IconButton(
                                onClick = { refreshNonce += 1 },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    Icons.Default.Refresh,
                                    contentDescription = "Refresh quota",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                    when {
                        loadingAbout -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                Text("Fetching storage info…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        aboutError != null -> {
                            Text(
                                text = aboutError ?: "Quota not supported by this provider",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        about != null -> {
                            val total = about!!.total ?: 0L
                            val used = about!!.used ?: 0L
                            if (total > 0L) {
                                val frac = (used.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                                LinearProgressIndicator(
                                    progress = { frac },
                                    modifier = Modifier.fillMaxWidth().height(8.dp).clip(CircleShape)
                                )
                            }
                            about!!.used?.let { Text("Used: ${formatBytes(it)}", style = MaterialTheme.typography.bodySmall) }
                            about!!.free?.let { Text("Free: ${formatBytes(it)}", style = MaterialTheme.typography.bodySmall) }
                            about!!.total?.let { Text("Total: ${formatBytes(it)}", style = MaterialTheme.typography.bodySmall) }
                            about!!.trashed?.let { Text("Trash: ${formatBytes(it)}", style = MaterialTheme.typography.bodySmall) }
                            if (about!!.total == null && about!!.used == null && about!!.free == null) {
                                Text("This remote does not report storage quota.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }

            // Local HTTP serve card
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Local HTTP Stream", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    if (activeServe != null) {
                        Text(
                            text = "http://${activeServe.addr}",
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(
                                onClick = { onCopyUrl("http://${activeServe.addr}") },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Copy URL")
                            }
                            FilledTonalButton(
                                onClick = onToggleStream,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Stop Serve")
                            }
                        }
                    } else {
                        Text(
                            text = "Serve this remote over localhost HTTP for direct video & photo streaming.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedButton(onClick = onToggleStream, modifier = Modifier.fillMaxWidth()) {
                            Text("Start HTTP Serve")
                        }
                    }
                }
            }

            // Quick Actions
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(8.dp)) {
                    RcloneSheetActionRow("Browse files", Icons.Default.Folder, onBrowse)
                    RcloneSheetActionRow("Edit remote configuration", Icons.Default.Edit, onEdit)
                    RcloneSheetActionRow("Create sync task", Icons.Default.CompareArrows, onNewTask)
                    RcloneSheetActionRow("Delete remote", Icons.Default.Delete, onDelete)
                }
            }
        }
    }
}

/**
 * Full-screen Round Sync–style Create / Edit Sync Task subscreen.
 */
@Composable
private fun RcloneEditTaskScreen(
    remotes: List<RcloneRemote>,
    localStorageRoot: String,
    existingTask: RcloneSavedTask?,
    prefillRemoteName: String?,
    prefillRemotePath: String,
    isVisible: Boolean = true,
    onSave: (RcloneSavedTask, runImmediately: Boolean) -> Unit,
    onBack: () -> Unit
) {
    BackHandler(enabled = isVisible, onBack = onBack)

    var title by remember(existingTask) {
        mutableStateOf(existingTask?.title.orEmpty())
    }
    var selectedRemote by remember(existingTask, prefillRemoteName) {
        mutableStateOf(
            existingTask?.remoteName
                ?: prefillRemoteName
                ?: remotes.firstOrNull()?.name.orEmpty()
        )
    }
    var remotePath by remember(existingTask, prefillRemotePath) {
        mutableStateOf(existingTask?.remotePath ?: prefillRemotePath)
    }
    var localPath by remember(existingTask) {
        mutableStateOf(existingTask?.localPath ?: File(localStorageRoot, "DCIM").absolutePath)
    }
    var mode by remember(existingTask) {
        mutableStateOf(existingTask?.mode ?: RcloneTransferMode.COPY)
    }
    var direction by remember(existingTask) {
        mutableStateOf(existingTask?.direction ?: RcloneTaskDirection.UPLOAD)
    }
    var bisyncResync by remember(existingTask) {
        mutableStateOf(existingTask?.bisyncResync ?: true)
    }

    fun buildTask(): RcloneSavedTask {
        val cleanRemote = selectedRemote.trim()
        val effectiveDir = if (mode == RcloneTransferMode.BISYNC) RcloneTaskDirection.BIDIRECTIONAL else direction
        val autoTitle = title.trim().ifBlank { "$cleanRemote ${mode.label}" }
        return RcloneSavedTask(
            id = existingTask?.id ?: UUID.randomUUID().toString(),
            title = autoTitle,
            remoteName = cleanRemote,
            remotePath = RcloneEngine.normalizeSubPath(remotePath),
            localPath = localPath.trim(),
            mode = mode,
            direction = effectiveDir,
            bisyncResync = mode == RcloneTransferMode.BISYNC && bisyncResync
        )
    }

    val hasTaskChanges = existingTask == null ||
        title.trim() != existingTask.title.trim() ||
        selectedRemote.trim() != existingTask.remoteName.trim() ||
        RcloneEngine.normalizeSubPath(remotePath) != RcloneEngine.normalizeSubPath(existingTask.remotePath) ||
        localPath.trim() != existingTask.localPath.trim() ||
        mode != existingTask.mode ||
        (if (mode == RcloneTransferMode.BISYNC) RcloneTaskDirection.BIDIRECTIONAL else direction) != existingTask.direction ||
        (mode == RcloneTransferMode.BISYNC && bisyncResync) != existingTask.bisyncResync
    val canSave = selectedRemote.isNotBlank() && localPath.isNotBlank()

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .testTag("rclone_edit_task_screen"),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            FileToolFloatingTopBar(
                title = if (existingTask == null) "New Sync Task" else "Edit Task",
                subtitle = selectedRemote.takeIf { it.isNotBlank() },
                onBack = onBack
            )
        },
        bottomBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (remotes.isEmpty()) {
                    Text(
                        text = "Add a remote first to create a sync task.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else if (localPath.isBlank()) {
                    Text(
                        text = "Enter a local folder path to continue.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        enabled = canSave && hasTaskChanges,
                        onClick = { onSave(buildTask(), false) },
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.weight(1f).height(50.dp)
                    ) {
                        Text(
                            when {
                                existingTask == null -> "Save"
                                hasTaskChanges -> "Save Changes"
                                else -> "No Changes"
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Button(
                        enabled = canSave,
                        onClick = { onSave(buildTask(), true) },
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.inverseSurface,
                            contentColor = MaterialTheme.colorScheme.inverseOnSurface
                        ),
                        modifier = Modifier.weight(1f).height(50.dp)
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            if (existingTask != null && !hasTaskChanges) "Run Task" else "Save & Run",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                label = { Text("Task title") },
                placeholder = { Text("Camera Backup") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            if (remotes.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Remote", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FileToolScrollableChoicePillRow(
                        options = remotes.map { it.name },
                        selectedOption = selectedRemote.takeIf { it.isNotBlank() },
                        labelFor = { it },
                        onSelect = { selectedRemote = it }
                    )
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Mode", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FileToolScrollableChoicePillRow(
                    options = listOf(RcloneTransferMode.COPY, RcloneTransferMode.SYNC, RcloneTransferMode.BISYNC),
                    selectedOption = mode,
                    labelFor = { it.label },
                    onSelect = {
                        mode = it
                        if (it == RcloneTransferMode.BISYNC) direction = RcloneTaskDirection.BIDIRECTIONAL
                        else if (direction == RcloneTaskDirection.BIDIRECTIONAL) direction = RcloneTaskDirection.UPLOAD
                    }
                )
            }
            if (mode != RcloneTransferMode.BISYNC) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Direction", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FileToolScrollableChoicePillRow(
                        options = listOf(RcloneTaskDirection.UPLOAD, RcloneTaskDirection.DOWNLOAD),
                        selectedOption = direction,
                        labelFor = { it.label },
                        onSelect = { direction = it }
                    )
                }
            }
            OutlinedTextField(
                value = localPath,
                onValueChange = { localPath = it },
                label = { Text("Local folder path") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = remotePath,
                onValueChange = { remotePath = it },
                label = { Text("Remote folder path (optional)") },
                placeholder = { Text("Backup/DCIM") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            if (mode == RcloneTransferMode.BISYNC) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { bisyncResync = !bisyncResync }
                ) {
                    Checkbox(checked = bisyncResync, onCheckedChange = { bisyncResync = it })
                    Text("Initial resync (--resync)", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

/**
 * Full-screen Round Sync–style provider picker.
 */
@Composable
private fun RcloneAddProviderScreen(
    isVisible: Boolean = true,
    onSelectProvider: (RcloneProviderPreset) -> Unit,
    onImportConfig: () -> Unit,
    onBack: () -> Unit
) {
    BackHandler(enabled = isVisible, onBack = onBack)

    var searchQuery by remember { mutableStateOf("") }
    val categories = remember { listOf("All", "Cloud", "Self-Hosted / NAS", "Virtual") }
    var selectedCategory by remember { mutableStateOf("All") }

    val filteredPresets = remember(searchQuery, selectedCategory) {
        val q = searchQuery.trim().lowercase(Locale.ROOT)
        RcloneProviderPresets.ALL.filter { item ->
            val catMatch = selectedCategory == "All" || item.category == selectedCategory
            val queryMatch = q.isEmpty() ||
                item.displayName.lowercase(Locale.ROOT).contains(q) ||
                item.type.lowercase(Locale.ROOT).contains(q) ||
                item.category.lowercase(Locale.ROOT).contains(q)
            catMatch && queryMatch
        }
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .testTag("rclone_add_provider_screen"),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            FileToolFloatingTopBar(
                title = "Add Remote",
                subtitle = "${RcloneProviderPresets.ALL.size} services",
                onBack = onBack,
                searchQuery = searchQuery,
                onSearchQueryChange = { searchQuery = it },
                searchPlaceholder = "Search providers…"
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 6.dp)
            ) {
                FileToolScrollableChoicePillRow(
                    options = categories,
                    selectedOption = selectedCategory,
                    labelFor = { it },
                    onSelect = { selectedCategory = it }
                )
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item(key = "import_rclone_conf") {
                    Surface(
                        onClick = onImportConfig,
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.inverseSurface,
                                modifier = Modifier.size(40.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Default.ContentPaste,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.inverseOnSurface,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                            Column(Modifier.weight(1f)) {
                                Text("Import rclone.conf", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                Text(
                                    text = "Paste an existing config from Round Sync or desktop rclone",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Icon(Icons.Default.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                        }
                    }
                }

                items(filteredPresets, key = { it.type }) { item ->
                    Surface(
                        onClick = { onSelectProvider(item) },
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier.size(42.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = providerIconFor(item.type),
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            }
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = item.displayName,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = if (item.requiresOAuth) "${item.category} · Browser OAuth" else item.category,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1
                                )
                            }
                            Icon(Icons.Default.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                        }
                    }
                }

                if (filteredPresets.isEmpty()) {
                    item(key = "empty_search") {
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("No matching providers", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

/**
 * Full-screen Round Sync–style remote configuration (Create or Edit) & interactive browser OAuth wizard.
 */
@Composable
private fun RcloneConfigureProviderScreen(
    preset: RcloneProviderPreset,
    editingRemoteName: String? = null,
    initialParams: Map<String, String> = emptyMap(),
    isVisible: Boolean = true,
    onBack: () -> Unit,
    onImportConfig: () -> Unit,
    onMessage: (String) -> Unit,
    onCompleted: (remoteName: String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isEditMode = editingRemoteName != null

    var remoteName by remember(preset, editingRemoteName) {
        mutableStateOf(editingRemoteName ?: preset.defaultRemoteName)
    }
    val initialSavedOAuthCreds = remember(preset, editingRemoteName) {
        if (preset.requiresOAuth) RcloneEngine.loadOAuthClientCredentials(context, preset.type)
        else "" to ""
    }
    var savedClientId by remember(preset, editingRemoteName) { mutableStateOf(initialSavedOAuthCreds.first) }
    var savedClientSecret by remember(preset, editingRemoteName) { mutableStateOf(initialSavedOAuthCreds.second) }
    val hasSavedOAuthCreds = savedClientId.isNotBlank() || savedClientSecret.isNotBlank()

    val initialFieldSnapshot = remember(preset, editingRemoteName, initialParams) {
        buildMap<String, String> {
            preset.fields.forEach { spec ->
                val initial = when {
                    isEditMode && spec.key in RcloneEngine.OBSCURED_PASSWORD_KEYS -> ""
                    initialParams.containsKey(spec.key) -> initialParams[spec.key].orEmpty()
                    !isEditMode && preset.requiresOAuth && spec.key == "client_id" && initialSavedOAuthCreds.first.isNotBlank() -> initialSavedOAuthCreds.first
                    !isEditMode && preset.requiresOAuth && spec.key == "client_secret" && initialSavedOAuthCreds.second.isNotBlank() -> initialSavedOAuthCreds.second
                    else -> spec.defaultValue
                }
                put(spec.key, initial)
            }
            initialParams.forEach { (k, v) ->
                if (!containsKey(k) && !(isEditMode && k in RcloneEngine.OBSCURED_PASSWORD_KEYS)) {
                    put(k, v)
                }
            }
        }
    }
    val fieldValues = remember(preset, editingRemoteName, initialParams) {
        mutableStateMapOf<String, String>().apply { putAll(initialFieldSnapshot) }
    }
    val secretVisibility = remember(preset, editingRemoteName) { mutableStateMapOf<String, Boolean>() }

    val isGoogleOAuth = preset.type == "drive" || preset.type == "googlephotos"
    val primaryFields = remember(preset) {
        if (preset.requiresOAuth) preset.fields.filter { it.key != "client_id" && it.key != "client_secret" }
        else preset.fields
    }
    val advancedOAuthFields = remember(preset) {
        if (preset.requiresOAuth) preset.fields.filter { it.key == "client_id" || it.key == "client_secret" }
        else emptyList()
    }
    var showAdvancedOptions by remember(preset, isEditMode) {
        mutableStateOf(isGoogleOAuth || initialParams.containsKey("client_id") || hasSavedOAuthCreds)
    }

    var wizardStep by remember(preset, editingRemoteName) { mutableStateOf<RcloneConfigStep?>(null) }
    var wizardAnswer by remember(preset, editingRemoteName) { mutableStateOf("") }
    var isWorking by remember(preset, editingRemoteName) { mutableStateOf(false) }
    var workingAction by remember(preset, editingRemoteName) { mutableStateOf<String?>(null) }

    val currentClientId = fieldValues["client_id"].orEmpty().trim()
    val currentClientSecret = fieldValues["client_secret"].orEmpty().trim()
    val hasEnteredOAuthCreds = currentClientId.isNotEmpty() || currentClientSecret.isNotEmpty()
    val oauthCredsMatchSaved = hasSavedOAuthCreds &&
        currentClientId == savedClientId &&
        currentClientSecret == savedClientSecret

    val hasFormChanges = !isEditMode || fieldValues.any { (k, v) ->
        v.trim() != initialFieldSnapshot[k].orEmpty().trim()
    }
    val missingRequiredFields = preset.fields.filter { spec ->
        spec.required &&
            !(isEditMode && spec.key in RcloneEngine.OBSCURED_PASSWORD_KEYS) &&
            fieldValues[spec.key].isNullOrBlank()
    }
    val canSubmitConfig = !isWorking && RcloneEngine.isValidRemoteName(remoteName) && missingRequiredFields.isEmpty()

    fun persistOAuthClientIfPresent() {
        if (!preset.requiresOAuth) return
        if (currentClientId.isNotEmpty() || currentClientSecret.isNotEmpty()) {
            RcloneEngine.saveOAuthClientCredentials(context, preset.type, currentClientId, currentClientSecret)
            savedClientId = currentClientId
            savedClientSecret = currentClientSecret
        }
    }
    var capturedAuthUrl by remember(preset, editingRemoteName) { mutableStateOf<String?>(null) }
    var inAppBrowserUrl by remember(preset, editingRemoteName) { mutableStateOf<String?>(null) }
    var browserNavRequestId by remember(preset, editingRemoteName) { mutableStateOf(0) }
    var browserCallbackDetected by remember(preset, editingRemoteName) { mutableStateOf(false) }
    val callbackObservedFlag = remember(preset, editingRemoteName) { AtomicBoolean(false) }
    var activeOAuthJob by remember(preset, editingRemoteName) { mutableStateOf<Job?>(null) }

    fun openInAppBrowserUrl(url: String) {
        inAppBrowserUrl = url
        browserNavRequestId += 1
    }

    fun openExternalBrowserUrl(url: String) {
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addCategory(Intent.CATEGORY_BROWSABLE)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }.onFailure {
            onMessage("Open in browser: $url")
        }
    }

    fun copyUrlToClipboard(url: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("Rclone OAuth URL", url))
        onMessage("Copied sign-in link")
    }

    fun stopActiveOAuth() {
        val job = activeOAuthJob
        activeOAuthJob = null
        job?.cancel()
        if (isWorking) {
            scope.launch { runCatching { RcloneEngine.stopOAuthServer(context) } }
        }
        isWorking = false
        capturedAuthUrl = null
        inAppBrowserUrl = null
        browserCallbackDetected = false
        callbackObservedFlag.set(false)
    }

    fun handleBack() {
        if (inAppBrowserUrl != null) {
            inAppBrowserUrl = null
            return
        }
        stopActiveOAuth()
        if (wizardStep != null) wizardStep = null else onBack()
    }

    fun handleStep(step: RcloneConfigStep) {
        isWorking = false
        capturedAuthUrl = null
        inAppBrowserUrl = null
        browserCallbackDetected = false
        callbackObservedFlag.set(false)
        activeOAuthJob = null
        if (step.isComplete) {
            wizardStep = null
            onCompleted(remoteName.trim())
        } else {
            wizardStep = step
            wizardAnswer = when {
                step.defaultValue.isNotBlank() -> step.defaultValue
                step.isBoolOption -> "false"
                step.examples.isNotEmpty() -> step.examples.first().value
                else -> ""
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            stopActiveOAuth()
        }
    }

    BackHandler(enabled = isVisible, onBack = ::handleBack)

    val activeStep = wizardStep

    Box(modifier = Modifier.fillMaxSize()) {
    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .testTag("rclone_configure_provider_screen"),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            FileToolFloatingTopBar(
                title = when {
                    activeStep != null -> remoteName.trim()
                    isEditMode -> "Edit $editingRemoteName"
                    else -> preset.displayName
                },
                subtitle = if (activeStep == null) {
                    if (isEditMode) preset.displayName else "Configure remote"
                } else preset.displayName,
                onBack = ::handleBack
            )
        },
        bottomBar = {
            Surface(
                color = MaterialTheme.colorScheme.background,
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                when {
                    activeStep == null -> {
                        val primaryEnabled = canSubmitConfig && (!isEditMode || hasFormChanges)
                        val primaryLabel = when {
                            isWorking && workingAction == "save" -> "Saving…"
                            isWorking && workingAction == "oauth" -> "Preparing ${preset.displayName}…"
                            isWorking && workingAction == "create" -> "Creating ${remoteName.trim()}…"
                            missingRequiredFields.isNotEmpty() -> "Fill Required Fields"
                            isEditMode && !hasFormChanges -> "No Changes"
                            isEditMode -> "Save Changes"
                            preset.requiresOAuth && hasEnteredOAuthCreds -> "Save & Sign In to ${preset.displayName}"
                            preset.requiresOAuth -> "Continue to ${preset.displayName} Sign-In"
                            else -> "Create ${remoteName.trim().ifBlank { "Remote" }}"
                        }
                        val secondaryLabel = when {
                            isWorking && workingAction == "reauth" -> "Starting Re-authorization…"
                            isWorking && workingAction == "save_draft" -> "Saving ${remoteName.trim()}…"
                            isEditMode && hasFormChanges -> "Save & Re-authorize"
                            isEditMode -> "Re-authorize ${preset.displayName}"
                            else -> "Save Without Sign-In"
                        }
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            AnimatedVisibility(visible = missingRequiredFields.isNotEmpty()) {
                                Text(
                                    text = "Required: ${missingRequiredFields.joinToString(", ") { it.label }}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Button(
                                enabled = primaryEnabled,
                                onClick = {
                                    isWorking = true
                                    workingAction = when {
                                        isEditMode -> "save"
                                        preset.requiresOAuth -> "oauth"
                                        else -> "create"
                                    }
                                    persistOAuthClientIfPresent()
                                    scope.launch {
                                        when {
                                            isEditMode -> {
                                                RcloneEngine.updateRemote(
                                                    context = context,
                                                    name = remoteName.trim(),
                                                    parameters = fieldValues.toMap()
                                                ).onSuccess {
                                                    RcloneServeManager.stopRemoteServer(context, remoteName.trim())
                                                    isWorking = false
                                                    workingAction = null
                                                    onCompleted(remoteName.trim())
                                                }.onFailure { err ->
                                                    isWorking = false
                                                    workingAction = null
                                                    onMessage(err.message ?: "Failed to update remote")
                                                }
                                            }
                                            preset.requiresOAuth -> {
                                                RcloneEngine.startInteractiveCreate(
                                                    context = context,
                                                    name = remoteName.trim(),
                                                    type = preset.type,
                                                    parameters = fieldValues.toMap()
                                                ).onSuccess { step ->
                                                    workingAction = null
                                                    handleStep(step)
                                                }.onFailure { err ->
                                                    isWorking = false
                                                    workingAction = null
                                                    onMessage(err.message ?: "Failed to start OAuth setup")
                                                }
                                            }
                                            else -> {
                                                RcloneEngine.createRemote(
                                                    context = context,
                                                    name = remoteName.trim(),
                                                    type = preset.type,
                                                    parameters = fieldValues.toMap()
                                                ).onSuccess {
                                                    isWorking = false
                                                    workingAction = null
                                                    onCompleted(remoteName.trim())
                                                }.onFailure { err ->
                                                    isWorking = false
                                                    workingAction = null
                                                    onMessage(err.message ?: "Failed to create remote")
                                                }
                                            }
                                        }
                                    }
                                },
                                shape = RoundedCornerShape(16.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.inverseSurface,
                                    contentColor = MaterialTheme.colorScheme.inverseOnSurface
                                ),
                                modifier = Modifier.fillMaxWidth().height(50.dp)
                            ) {
                                if (isWorking && workingAction in setOf("save", "oauth", "create")) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.inverseOnSurface
                                    )
                                    Spacer(Modifier.width(10.dp))
                                }
                                Text(primaryLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (preset.requiresOAuth) {
                                OutlinedButton(
                                    enabled = canSubmitConfig,
                                    onClick = {
                                        isWorking = true
                                        workingAction = if (isEditMode) "reauth" else "save_draft"
                                        persistOAuthClientIfPresent()
                                        scope.launch {
                                            if (isEditMode) {
                                                RcloneEngine.startInteractiveUpdate(
                                                    context = context,
                                                    name = remoteName.trim(),
                                                    parameters = fieldValues.toMap()
                                                ).onSuccess { step ->
                                                    workingAction = null
                                                    handleStep(step)
                                                }.onFailure { err ->
                                                    isWorking = false
                                                    workingAction = null
                                                    onMessage(err.message ?: "Failed to start re-authorization")
                                                }
                                            } else {
                                                RcloneEngine.createRemote(
                                                    context = context,
                                                    name = remoteName.trim(),
                                                    type = preset.type,
                                                    parameters = fieldValues.toMap()
                                                ).onSuccess {
                                                    isWorking = false
                                                    workingAction = null
                                                    onMessage("Saved ${remoteName.trim()} — edit anytime to sign in")
                                                    onCompleted(remoteName.trim())
                                                }.onFailure { err ->
                                                    isWorking = false
                                                    workingAction = null
                                                    onMessage(err.message ?: "Failed to save remote")
                                                }
                                            }
                                        }
                                    },
                                    shape = RoundedCornerShape(16.dp),
                                    modifier = Modifier.fillMaxWidth().height(46.dp)
                                ) {
                                    if (isWorking && workingAction in setOf("reauth", "save_draft")) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(16.dp),
                                            strokeWidth = 2.dp
                                        )
                                        Spacer(Modifier.width(8.dp))
                                    }
                                    Text(secondaryLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }

                    activeStep.isOAuthLocalPrompt -> {
                        if (isWorking) {
                            OutlinedButton(
                                enabled = !browserCallbackDetected,
                                onClick = { stopActiveOAuth() },
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier.fillMaxWidth().height(50.dp)
                            ) {
                                if (browserCallbackDetected) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text("Finalizing Sign-In…")
                                } else {
                                    Text("Cancel Sign-In")
                                }
                            }
                        } else {
                            Button(
                                onClick = {
                                    isWorking = true
                                    capturedAuthUrl = null
                                    inAppBrowserUrl = null
                                    browserCallbackDetected = false
                                    callbackObservedFlag.set(false)
                                    activeOAuthJob = scope.launch {
                                        try {
                                            val existingToken = if (isEditMode) {
                                                RcloneEngine.getRemoteToken(context, remoteName.trim())
                                            } else null
                                            RcloneEngine.authorizeOAuthInBrowser(
                                                context = context,
                                                name = remoteName.trim(),
                                                state = activeStep.state,
                                                onOpenAuthUrl = { authUrl ->
                                                    capturedAuthUrl = authUrl
                                                    openInAppBrowserUrl(authUrl)
                                                },
                                                hasCallbackCompleted = { callbackObservedFlag.get() },
                                                previousToken = existingToken
                                            ).onSuccess { nextStep ->
                                                handleStep(nextStep)
                                            }.onFailure { err ->
                                                isWorking = false
                                                capturedAuthUrl = null
                                                inAppBrowserUrl = null
                                                browserCallbackDetected = false
                                                callbackObservedFlag.set(false)
                                                activeOAuthJob = null
                                                onMessage(err.message ?: "OAuth sign-in failed")
                                            }
                                        } catch (_: CancellationException) {
                                            isWorking = false
                                            capturedAuthUrl = null
                                            inAppBrowserUrl = null
                                            browserCallbackDetected = false
                                            callbackObservedFlag.set(false)
                                            activeOAuthJob = null
                                        }
                                    }
                                },
                                shape = RoundedCornerShape(16.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.inverseSurface,
                                    contentColor = MaterialTheme.colorScheme.inverseOnSurface
                                ),
                                modifier = Modifier.fillMaxWidth().height(50.dp)
                            ) {
                                Text("Sign in with ${preset.displayName}")
                            }
                        }
                    }

                    else -> {
                        Button(
                            enabled = !isWorking && (!activeStep.required || wizardAnswer.isNotBlank()),
                            onClick = {
                                isWorking = true
                                scope.launch {
                                    RcloneEngine.continueInteractiveConfig(
                                        context = context,
                                        name = remoteName.trim(),
                                        state = activeStep.state,
                                        resultValue = wizardAnswer
                                    ).onSuccess { nextStep ->
                                        handleStep(nextStep)
                                    }.onFailure { err ->
                                        isWorking = false
                                        onMessage(err.message ?: "Config step failed")
                                    }
                                }
                            },
                            shape = RoundedCornerShape(16.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.inverseSurface,
                                contentColor = MaterialTheme.colorScheme.inverseOnSurface
                            ),
                            modifier = Modifier.fillMaxWidth().height(50.dp)
                        ) {
                            Text(if (isWorking) "Applying…" else "Next")
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            when {
                activeStep == null -> {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier.size(46.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(providerIconFor(preset.type), contentDescription = null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(24.dp))
                                }
                            }
                            Column(Modifier.weight(1f)) {
                                Text(preset.displayName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                Text(
                                    text = if (preset.requiresOAuth) "${preset.category} · Authenticates via browser" else "${preset.category} · Type: ${preset.type}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    OutlinedTextField(
                        value = remoteName,
                        onValueChange = { if (!isEditMode) remoteName = it },
                        enabled = !isEditMode,
                        label = { Text("Remote name") },
                        placeholder = { Text(preset.defaultRemoteName) },
                        supportingText = {
                            if (!isEditMode && remoteName.isNotBlank() && !RcloneEngine.isValidRemoteName(remoteName)) {
                                Text("Use letters, digits, _, ., or - (no spaces or leading -)")
                            }
                        },
                        isError = !isEditMode && remoteName.isNotBlank() && !RcloneEngine.isValidRemoteName(remoteName),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    primaryFields.forEach { spec ->
                        val isKeptObscuredPassword = isEditMode && spec.key in RcloneEngine.OBSCURED_PASSWORD_KEYS
                        val showSecret = secretVisibility[spec.key] == true
                        val placeholderText = when {
                            isKeptObscuredPassword -> "Leave blank to keep current password"
                            spec.placeholder.isNotEmpty() -> spec.placeholder
                            else -> ""
                        }
                        val labelText = if (spec.required && !isKeptObscuredPassword) "${spec.label} *" else spec.label
                        OutlinedTextField(
                            value = fieldValues[spec.key].orEmpty(),
                            onValueChange = { fieldValues[spec.key] = it },
                            label = { Text(labelText) },
                            placeholder = if (placeholderText.isNotEmpty()) { { Text(placeholderText) } } else null,
                            singleLine = true,
                            visualTransformation = if (spec.isSecret && !showSecret) PasswordVisualTransformation() else VisualTransformation.None,
                            trailingIcon = if (spec.isSecret) {
                                {
                                    IconButton(onClick = { secretVisibility[spec.key] = !showSecret }) {
                                        Icon(
                                            imageVector = if (showSecret) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                            contentDescription = if (showSecret) "Hide" else "Show"
                                        )
                                    }
                                }
                            } else null,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    if (advancedOAuthFields.isNotEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().clickable { showAdvancedOptions = !showAdvancedOptions },
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(Icons.Default.Key, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                                        Text("Custom OAuth Client ID", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                                    }
                                    Switch(checked = showAdvancedOptions, onCheckedChange = { showAdvancedOptions = it })
                                }

                                if (showAdvancedOptions) {
                                    if (!preset.oauthHint.isNullOrBlank()) {
                                        Text(preset.oauthHint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    advancedOAuthFields.forEach { spec ->
                                        val showSecret = secretVisibility[spec.key] == true
                                        OutlinedTextField(
                                            value = fieldValues[spec.key].orEmpty(),
                                            onValueChange = { fieldValues[spec.key] = it },
                                            label = { Text(spec.label) },
                                            placeholder = if (spec.placeholder.isNotEmpty()) { { Text(spec.placeholder) } } else null,
                                            singleLine = true,
                                            visualTransformation = if (spec.isSecret && !showSecret) PasswordVisualTransformation() else VisualTransformation.None,
                                            trailingIcon = if (spec.isSecret) {
                                                {
                                                    IconButton(onClick = { secretVisibility[spec.key] = !showSecret }) {
                                                        Icon(
                                                            imageVector = if (showSecret) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                                            contentDescription = if (showSecret) "Hide" else "Show"
                                                        )
                                                    }
                                                }
                                            } else null,
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    }
                                    AnimatedVisibility(visible = hasEnteredOAuthCreds || hasSavedOAuthCreds) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            if (hasEnteredOAuthCreds) {
                                                FilledTonalButton(
                                                    enabled = !oauthCredsMatchSaved,
                                                    onClick = {
                                                        RcloneEngine.saveOAuthClientCredentials(
                                                            context = context,
                                                            providerType = preset.type,
                                                            clientId = currentClientId,
                                                            clientSecret = currentClientSecret
                                                        )
                                                        savedClientId = currentClientId
                                                        savedClientSecret = currentClientSecret
                                                        onMessage("Saved ${preset.displayName} Client ID & Secret for reuse")
                                                    },
                                                    modifier = Modifier.weight(1f)
                                                ) {
                                                    Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                                                    Spacer(Modifier.width(6.dp))
                                                    Text(
                                                        when {
                                                            oauthCredsMatchSaved -> "Saved"
                                                            hasSavedOAuthCreds -> "Update Saved"
                                                            else -> "Save Credentials"
                                                        },
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                            }
                                            if (hasSavedOAuthCreds) {
                                                OutlinedButton(
                                                    onClick = {
                                                        RcloneEngine.clearOAuthClientCredentials(context, preset.type)
                                                        fieldValues["client_id"] = ""
                                                        fieldValues["client_secret"] = ""
                                                        savedClientId = ""
                                                        savedClientSecret = ""
                                                        onMessage("Cleared saved ${preset.displayName} credentials")
                                                    },
                                                    modifier = if (!hasEnteredOAuthCreds) Modifier.fillMaxWidth() else Modifier
                                                ) {
                                                    Text(if (!hasEnteredOAuthCreds) "Clear Saved Credentials" else "Clear")
                                                }
                                            }
                                        }
                                    }
                                    if (isGoogleOAuth && !isEditMode) {
                                        OutlinedButton(onClick = onImportConfig, modifier = Modifier.fillMaxWidth()) {
                                            Icon(Icons.Default.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text("Or paste existing rclone.conf")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                activeStep.isOAuthLocalPrompt -> {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier.size(56.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    if (isWorking) {
                                        CircularProgressIndicator(modifier = Modifier.size(26.dp), strokeWidth = 2.5.dp)
                                    } else {
                                        Icon(providerIconFor(preset.type), contentDescription = null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(26.dp))
                                    }
                                }
                            }
                            Text(
                                text = when {
                                    browserCallbackDetected -> "Completing ${preset.displayName} Sign-In…"
                                    isWorking -> "Waiting for In-App Sign-In"
                                    else -> "Authorize ${preset.displayName}"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = when {
                                    browserCallbackDetected -> "Authorization callback received. Saving credentials and finalizing setup…"
                                    isWorking -> "Approve access in the in-app browser to finish automatically."
                                    else -> "Tap below to open ${preset.displayName} sign-in in the in-app browser. Rclone will capture the token automatically over localhost."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            capturedAuthUrl?.let { url ->
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    FilledTonalButton(
                                        onClick = { openInAppBrowserUrl(url) },
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text("Open In-App Browser")
                                    }
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedButton(onClick = { openExternalBrowserUrl(url) }, modifier = Modifier.weight(1f)) {
                                            Text("External Browser")
                                        }
                                        OutlinedButton(onClick = { copyUrlToClipboard(url) }, modifier = Modifier.weight(1f)) {
                                            Text("Copy Link")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                else -> {
                    if (activeStep.error.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.errorContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = activeStep.error,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }
                    Text(
                        text = activeStep.optionHelp.ifBlank { activeStep.optionName },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (activeStep.isBoolOption) {
                        FileToolScrollableChoicePillRow(
                            options = listOf("true", "false"),
                            selectedOption = wizardAnswer.lowercase(Locale.ROOT).takeIf { it == "true" || it == "false" },
                            labelFor = { if (it == "true") "Yes" else "No" },
                            onSelect = { wizardAnswer = it }
                        )
                    } else {
                        if (activeStep.examples.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                activeStep.examples.forEach { ex ->
                                    val selected = wizardAnswer == ex.value
                                    Surface(
                                        onClick = { wizardAnswer = ex.value },
                                        shape = RoundedCornerShape(14.dp),
                                        color = if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainer,
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            Column(Modifier.weight(1f)) {
                                                Text(
                                                    text = ex.help.ifBlank { ex.value },
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = FontWeight.Medium,
                                                    color = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface
                                                )
                                                if (ex.help.isNotBlank() && ex.value.isNotBlank() && ex.help != ex.value) {
                                                    Text(
                                                        text = ex.value,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = if (selected) MaterialTheme.colorScheme.inverseOnSurface.copy(alpha = 0.75f) else MaterialTheme.colorScheme.onSurfaceVariant,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                            }
                                            if (selected) {
                                                Icon(Icons.Default.Check, contentDescription = null, tint = MaterialTheme.colorScheme.inverseOnSurface, modifier = Modifier.size(18.dp))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        if (!activeStep.exclusive || activeStep.examples.isEmpty()) {
                            OutlinedTextField(
                                value = wizardAnswer,
                                onValueChange = { wizardAnswer = it },
                                label = { Text(activeStep.optionName.ifBlank { "Value" }) },
                                singleLine = true,
                                visualTransformation = if (activeStep.isPassword) PasswordVisualTransformation() else VisualTransformation.None,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            }
        }
    }

    val activeBrowserUrl = inAppBrowserUrl
    if (activeBrowserUrl != null) {
        Surface(
            color = MaterialTheme.colorScheme.background,
            modifier = Modifier
                .fillMaxSize()
                .testTag("rclone_oauth_in_app_browser")
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    tonalElevation = 1.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.size(34.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = providerIconFor(preset.type),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Sign in to ${preset.displayName}",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (browserCallbackDetected) {
                                    "Authorization received, finishing…"
                                } else {
                                    "In-app browser"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (browserCallbackDetected) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp
                            )
                        } else {
                            IconButton(onClick = { openExternalBrowserUrl(activeBrowserUrl) }) {
                                Icon(
                                    imageVector = Icons.Default.Language,
                                    contentDescription = "Open in external browser",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        IconButton(onClick = { inAppBrowserUrl = null }) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Close browser",
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                DirectBrowserView(
                    initialUrl = activeBrowserUrl,
                    navigationRequestId = browserNavRequestId,
                    onClose = { inAppBrowserUrl = null },
                    onUrlChange = { url ->
                        val callbackErr = RcloneEngine.extractOAuthCallbackError(url, capturedAuthUrl)
                        if (callbackErr != null) {
                            stopActiveOAuth()
                            onMessage("Sign-in cancelled ($callbackErr)")
                        } else if (RcloneEngine.isOAuthLoopbackCallbackUrl(url, capturedAuthUrl)) {
                            callbackObservedFlag.set(true)
                            browserCallbackDetected = true
                        }
                    },
                    onMediaExtracted = {},
                    onBatchExtracted = { _, _, _ -> },
                    onSwitchToMediaTab = {},
                    isActive = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                )
            }
        }
    }
    }
}
