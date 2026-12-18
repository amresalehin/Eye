package com.amresalehin.emregallery.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CompareArrows
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.SortByAlpha
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.ViewAgenda
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.rclone.RcloneAbout
import com.amresalehin.emregallery.rclone.RcloneActiveTransfer
import com.amresalehin.emregallery.rclone.RcloneConfigStep
import com.amresalehin.emregallery.rclone.RcloneEngine
import com.amresalehin.emregallery.rclone.RcloneEntry
import com.amresalehin.emregallery.rclone.RcloneProviderPreset
import com.amresalehin.emregallery.rclone.RcloneProviderPresets
import com.amresalehin.emregallery.rclone.RcloneRemote
import com.amresalehin.emregallery.rclone.RcloneServeManager
import com.amresalehin.emregallery.rclone.RcloneTransferManager
import com.amresalehin.emregallery.rclone.RcloneTransferMode
import com.amresalehin.emregallery.rclone.RcloneVersionInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.util.Locale

private enum class RcloneTab(val label: String, val icon: ImageVector) {
    REMOTES("Remotes", Icons.Default.CloudDownload),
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
    data object AddProviderPicker : RcloneRoute
    data class ConfigureProvider(val preset: RcloneProviderPreset) : RcloneRoute
}

@Composable
internal fun RcloneScreen(
    localStorageRoot: String,
    onOpenMediaInViewer: (MediaItem, List<MediaItem>) -> Unit,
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
    var isAvailable by remember { mutableStateOf(RcloneEngine.isAvailable()) }
    var versionInfo by remember { mutableStateOf<RcloneVersionInfo?>(null) }
    var remotes by remember { mutableStateOf<List<RcloneRemote>>(emptyList()) }
    var isLoading by remember { mutableStateOf(false) }

    // Remote browser state
    var entries by remember { mutableStateOf<List<RcloneEntry>>(emptyList()) }
    var sortOrder by remember { mutableStateOf(RcloneSortOrder.NAME_ASC) }
    var isGridView by remember { mutableStateOf(false) }
    var showSortMenu by remember { mutableStateOf(false) }

    // Tasks / Transfers tab state
    var taskRemoteName by remember { mutableStateOf("") }
    var taskRemoteSubPath by remember { mutableStateOf("") }
    var taskLocalPath by remember { mutableStateOf(File(localStorageRoot, "DCIM").absolutePath) }
    var taskMode by remember { mutableStateOf(RcloneTransferMode.COPY) }
    var taskBisyncResync by remember { mutableStateOf(true) }

    // Config editor state
    var configText by remember { mutableStateOf("") }

    // RPC console state
    var rpcMethod by remember { mutableStateOf("core/version") }
    var rpcPayload by remember { mutableStateOf("{}") }
    var rpcOutput by remember { mutableStateOf("") }
    var rpcRunning by remember { mutableStateOf(false) }

    // Focused confirmation / lightweight dialogs (no provider-adding modal)
    var showNewFolderDialog by remember { mutableStateOf(false) }
    var pendingDeleteRemote by remember { mutableStateOf<RcloneRemote?>(null) }
    var pendingDeleteEntry by remember { mutableStateOf<RcloneEntry?>(null) }
    var storageInfoTarget by remember { mutableStateOf<Pair<RcloneRemote, RcloneAbout>?>(null) }

    fun loadRemotes() {
        scope.launch {
            isLoading = true
            isAvailable = RcloneEngine.isAvailable()
            if (isAvailable) {
                versionInfo = RcloneEngine.getVersion(context)
                RcloneEngine.listRemotes(context)
                    .onSuccess { list ->
                        remotes = list
                        if (taskRemoteName.isBlank() && list.isNotEmpty()) {
                            taskRemoteName = list.first().name
                        }
                    }
                    .onFailure { onMessage(it.message ?: "Failed to load remotes") }
            }
            configText = RcloneEngine.readConfigText(context)
            isLoading = false
        }
    }

    fun loadRemoteDirectory(remote: RcloneRemote, path: String) {
        val cleanPath = RcloneEngine.normalizeSubPath(path)
        route = RcloneRoute.RemoteBrowser(remote, cleanPath)
        searchQuery = ""
        scope.launch {
            isLoading = true
            RcloneEngine.listEntries(context, remote.name, cleanPath)
                .onSuccess { entries = it }
                .onFailure { onMessage(it.message ?: "Failed to list ${remote.name}:/$cleanPath") }
            isLoading = false
        }
    }

    fun streamRemoteMedia(remote: RcloneRemote, target: RcloneEntry) {
        scope.launch {
            RcloneServeManager.ensureHttpServer(context, remote.name)
                .onSuccess { server ->
                    val siblingMedia = entries
                        .filter { it.isStreamableMedia }
                        .map { RcloneServeManager.toStreamMediaItem(server, it) }
                    val targetItem = RcloneServeManager.toStreamMediaItem(server, target)
                    val list = if (siblingMedia.any { it.uri == targetItem.uri }) siblingMedia else listOf(targetItem)
                    onOpenMediaInViewer(targetItem, list)
                }
                .onFailure { err ->
                    onMessage(err.message ?: "Failed to start local stream")
                }
        }
    }

    fun inspectRemoteStorage(remote: RcloneRemote) {
        scope.launch {
            RcloneEngine.about(context, remote.name)
                .onSuccess { about -> storageInfoTarget = remote to about }
                .onFailure { err -> onMessage(err.message ?: "Storage info unavailable for ${remote.name}") }
        }
    }

    LaunchedEffect(Unit) {
        loadRemotes()
    }

    // Route dedicated full-screen Add Provider Picker & Configure Provider flows cleanly
    when (val currentRoute = route) {
        is RcloneRoute.AddProviderPicker -> {
            RcloneAddProviderScreen(
                onSelectProvider = { preset ->
                    route = RcloneRoute.ConfigureProvider(preset)
                },
                onImportConfig = {
                    route = RcloneRoute.Root
                    activeTab = RcloneTab.CONFIG
                },
                onBack = { route = RcloneRoute.Root }
            )
            return
        }

        is RcloneRoute.ConfigureProvider -> {
            RcloneConfigureProviderScreen(
                preset = currentRoute.preset,
                onBack = { route = RcloneRoute.AddProviderPicker },
                onImportConfig = {
                    route = RcloneRoute.Root
                    activeTab = RcloneTab.CONFIG
                },
                onMessage = onMessage,
                onCompleted = { createdName ->
                    route = RcloneRoute.Root
                    activeTab = RcloneTab.REMOTES
                    onMessage("Added remote $createdName")
                    loadRemotes()
                }
            )
            return
        }

        else -> Unit
    }

    val browserRoute = route as? RcloneRoute.RemoteBrowser
    val activeRemote = browserRoute?.remote
    val currentRemotePath = browserRoute?.path.orEmpty()

    BackHandler(enabled = activeRemote != null) {
        val remote = activeRemote ?: return@BackHandler
        if (currentRemotePath.isNotEmpty()) {
            loadRemoteDirectory(remote, currentRemotePath.substringBeforeLast('/', ""))
        } else {
            route = RcloneRoute.Root
            entries = emptyList()
            searchQuery = ""
        }
    }

    val currentRemoteServer = activeRemote?.let { activeServers[it.name] }
    val showBottomBar = activeRemote == null

    val topTitle = when {
        activeRemote != null -> {
            val sub = currentRemotePath.substringAfterLast('/')
            if (sub.isNotBlank()) sub else activeRemote.name
        }
        activeTab == RcloneTab.REMOTES -> "Rclone"
        else -> activeTab.label
    }
    val topSubtitle = when {
        activeRemote != null && currentRemoteServer != null ->
            "${activeRemote.name}:/$currentRemotePath · Streaming"
        activeRemote != null -> "${activeRemote.name}:/$currentRemotePath"
        versionInfo != null -> "${remotes.size} remotes · ${versionInfo!!.version}"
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
                    if (activeRemote != null) {
                        if (currentRemotePath.isNotEmpty()) {
                            loadRemoteDirectory(activeRemote, currentRemotePath.substringBeforeLast('/', ""))
                        } else {
                            route = RcloneRoute.Root
                            entries = emptyList()
                            searchQuery = ""
                        }
                    } else {
                        onBack()
                    }
                },
                searchQuery = if (activeRemote != null || activeTab == RcloneTab.REMOTES) searchQuery else null,
                onSearchQueryChange = if (activeRemote != null || activeTab == RcloneTab.REMOTES) { q -> searchQuery = q } else null,
                searchPlaceholder = if (activeRemote != null) "Search files…" else "Search remotes…",
                actions = {
                    if (activeRemote != null) {
                        if (currentRemoteServer != null) {
                            IconButton(onClick = {
                                scope.launch {
                                    RcloneServeManager.stopRemoteServer(context, activeRemote.name)
                                    onMessage("Stopped local stream for ${activeRemote.name}")
                                }
                            }) {
                                Icon(
                                    imageVector = Icons.Default.Stop,
                                    contentDescription = "Stop local stream",
                                    tint = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                        Box {
                            IconButton(onClick = { showSortMenu = true }) {
                                Icon(
                                    imageVector = Icons.Default.SortByAlpha,
                                    contentDescription = "Sort",
                                    tint = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            DropdownMenu(
                                expanded = showSortMenu,
                                onDismissRequest = { showSortMenu = false }
                            ) {
                                RcloneSortOrder.entries.forEach { order ->
                                    DropdownMenuItem(
                                        text = { Text(order.label) },
                                        trailingIcon = if (sortOrder == order) {
                                            { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                                        } else null,
                                        onClick = {
                                            sortOrder = order
                                            showSortMenu = false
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
                        IconButton(onClick = {
                            taskRemoteName = activeRemote.name
                            taskRemoteSubPath = currentRemotePath
                            route = RcloneRoute.Root
                            activeTab = RcloneTab.TRANSFERS
                        }) {
                            Icon(
                                imageVector = Icons.Default.CompareArrows,
                                contentDescription = "Sync folder",
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                    IconButton(onClick = {
                        if (activeRemote != null) loadRemoteDirectory(activeRemote, currentRemotePath)
                        else loadRemotes()
                    }) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Refresh",
                            tint = MaterialTheme.colorScheme.onSurface
                        )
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
                activeRemote != null -> {
                    FloatingActionButton(
                        onClick = { showNewFolderDialog = true },
                        shape = RoundedCornerShape(18.dp),
                        containerColor = MaterialTheme.colorScheme.inverseSurface,
                        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                        modifier = Modifier.navigationBarsPadding()
                    ) {
                        Icon(Icons.Default.CreateNewFolder, contentDescription = "New folder")
                    }
                }
                activeTab == RcloneTab.REMOTES -> {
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
                    // Round Sync–style interactive breadcrumb bar
                    RcloneBreadcrumbBar(
                        remoteName = activeRemote.name,
                        currentPath = currentRemotePath,
                        onNavigate = { targetPath -> loadRemoteDirectory(activeRemote, targetPath) }
                    )

                    val filteredSorted = remember(entries, searchQuery, sortOrder) {
                        val q = searchQuery.trim().lowercase(Locale.ROOT)
                        val base = if (q.isEmpty()) entries else entries.filter { it.name.lowercase(Locale.ROOT).contains(q) }
                        val comparator = when (sortOrder) {
                            RcloneSortOrder.NAME_ASC -> compareByDescending<RcloneEntry> { it.isDir }.thenBy { it.name.lowercase(Locale.ROOT) }
                            RcloneSortOrder.NAME_DESC -> compareByDescending<RcloneEntry> { it.isDir }.thenByDescending { it.name.lowercase(Locale.ROOT) }
                            RcloneSortOrder.SIZE_DESC -> compareByDescending<RcloneEntry> { it.isDir }.thenByDescending { it.size }
                            RcloneSortOrder.MODIFIED_DESC -> compareByDescending<RcloneEntry> { it.isDir }.thenByDescending { it.modTime }
                        }
                        base.sortedWith(comparator)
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
                    } else if (isGridView) {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(2),
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 92.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            items(filteredSorted, key = { "${it.isDir}:${it.path}" }) { entry ->
                                RcloneEntryGridCard(
                                    entry = entry,
                                    onClick = {
                                        when {
                                            entry.isDir -> loadRemoteDirectory(activeRemote, entry.path)
                                            entry.isStreamableMedia -> streamRemoteMedia(activeRemote, entry)
                                        }
                                    },
                                    onDownload = {
                                        val dstDir = File(localStorageRoot, "Download/Rclone/${activeRemote.name}")
                                        RcloneTransferManager.startDownloadFile(
                                            context = context,
                                            remoteName = activeRemote.name,
                                            remotePath = entry.path,
                                            localDestDir = dstDir,
                                            fileName = entry.name,
                                            onFinished = { res ->
                                                res.onSuccess {
                                                    onMessage("Saved to Download/Rclone/${activeRemote.name}/${entry.name}")
                                                }.onFailure { err ->
                                                    onMessage(err.message ?: "Download failed")
                                                }
                                            }
                                        )
                                        onMessage("Downloading ${entry.name}…")
                                    },
                                    onDelete = { pendingDeleteEntry = entry }
                                )
                            }
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 92.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(filteredSorted, key = { "${it.isDir}:${it.path}" }) { entry ->
                                RcloneEntryRow(
                                    entry = entry,
                                    onClick = {
                                        when {
                                            entry.isDir -> loadRemoteDirectory(activeRemote, entry.path)
                                            entry.isStreamableMedia -> streamRemoteMedia(activeRemote, entry)
                                        }
                                    },
                                    onStream = if (entry.isStreamableMedia) {
                                        { streamRemoteMedia(activeRemote, entry) }
                                    } else null,
                                    onDownload = {
                                        val dstDir = File(localStorageRoot, "Download/Rclone/${activeRemote.name}")
                                        RcloneTransferManager.startDownloadFile(
                                            context = context,
                                            remoteName = activeRemote.name,
                                            remotePath = entry.path,
                                            localDestDir = dstDir,
                                            fileName = entry.name,
                                            onFinished = { res ->
                                                res.onSuccess {
                                                    onMessage("Saved to Download/Rclone/${activeRemote.name}/${entry.name}")
                                                }.onFailure { err ->
                                                    onMessage(err.message ?: "Download failed")
                                                }
                                            }
                                        )
                                        onMessage("Downloading ${entry.name}…")
                                    },
                                    onDelete = { pendingDeleteEntry = entry }
                                )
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
                                        imageVector = Icons.Default.CloudDownload,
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
                                OutlinedButton(onClick = { activeTab = RcloneTab.CONFIG }) {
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
                                    onStorageInfo = { inspectRemoteStorage(remote) },
                                    onSync = {
                                        taskRemoteName = remote.name
                                        taskRemoteSubPath = ""
                                        activeTab = RcloneTab.TRANSFERS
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
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Text(
                                    text = "Run Sync Task",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                                if (remotes.isEmpty()) {
                                    Text(
                                        text = "Add a remote first to run Copy, Sync, or Bisync tasks.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                } else {
                                    FileToolScrollableChoicePillRow(
                                        options = remotes.map { it.name },
                                        selectedOption = taskRemoteName.takeIf { it.isNotBlank() } ?: remotes.first().name,
                                        labelFor = { it },
                                        onSelect = { taskRemoteName = it }
                                    )
                                }
                                OutlinedTextField(
                                    value = taskLocalPath,
                                    onValueChange = { taskLocalPath = it },
                                    label = { Text("Local folder") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                OutlinedTextField(
                                    value = taskRemoteSubPath,
                                    onValueChange = { taskRemoteSubPath = it },
                                    label = { Text("Remote subfolder (optional)") },
                                    placeholder = { Text("Backup/Photos") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                FileToolScrollableChoicePillRow(
                                    options = listOf(RcloneTransferMode.COPY, RcloneTransferMode.SYNC, RcloneTransferMode.BISYNC),
                                    selectedOption = taskMode,
                                    labelFor = { it.label },
                                    onSelect = { taskMode = it }
                                )
                                if (taskMode == RcloneTransferMode.BISYNC) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { taskBisyncResync = !taskBisyncResync }
                                    ) {
                                        Checkbox(
                                            checked = taskBisyncResync,
                                            onCheckedChange = { taskBisyncResync = it }
                                        )
                                        Text(
                                            text = "Initial resync (--resync)",
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                    }
                                }
                                Button(
                                    enabled = remotes.isNotEmpty() && taskLocalPath.isNotBlank() && transferState.activeTransfer == null,
                                    onClick = {
                                        val remote = taskRemoteName.ifBlank { remotes.firstOrNull()?.name.orEmpty() }
                                        if (remote.isNotBlank()) {
                                            val cleanSub = RcloneEngine.normalizeSubPath(taskRemoteSubPath)
                                            val dst = "${RcloneEngine.normalizeRemoteFs(remote)}$cleanSub"
                                            RcloneTransferManager.startFolderTransfer(
                                                context = context,
                                                mode = taskMode,
                                                localFolder = taskLocalPath.trim(),
                                                remoteFsPath = dst,
                                                resync = taskMode == RcloneTransferMode.BISYNC && taskBisyncResync,
                                                onFinished = { res ->
                                                    res.onSuccess { msg -> onMessage(msg) }
                                                        .onFailure { err -> onMessage(err.message ?: "Transfer failed") }
                                                }
                                            )
                                            onMessage("Started ${taskMode.label.lowercase(Locale.ROOT)} to $dst")
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.inverseSurface,
                                        contentColor = MaterialTheme.colorScheme.inverseOnSurface
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Start ${taskMode.label}")
                                }
                            }
                        }
                        transferState.lastStatusMessage?.let { status ->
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
                        Spacer(Modifier.height(16.dp))
                    }
                }

                activeTab == RcloneTab.CONFIG -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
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
                                        onMessage("Pasted into rclone.conf — tap Save to apply")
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
                                onClick = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    cm?.setPrimaryClip(ClipData.newPlainText("rclone.conf", configText))
                                    onMessage("Copied rclone.conf")
                                },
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
                            label = { Text("rclone.conf") },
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
                                onClick = {
                                    scope.launch {
                                        configText = RcloneEngine.readConfigText(context)
                                        onMessage("Reloaded rclone.conf")
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Reload")
                            }
                            Button(
                                onClick = {
                                    scope.launch {
                                        RcloneEngine.writeConfigText(context, configText)
                                            .onSuccess {
                                                onMessage("Saved rclone.conf")
                                                loadRemotes()
                                            }
                                            .onFailure { onMessage(it.message ?: "Failed to save config") }
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.inverseSurface,
                                    contentColor = MaterialTheme.colorScheme.inverseOnSurface
                                ),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Save")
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
                        Button(
                            enabled = !rpcRunning,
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
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (rpcRunning) "Running…" else "Execute RPC")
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

    // Lightweight action dialogs (New Folder, Storage Info, Delete confirmation)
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
                TextButton(
                    enabled = folderName.isNotBlank(),
                    onClick = {
                        val target = listOf(currentRemotePath, folderName.trim())
                            .filter { it.isNotEmpty() }
                            .joinToString("/")
                        showNewFolderDialog = false
                        scope.launch {
                            RcloneEngine.mkdir(context, activeRemote.name, target)
                                .onSuccess {
                                    onMessage("Created $folderName")
                                    loadRemoteDirectory(activeRemote, currentRemotePath)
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

    storageInfoTarget?.let { (remote, about) ->
        AlertDialog(
            onDismissRequest = { storageInfoTarget = null },
            title = { Text("${remote.name} Storage") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val total = about.total ?: 0L
                    val used = about.used ?: 0L
                    if (total > 0L) {
                        val frac = (used.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                        LinearProgressIndicator(
                            progress = { frac },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(CircleShape)
                        )
                    }
                    about.used?.let { Text("Used: ${formatBytes(it)}", style = MaterialTheme.typography.bodySmall) }
                    about.free?.let { Text("Free: ${formatBytes(it)}", style = MaterialTheme.typography.bodySmall) }
                    about.total?.let { Text("Total: ${formatBytes(it)}", style = MaterialTheme.typography.bodySmall) }
                    about.trashed?.let { Text("Trash: ${formatBytes(it)}", style = MaterialTheme.typography.bodySmall) }
                    if (about.total == null && about.used == null && about.free == null) {
                        Text("This remote does not report storage quota.", style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { storageInfoTarget = null }) { Text("Close") }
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
                        scope.launch {
                            val res = if (entry.isDir) {
                                RcloneEngine.purgeDir(context, activeRemote.name, entry.path)
                            } else {
                                RcloneEngine.deleteFile(context, activeRemote.name, entry.path)
                            }
                            res.onSuccess {
                                onMessage("Deleted ${entry.name}")
                                loadRemoteDirectory(activeRemote, currentRemotePath)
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

private fun providerIconFor(type: String): ImageVector = when (type.lowercase(Locale.ROOT)) {
    "crypt" -> Icons.Default.Shield
    "s3", "b2", "local", "memory" -> Icons.Default.Storage
    "sftp", "ftp", "smb", "webdav", "http" -> Icons.Default.DesktopWindows
    "union", "combine", "alias", "chunker", "compress" -> Icons.Default.Layers
    else -> Icons.Default.CloudDownload
}

private fun displayNameForRemoteType(type: String): String =
    RcloneProviderPresets.ALL.firstOrNull { it.type.equals(type, ignoreCase = true) }?.displayName
        ?: type.uppercase(Locale.ROOT)

@Composable
private fun RcloneRemoteCard(
    remote: RcloneRemote,
    isServing: Boolean,
    onOpen: () -> Unit,
    onStorageInfo: () -> Unit,
    onSync: () -> Unit,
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
                                text = "STREAMING",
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
                        onClick = {
                            menuExpanded = false
                            onOpen()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Storage info") },
                        onClick = {
                            menuExpanded = false
                            onStorageInfo()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Sync / Copy / Bisync") },
                        onClick = {
                            menuExpanded = false
                            onSync()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(if (isServing) "Stop local stream" else "Start local HTTP stream") },
                        onClick = {
                            menuExpanded = false
                            onToggleStream()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Delete remote") },
                        onClick = {
                            menuExpanded = false
                            onDelete()
                        }
                    )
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
    return when {
        entry.mimeType.startsWith("audio/", ignoreCase = true) || ext in setOf("mp3", "flac", "wav", "m4a", "ogg", "opus") ->
            Icons.Default.Audiotrack
        ext in setOf("zip", "rar", "7z", "tar", "gz", "xz") -> Icons.Default.Archive
        else -> Icons.Default.InsertDriveFile
    }
}

@Composable
private fun RcloneEntryRow(
    entry: RcloneEntry,
    onClick: () -> Unit,
    onStream: (() -> Unit)?,
    onDownload: () -> Unit,
    onDelete: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = entry.isDir || entry.isStreamableMedia, onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.size(38.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = entryIconFor(entry),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp)
                    )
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
                    if (!entry.isDir && entry.size >= 0L) {
                        append(formatBytes(entry.size))
                    } else if (entry.isDir) {
                        append("Folder")
                    }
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
            if (entry.isStreamableMedia && onStream != null) {
                IconButton(onClick = onStream, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = Icons.Default.PlayCircle,
                        contentDescription = "Stream",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Box {
                IconButton(onClick = { menuExpanded = true }, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = "More",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false }
                ) {
                    if (entry.isStreamableMedia && onStream != null) {
                        DropdownMenuItem(
                            text = { Text("Stream in viewer") },
                            onClick = {
                                menuExpanded = false
                                onStream()
                            }
                        )
                    }
                    if (!entry.isDir) {
                        DropdownMenuItem(
                            text = { Text("Download") },
                            onClick = {
                                menuExpanded = false
                                onDownload()
                            }
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("Delete") },
                        onClick = {
                            menuExpanded = false
                            onDelete()
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun RcloneEntryGridCard(
    entry: RcloneEntry,
    onClick: () -> Unit,
    onDownload: () -> Unit,
    onDelete: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = entry.isDir || entry.isStreamableMedia, onClick = onClick)
    ) {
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
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.size(40.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = entryIconFor(entry),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
                Box {
                    IconButton(onClick = { menuExpanded = true }, modifier = Modifier.size(32.dp)) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = "More",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false }
                    ) {
                        if (!entry.isDir) {
                            DropdownMenuItem(
                                text = { Text("Download") },
                                onClick = {
                                    menuExpanded = false
                                    onDownload()
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("Delete") },
                            onClick = {
                                menuExpanded = false
                                onDelete()
                            }
                        )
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
                    Icon(
                        imageVector = Icons.Default.Stop,
                        contentDescription = "Cancel transfer",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            if (transfer.totalBytes > 0L || transfer.totalTransfers > 0) {
                LinearProgressIndicator(
                    progress = { transfer.fraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(CircleShape)
                )
            } else {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(CircleShape)
                )
            }
        }
    }
}

/**
 * Full-screen Round Sync–style provider picker (replaces the old floating modal).
 */
@Composable
private fun RcloneAddProviderScreen(
    onSelectProvider: (RcloneProviderPreset) -> Unit,
    onImportConfig: () -> Unit,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)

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
                                Text(
                                    text = "Import rclone.conf",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "Paste an existing config from Round Sync or desktop rclone",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Icon(
                                imageVector = Icons.Default.ChevronRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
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
                                    text = if (item.requiresOAuth) {
                                        "${item.category} · Browser OAuth"
                                    } else {
                                        item.category
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1
                                )
                            }
                            Icon(
                                imageVector = Icons.Default.ChevronRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }

                if (filteredPresets.isEmpty()) {
                    item(key = "empty_search") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 32.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "No matching providers",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Full-screen Round Sync–style remote configuration & interactive browser OAuth wizard.
 */
@Composable
private fun RcloneConfigureProviderScreen(
    preset: RcloneProviderPreset,
    onBack: () -> Unit,
    onImportConfig: () -> Unit,
    onMessage: (String) -> Unit,
    onCompleted: (remoteName: String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var remoteName by remember(preset) { mutableStateOf(preset.defaultRemoteName) }
    val fieldValues = remember(preset) {
        mutableStateMapOf<String, String>().apply {
            preset.fields.forEach { put(it.key, it.defaultValue) }
        }
    }

    // Round Sync–style Advanced Options toggle (auto-expanded for Google Drive/Photos due to shared client_id retirement)
    val isGoogleOAuth = preset.type == "drive" || preset.type == "googlephotos"
    val primaryFields = remember(preset) {
        if (preset.requiresOAuth) preset.fields.filter { it.key != "client_id" && it.key != "client_secret" }
        else preset.fields
    }
    val advancedOAuthFields = remember(preset) {
        if (preset.requiresOAuth) preset.fields.filter { it.key == "client_id" || it.key == "client_secret" }
        else emptyList()
    }
    var showAdvancedOptions by remember(preset) { mutableStateOf(isGoogleOAuth) }

    // Interactive OAuth / multi-step wizard state
    var wizardStep by remember(preset) { mutableStateOf<RcloneConfigStep?>(null) }
    var wizardAnswer by remember(preset) { mutableStateOf("") }
    var isWorking by remember(preset) { mutableStateOf(false) }
    var capturedAuthUrl by remember(preset) { mutableStateOf<String?>(null) }
    var activeOAuthJob by remember(preset) { mutableStateOf<Job?>(null) }

    fun openBrowserUrl(url: String) {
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
    }

    fun handleBack() {
        stopActiveOAuth()
        if (wizardStep != null) {
            wizardStep = null
        } else {
            onBack()
        }
    }

    fun handleStep(step: RcloneConfigStep) {
        isWorking = false
        capturedAuthUrl = null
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

    BackHandler(onBack = ::handleBack)

    val activeStep = wizardStep

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .testTag("rclone_configure_provider_screen"),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            FileToolFloatingTopBar(
                title = if (activeStep == null) preset.displayName else remoteName.trim(),
                subtitle = if (activeStep == null) "Configure remote" else preset.displayName,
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
                        Button(
                            enabled = !isWorking && RcloneEngine.isValidRemoteName(remoteName),
                            onClick = {
                                isWorking = true
                                scope.launch {
                                    if (preset.requiresOAuth) {
                                        RcloneEngine.startInteractiveCreate(
                                            context = context,
                                            name = remoteName.trim(),
                                            type = preset.type,
                                            parameters = fieldValues.toMap()
                                        ).onSuccess { step ->
                                            handleStep(step)
                                        }.onFailure { err ->
                                            isWorking = false
                                            onMessage(err.message ?: "Failed to start OAuth setup")
                                        }
                                    } else {
                                        RcloneEngine.createRemote(
                                            context = context,
                                            name = remoteName.trim(),
                                            type = preset.type,
                                            parameters = fieldValues.toMap()
                                        ).onSuccess {
                                            isWorking = false
                                            onCompleted(remoteName.trim())
                                        }.onFailure { err ->
                                            isWorking = false
                                            onMessage(err.message ?: "Failed to create remote")
                                        }
                                    }
                                }
                            },
                            shape = RoundedCornerShape(16.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.inverseSurface,
                                contentColor = MaterialTheme.colorScheme.inverseOnSurface
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                        ) {
                            if (isWorking) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.inverseOnSurface
                                )
                                Spacer(Modifier.width(10.dp))
                                Text("Preparing ${preset.displayName}…")
                            } else {
                                Text(if (preset.requiresOAuth) "Continue to Browser Sign-In" else "Create Remote")
                            }
                        }
                    }

                    activeStep.isOAuthLocalPrompt -> {
                        if (isWorking) {
                            OutlinedButton(
                                onClick = { stopActiveOAuth() },
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(50.dp)
                            ) {
                                Text("Cancel Sign-In")
                            }
                        } else {
                            Button(
                                onClick = {
                                    isWorking = true
                                    capturedAuthUrl = null
                                    activeOAuthJob = scope.launch {
                                        try {
                                            RcloneEngine.authorizeOAuthInBrowser(
                                                context = context,
                                                name = remoteName.trim(),
                                                state = activeStep.state,
                                                onOpenAuthUrl = { authUrl ->
                                                    capturedAuthUrl = authUrl
                                                    openBrowserUrl(authUrl)
                                                }
                                            ).onSuccess { nextStep ->
                                                handleStep(nextStep)
                                            }.onFailure { err ->
                                                isWorking = false
                                                capturedAuthUrl = null
                                                activeOAuthJob = null
                                                onMessage(err.message ?: "OAuth sign-in failed")
                                            }
                                        } catch (_: CancellationException) {
                                            isWorking = false
                                            capturedAuthUrl = null
                                            activeOAuthJob = null
                                        }
                                    }
                                },
                                shape = RoundedCornerShape(16.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.inverseSurface,
                                    contentColor = MaterialTheme.colorScheme.inverseOnSurface
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(50.dp)
                            ) {
                                Text("Sign in with ${preset.displayName}")
                            }
                        }
                    }

                    else -> {
                        Button(
                            enabled = !isWorking,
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
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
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
                    // Provider summary header card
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
                                    Icon(
                                        imageVector = providerIconFor(preset.type),
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(24.dp)
                                    )
                                }
                            }
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = preset.displayName,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = if (preset.requiresOAuth) {
                                        "${preset.category} · Authenticates via browser"
                                    } else {
                                        "${preset.category} · Type: ${preset.type}"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    // Remote name
                    OutlinedTextField(
                        value = remoteName,
                        onValueChange = { remoteName = it },
                        label = { Text("Remote name") },
                        placeholder = { Text(preset.defaultRemoteName) },
                        supportingText = {
                            if (remoteName.isNotBlank() && !RcloneEngine.isValidRemoteName(remoteName)) {
                                Text("Use letters, digits, _, ., or - (no spaces or leading -)")
                            }
                        },
                        isError = remoteName.isNotBlank() && !RcloneEngine.isValidRemoteName(remoteName),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    // Primary provider fields
                    primaryFields.forEach { spec ->
                        OutlinedTextField(
                            value = fieldValues[spec.key].orEmpty(),
                            onValueChange = { fieldValues[spec.key] = it },
                            label = { Text(spec.label) },
                            placeholder = if (spec.placeholder.isNotEmpty()) {
                                { Text(spec.placeholder) }
                            } else null,
                            singleLine = true,
                            visualTransformation = if (spec.isSecret) {
                                PasswordVisualTransformation()
                            } else {
                                VisualTransformation.None
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    // Round Sync–style Advanced / Custom OAuth Credentials card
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
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { showAdvancedOptions = !showAdvancedOptions },
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Key,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Text(
                                            text = "Custom OAuth Client ID",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Medium
                                        )
                                    }
                                    Switch(
                                        checked = showAdvancedOptions,
                                        onCheckedChange = { showAdvancedOptions = it }
                                    )
                                }

                                if (showAdvancedOptions) {
                                    if (!preset.oauthHint.isNullOrBlank()) {
                                        Text(
                                            text = preset.oauthHint,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    advancedOAuthFields.forEach { spec ->
                                        OutlinedTextField(
                                            value = fieldValues[spec.key].orEmpty(),
                                            onValueChange = { fieldValues[spec.key] = it },
                                            label = { Text(spec.label) },
                                            placeholder = if (spec.placeholder.isNotEmpty()) {
                                                { Text(spec.placeholder) }
                                            } else null,
                                            singleLine = true,
                                            visualTransformation = if (spec.isSecret) {
                                                PasswordVisualTransformation()
                                            } else {
                                                VisualTransformation.None
                                            },
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    }
                                    if (isGoogleOAuth) {
                                        OutlinedButton(
                                            onClick = onImportConfig,
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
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
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(26.dp),
                                            strokeWidth = 2.5.dp
                                        )
                                    } else {
                                        Icon(
                                            imageVector = providerIconFor(preset.type),
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.size(26.dp)
                                        )
                                    }
                                }
                            }
                            Text(
                                text = if (isWorking) "Waiting for Browser Sign-In" else "Authorize ${preset.displayName}",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = if (isWorking) {
                                    "Approve access in your browser, then switch back to this screen to finish."
                                } else {
                                    "Tap below to open ${preset.displayName} sign-in in your browser. Rclone will capture the token automatically over localhost."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            capturedAuthUrl?.let { url ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    FilledTonalButton(
                                        onClick = { openBrowserUrl(url) },
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("Open Browser")
                                    }
                                    OutlinedButton(
                                        onClick = { copyUrlToClipboard(url) },
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("Copy Link")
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
                                        color = if (selected) {
                                            MaterialTheme.colorScheme.inverseSurface
                                        } else {
                                            MaterialTheme.colorScheme.surfaceContainer
                                        },
                                        border = BorderStroke(
                                            1.dp,
                                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                                        ),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 14.dp, vertical = 12.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            Column(Modifier.weight(1f)) {
                                                Text(
                                                    text = ex.help.ifBlank { ex.value },
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = FontWeight.Medium,
                                                    color = if (selected) {
                                                        MaterialTheme.colorScheme.inverseOnSurface
                                                    } else {
                                                        MaterialTheme.colorScheme.onSurface
                                                    }
                                                )
                                                if (ex.help.isNotBlank() && ex.value.isNotBlank() && ex.help != ex.value) {
                                                    Text(
                                                        text = ex.value,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = if (selected) {
                                                            MaterialTheme.colorScheme.inverseOnSurface.copy(alpha = 0.75f)
                                                        } else {
                                                            MaterialTheme.colorScheme.onSurfaceVariant
                                                        },
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                            }
                                            if (selected) {
                                                Icon(
                                                    imageVector = Icons.Default.Check,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.inverseOnSurface,
                                                    modifier = Modifier.size(18.dp)
                                                )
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
                                visualTransformation = if (activeStep.isPassword) {
                                    PasswordVisualTransformation()
                                } else {
                                    VisualTransformation.None
                                },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            }
        }
    }
}
