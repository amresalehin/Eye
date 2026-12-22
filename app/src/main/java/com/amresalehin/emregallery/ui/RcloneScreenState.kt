package com.amresalehin.emregallery.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CompareArrows
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.files.FileEntry
import com.amresalehin.emregallery.files.FileExplorerEngine
import com.amresalehin.emregallery.files.FileExplorerHardening
import com.amresalehin.emregallery.files.FileOpenStrategy
import com.amresalehin.emregallery.rclone.RcloneEngine
import com.amresalehin.emregallery.rclone.RcloneEntry
import com.amresalehin.emregallery.rclone.RcloneProviderPreset
import com.amresalehin.emregallery.rclone.RcloneProviderPresets
import com.amresalehin.emregallery.rclone.RcloneRemote
import com.amresalehin.emregallery.rclone.RcloneSavedTask
import com.amresalehin.emregallery.rclone.RcloneServeManager
import com.amresalehin.emregallery.rclone.RcloneTransferManager
import com.amresalehin.emregallery.rclone.RcloneTransferMode
import com.amresalehin.emregallery.rclone.RcloneVersionInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.Locale

internal enum class RcloneTab(val label: String, val icon: ImageVector) {
    REMOTES("Remotes", RcloneIcons.RcloneLogo),
    TRANSFERS("Tasks", Icons.Default.CompareArrows),
    CONFIG("Config", Icons.Default.Description),
    RPC("RPC", Icons.Outlined.Tune)
}

internal enum class RcloneSortOrder(val label: String) {
    NAME_ASC("Name (A–Z)"),
    NAME_DESC("Name (Z–A)"),
    SIZE_DESC("Size (Largest)"),
    MODIFIED_DESC("Modified (Newest)")
}

internal sealed interface RcloneRoute {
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

/**
 * State holder and controller for [RcloneScreen].
 *
 * Encapsulates navigation, directory listing/caching/prefetching, file opening/streaming,
 * remote/entry mutations, saved transfer tasks, config editing, and raw RPC execution.
 */
@Stable
internal class RcloneScreenState(
    private val context: Context,
    private val scope: CoroutineScope,
    private val localStorageRoot: String,
    private val onOpenMediaInViewer: (MediaItem, List<MediaItem>) -> Unit,
    private val onOpenFileInViewer: (FileEntry, FileViewerMode) -> Unit,
    private val onMessage: (String) -> Unit
) {
    // Navigation & root state
    var route by mutableStateOf<RcloneRoute>(RcloneRoute.Root)
    var activeTab by mutableStateOf(RcloneTab.REMOTES)
    var searchQuery by mutableStateOf("")
    var isAvailable by mutableStateOf(true)
        private set
    var versionInfo by mutableStateOf<RcloneVersionInfo?>(null)
        private set
    var remotes by mutableStateOf<List<RcloneRemote>>(emptyList())
        private set
    var savedTasks by mutableStateOf<List<RcloneSavedTask>>(emptyList())
        private set
    var isLoading by mutableStateOf(true)
        private set
    var isRefreshingDirectory by mutableStateOf(false)
        private set

    // Opening / streaming progress state
    var openingFileName by mutableStateOf<String?>(null)
        private set
    var openingProgressBytes by mutableLongStateOf(0L)
        private set
    var openingTotalBytes by mutableLongStateOf(0L)
        private set

    // Remote browser state
    var entries by mutableStateOf<List<RcloneEntry>>(emptyList())
        private set
    var sortOrder by mutableStateOf(RcloneSortOrder.NAME_ASC)
    var isGridView by mutableStateOf(false)
    var showSortMenu by mutableStateOf(false)
    var selectedEntryPaths by mutableStateOf<Set<String>>(emptySet())
    var browserFabExpanded by mutableStateOf(false)
    var propertiesSheetEntry by mutableStateOf<RcloneEntry?>(null)

    // Config editor & Round Sync import/export state
    var configText by mutableStateOf("")
    var savedConfigText by mutableStateOf("")
        private set
    var savingConfig by mutableStateOf(false)
        private set
    var pendingImportUri by mutableStateOf<Uri?>(null)

    // RPC console state
    var rpcMethod by mutableStateOf("core/version")
    var rpcPayload by mutableStateOf("{}")
    var rpcOutput by mutableStateOf("")
        private set
    var rpcRunning by mutableStateOf(false)
        private set

    // Lightweight action dialogs
    var showNewFolderDialog by mutableStateOf(false)
    var renameTargetEntry by mutableStateOf<RcloneEntry?>(null)
    var pendingDeleteRemote by mutableStateOf<RcloneRemote?>(null)
    var pendingDeleteEntry by mutableStateOf<RcloneEntry?>(null)
    var pendingBatchDelete by mutableStateOf(false)

    // Active coroutine jobs & sequence guards
    private var directoryLoadJob: Job? = null
    private var directoryLoadSeq: Long = 0L
    private var prefetchJob: Job? = null
    private var prewarmJob: Job? = null
    private var openFileJob: Job? = null
    private var openingSeq: Long = 0L

    val browserRoute: RcloneRoute.RemoteBrowser?
        get() = route as? RcloneRoute.RemoteBrowser

    val activeRemote: RcloneRemote?
        get() = browserRoute?.remote

    val currentRemotePath: String
        get() = browserRoute?.path.orEmpty()

    val inSelectionMode: Boolean
        get() = activeRemote != null && selectedEntryPaths.isNotEmpty()

    val hasConfigChanges: Boolean
        get() = configText != savedConfigText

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

    fun navigateUpFromBrowser() {
        val remote = activeRemote ?: return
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

    fun handleBrowserBack() {
        if (browserFabExpanded) {
            browserFabExpanded = false
            return
        }
        if (selectedEntryPaths.isNotEmpty()) {
            selectedEntryPaths = emptySet()
            return
        }
        navigateUpFromBrowser()
    }

    fun toggleSelection(entry: RcloneEntry) {
        selectedEntryPaths = if (entry.path in selectedEntryPaths) {
            selectedEntryPaths - entry.path
        } else {
            selectedEntryPaths + entry.path
        }
    }

    fun toggleSelectAll() {
        selectedEntryPaths = if (selectedEntryPaths.size == entries.size) {
            emptySet()
        } else {
            entries.map { it.path }.toSet()
        }
    }

    fun selectSortOrder(order: RcloneSortOrder) {
        sortOrder = order
        showSortMenu = false
        val remote = activeRemote
        if (order == RcloneSortOrder.MODIFIED_DESC &&
            remote != null &&
            entries.any { !it.isDir && it.modTime.isBlank() }
        ) {
            loadRemoteDirectory(remote, currentRemotePath, forceRefresh = true)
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

    fun toggleRemoteServe(remoteName: String, isCurrentlyServing: Boolean, copyOnStart: Boolean = false) {
        scope.launch {
            if (isCurrentlyServing) {
                RcloneServeManager.stopRemoteServer(context, remoteName)
                onMessage(
                    if (copyOnStart) "Stopped HTTP server for $remoteName"
                    else "Stopped local stream for $remoteName"
                )
            } else {
                RcloneServeManager.ensureHttpServer(context, remoteName)
                    .onSuccess { server ->
                        if (copyOnStart) {
                            copyText("Serve URL", "http://${server.addr}", "Serving at http://${server.addr} (copied)")
                        } else {
                            onMessage("Serving $remoteName at http://${server.addr}")
                        }
                    }
                    .onFailure {
                        onMessage(it.message ?: if (copyOnStart) "Failed to start serve" else "Failed to start stream")
                    }
            }
        }
    }

    fun stopRemoteServe(remoteName: String, message: String = "Stopped $remoteName serve") {
        scope.launch {
            RcloneServeManager.stopRemoteServer(context, remoteName)
            onMessage(message)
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

    fun saveTask(task: RcloneSavedTask, runImmediately: Boolean) {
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
    }

    fun deleteTask(task: RcloneSavedTask) {
        val updated = savedTasks.filterNot { it.id == task.id }
        savedTasks = updated
        RcloneEngine.saveTasks(context, updated)
        onMessage("Removed task ${task.title}")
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

    fun downloadSelectedFiles() {
        val remote = activeRemote ?: return
        val selectedFiles = entries.filter { !it.isDir && it.path in selectedEntryPaths }
        if (selectedFiles.isEmpty()) {
            onMessage("Select files to download")
            return
        }
        val dstDir = File(localStorageRoot, "Download/Rclone/${remote.name}")
        RcloneTransferManager.startDownloadFiles(
            context = context,
            remoteName = remote.name,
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

    fun downloadEntry(remote: RcloneRemote, entry: RcloneEntry) {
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

    fun createPublicLink(remote: RcloneRemote, entry: RcloneEntry) {
        scope.launch {
            RcloneEngine.publicLink(context, remote.name, entry.path)
                .onSuccess { url -> copyText("Public Link", url, "Copied public link") }
                .onFailure { err -> onMessage(err.message ?: "Public link unsupported on this remote") }
        }
    }

    fun createFolder(folderName: String) {
        val targetRemote = activeRemote ?: return
        val targetParent = currentRemotePath
        val cleanFolderName = folderName.trim()
        val target = listOf(targetParent, cleanFolderName)
            .filter { it.isNotEmpty() }
            .joinToString("/")
        showNewFolderDialog = false
        scope.launch {
            RcloneEngine.mkdir(context, targetRemote.name, target)
                .onSuccess {
                    onMessage("Created $cleanFolderName")
                    refreshIfStillInDirectory(targetRemote, targetParent)
                }
                .onFailure { onMessage(it.message ?: "Failed to create folder") }
        }
    }

    fun renameEntry(remote: RcloneRemote, entry: RcloneEntry, newName: String) {
        val targetParent = currentRemotePath
        val cleanNewName = newName.trim()
        val parent = entry.path.substringBeforeLast('/', "")
        val dstPath = listOf(parent, cleanNewName).filter { it.isNotEmpty() }.joinToString("/")
        val fs = RcloneEngine.normalizeRemoteFs(remote.name)
        renameTargetEntry = null
        scope.launch {
            RcloneEngine.moveFile(context, fs, entry.path, fs, dstPath)
                .onSuccess {
                    onMessage("Renamed to $cleanNewName")
                    refreshIfStillInDirectory(remote, targetParent)
                }
                .onFailure { onMessage(it.message ?: "Rename failed") }
        }
    }

    fun deleteRemote(target: RcloneRemote) {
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
    }

    fun deleteEntry(entry: RcloneEntry) {
        pendingDeleteEntry = null
        val targetRemote = activeRemote ?: return
        val targetParent = currentRemotePath
        scope.launch {
            val res = if (entry.isDir) {
                RcloneEngine.purgeDir(context, targetRemote.name, entry.path)
            } else {
                RcloneEngine.deleteFile(context, targetRemote.name, entry.path)
            }
            res.onSuccess {
                onMessage("Deleted ${entry.name}")
                refreshIfStillInDirectory(targetRemote, targetParent)
            }.onFailure { onMessage(it.message ?: "Delete failed") }
        }
    }

    fun batchDeleteSelected(targets: List<RcloneEntry>) {
        val targetRemote = activeRemote ?: return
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
            refreshIfStillInDirectory(targetRemote, targetParent)
        }
    }

    fun pasteConfigFromClipboard() {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val pasted = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
        if (!pasted.isNullOrBlank()) {
            configText = if (configText.isBlank()) pasted else "$configText\n\n$pasted"
            onMessage("Pasted into rclone.conf — tap Save Changes to apply")
        } else {
            onMessage("Clipboard is empty")
        }
    }

    fun reloadConfig() {
        scope.launch {
            val reloaded = RcloneEngine.readConfigText(context)
            configText = reloaded
            savedConfigText = reloaded
            onMessage("Reloaded rclone.conf")
        }
    }

    fun saveConfig() {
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
    }

    fun handlePickedImportUri(uri: Uri) {
        if (remotes.isEmpty() && configText.isBlank()) {
            executeImportUri(uri, merge = false)
        } else {
            pendingImportUri = uri
        }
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

    fun exportConfigToUri(uri: Uri) {
        scope.launch {
            RcloneEngine.exportConfigToUri(context, uri)
                .onSuccess { onMessage("Exported rclone.conf") }
                .onFailure { onMessage(it.message ?: "Failed to export rclone.conf") }
        }
    }

    fun exportBackupZipToUri(uri: Uri) {
        scope.launch {
            RcloneEngine.exportBackupZipToUri(context, uri)
                .onSuccess { onMessage("Exported full backup (.zip)") }
                .onFailure { onMessage(it.message ?: "Failed to export backup zip") }
        }
    }

    fun executeRpc() {
        scope.launch {
            rpcRunning = true
            val res = RcloneEngine.runRawRpc(context, rpcMethod, rpcPayload)
            val formatted = runCatching {
                JSONObject(res.output).toString(2)
            }.getOrDefault(res.output)
            rpcOutput = "HTTP ${res.status}\n$formatted"
            rpcRunning = false
        }
    }

    fun copyText(label: String, text: String, toast: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
        onMessage(toast)
    }

    fun dispose() {
        openFileJob?.cancel()
        directoryLoadJob?.cancel()
        prefetchJob?.cancel()
        prewarmJob?.cancel()
    }

    private fun refreshIfStillInDirectory(targetRemote: RcloneRemote, targetParent: String) {
        val cur = route as? RcloneRoute.RemoteBrowser
        if (cur != null && cur.remote.name == targetRemote.name && cur.path == targetParent) {
            loadRemoteDirectory(targetRemote, targetParent, forceRefresh = true)
        }
    }
}

@Composable
internal fun rememberRcloneScreenState(
    localStorageRoot: String,
    onOpenMediaInViewer: (MediaItem, List<MediaItem>) -> Unit,
    onOpenFileInViewer: (FileEntry, FileViewerMode) -> Unit,
    onMessage: (String) -> Unit
): RcloneScreenState {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val latestOnOpenMedia by rememberUpdatedState(onOpenMediaInViewer)
    val latestOnOpenFile by rememberUpdatedState(onOpenFileInViewer)
    val latestOnMessage by rememberUpdatedState(onMessage)
    return remember(context, scope, localStorageRoot) {
        RcloneScreenState(
            context = context,
            scope = scope,
            localStorageRoot = localStorageRoot,
            onOpenMediaInViewer = { item, list -> latestOnOpenMedia(item, list) },
            onOpenFileInViewer = { entry, mode -> latestOnOpenFile(entry, mode) },
            onMessage = { msg -> latestOnMessage(msg) }
        )
    }
}
