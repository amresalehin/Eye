package com.amresalehin.emregallery.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CompareArrows
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.amresalehin.emregallery.data.MediaItem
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

private enum class RcloneTab(val label: String) {
    REMOTES("Remotes"),
    CONFIG("Config"),
    RPC("RPC")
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

    var activeTab by remember { mutableStateOf(RcloneTab.REMOTES) }
    var searchQuery by remember { mutableStateOf("") }
    var isAvailable by remember { mutableStateOf(RcloneEngine.isAvailable()) }
    var versionInfo by remember { mutableStateOf<RcloneVersionInfo?>(null) }
    var remotes by remember { mutableStateOf<List<RcloneRemote>>(emptyList()) }
    var isLoading by remember { mutableStateOf(false) }

    // Remote browser state
    var activeRemote by remember { mutableStateOf<RcloneRemote?>(null) }
    var currentRemotePath by remember { mutableStateOf("") }
    var entries by remember { mutableStateOf<List<RcloneEntry>>(emptyList()) }

    // Config editor state
    var configText by remember { mutableStateOf("") }

    // RPC console state
    var rpcMethod by remember { mutableStateOf("core/version") }
    var rpcPayload by remember { mutableStateOf("{}") }
    var rpcOutput by remember { mutableStateOf("") }
    var rpcRunning by remember { mutableStateOf(false) }

    // Dialog states
    var showAddRemoteDialog by remember { mutableStateOf(false) }
    var showNewFolderDialog by remember { mutableStateOf(false) }
    var showSyncDialog by remember { mutableStateOf(false) }
    var pendingDeleteRemote by remember { mutableStateOf<RcloneRemote?>(null) }
    var pendingDeleteEntry by remember { mutableStateOf<RcloneEntry?>(null) }

    fun loadRemotes() {
        scope.launch {
            isLoading = true
            isAvailable = RcloneEngine.isAvailable()
            if (isAvailable) {
                versionInfo = RcloneEngine.getVersion(context)
                RcloneEngine.listRemotes(context)
                    .onSuccess { remotes = it }
                    .onFailure { onMessage(it.message ?: "Failed to load remotes") }
            }
            configText = RcloneEngine.readConfigText(context)
            isLoading = false
        }
    }

    fun loadRemoteDirectory(remote: RcloneRemote, path: String) {
        scope.launch {
            isLoading = true
            RcloneEngine.listEntries(context, remote.name, path)
                .onSuccess {
                    activeRemote = remote
                    currentRemotePath = RcloneEngine.normalizeSubPath(path)
                    entries = it
                }
                .onFailure { onMessage(it.message ?: "Failed to list ${remote.name}:/$path") }
            isLoading = false
        }
    }

    fun streamRemoteMedia(remote: RcloneRemote, target: RcloneEntry) {
        scope.launch {
            val serverRes = RcloneServeManager.ensureHttpServer(context, remote.name)
            serverRes.onSuccess { server ->
                val siblingEntries = entries.filter { it.isStreamableMedia }
                val siblingMedia = siblingEntries.map { RcloneServeManager.toStreamMediaItem(server, it) }
                val targetItem = RcloneServeManager.toStreamMediaItem(server, target)
                val list = if (siblingMedia.any { it.uri == targetItem.uri }) siblingMedia else listOf(targetItem)
                onOpenMediaInViewer(targetItem, list)
            }.onFailure { err ->
                onMessage(err.message ?: "Failed to start local stream")
            }
        }
    }

    LaunchedEffect(Unit) {
        loadRemotes()
    }

    BackHandler(enabled = activeRemote != null) {
        val current = currentRemotePath
        val remote = activeRemote
        if (remote != null && current.isNotEmpty()) {
            val parent = current.substringBeforeLast('/', "")
            loadRemoteDirectory(remote, parent)
        } else {
            activeRemote = null
            currentRemotePath = ""
            entries = emptyList()
            searchQuery = ""
        }
    }

    val currentRemoteServer = activeRemote?.let { activeServers[it.name] }

    val topTitle = when {
        activeRemote != null -> {
            val sub = currentRemotePath.substringAfterLast('/')
            if (sub.isNotBlank()) sub else activeRemote!!.name
        }
        else -> "Rclone"
    }
    val topSubtitle = when {
        activeRemote != null && currentRemoteServer != null ->
            "${activeRemote!!.name}:/${currentRemotePath} · Streaming"
        activeRemote != null -> "${activeRemote!!.name}:/${currentRemotePath}"
        versionInfo != null -> versionInfo!!.version
        !isAvailable -> "Runtime not built"
        else -> null
    }

    Surface(
        modifier = Modifier
            .fillMaxSize()
            .testTag("rclone_screen"),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            FileToolFloatingTopBar(
                title = topTitle,
                subtitle = topSubtitle,
                onBack = {
                    val remote = activeRemote
                    if (remote != null) {
                        if (currentRemotePath.isNotEmpty()) {
                            loadRemoteDirectory(remote, currentRemotePath.substringBeforeLast('/', ""))
                        } else {
                            activeRemote = null
                            currentRemotePath = ""
                            entries = emptyList()
                            searchQuery = ""
                        }
                    } else {
                        onBack()
                    }
                },
                searchQuery = if (activeTab == RcloneTab.REMOTES) searchQuery else null,
                onSearchQueryChange = if (activeTab == RcloneTab.REMOTES) { q -> searchQuery = q } else null,
                searchPlaceholder = if (activeRemote != null) "Filter files…" else "Filter remotes…",
                actions = {
                    if (activeRemote != null) {
                        if (currentRemoteServer != null) {
                            IconButton(onClick = {
                                val remoteName = activeRemote!!.name
                                scope.launch {
                                    RcloneServeManager.stopRemoteServer(context, remoteName)
                                    onMessage("Stopped local stream for $remoteName")
                                }
                            }) {
                                Icon(
                                    imageVector = Icons.Default.Stop,
                                    contentDescription = "Stop local stream",
                                    tint = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                        IconButton(onClick = { showNewFolderDialog = true }) {
                            Icon(
                                imageVector = Icons.Default.CreateNewFolder,
                                contentDescription = "New folder",
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        IconButton(onClick = { showSyncDialog = true }) {
                            Icon(
                                imageVector = Icons.Default.CompareArrows,
                                contentDescription = "Copy, sync or bisync",
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    } else if (activeTab == RcloneTab.REMOTES) {
                        IconButton(
                            onClick = { showAddRemoteDialog = true },
                            modifier = Modifier.testTag("rclone_add_remote_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Add,
                                contentDescription = "Add remote",
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                    IconButton(onClick = {
                        val remote = activeRemote
                        if (remote != null) loadRemoteDirectory(remote, currentRemotePath)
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

            transferState.activeTransfer?.let { active ->
                RcloneActiveTransferBanner(
                    transfer = active,
                    onCancel = { RcloneTransferManager.cancelActiveJob(context) },
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
                )
            }

            if (activeRemote == null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    FileToolScrollableChoicePillRow(
                        options = RcloneTab.entries,
                        selectedOption = activeTab,
                        labelFor = { it.label },
                        onSelect = { activeTab = it }
                    )
                }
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
                    val filteredEntries = remember(entries, searchQuery) {
                        val q = searchQuery.trim().lowercase(Locale.ROOT)
                        if (q.isEmpty()) entries else entries.filter { it.name.lowercase(Locale.ROOT).contains(q) }
                    }
                    if (isLoading) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(strokeWidth = 2.dp)
                        }
                    } else if (filteredEntries.isEmpty()) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                text = "Empty folder",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(
                                start = 14.dp,
                                end = 14.dp,
                                top = 8.dp,
                                bottom = 28.dp
                            ),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(filteredEntries, key = { "${it.isDir}:${it.path}" }) { entry ->
                                RcloneEntryRow(
                                    entry = entry,
                                    onClick = {
                                        val remote = activeRemote ?: return@RcloneEntryRow
                                        when {
                                            entry.isDir -> loadRemoteDirectory(remote, entry.path)
                                            entry.isStreamableMedia -> streamRemoteMedia(remote, entry)
                                        }
                                    },
                                    onDownload = {
                                        val remote = activeRemote ?: return@RcloneEntryRow
                                        val dstDir = File(localStorageRoot, "Download/Rclone/${remote.name}")
                                        RcloneTransferManager.startDownloadFile(
                                            context = context,
                                            remoteName = remote.name,
                                            remotePath = entry.path,
                                            localDestDir = dstDir,
                                            fileName = entry.name,
                                            onFinished = { res ->
                                                res.onSuccess {
                                                    onMessage("Saved to Download/Rclone/${remote.name}/${entry.name}")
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
                            Icon(
                                imageVector = Icons.Default.CloudDownload,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(40.dp)
                            )
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = "No remotes configured",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(Modifier.height(12.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                FilledTonalButton(onClick = { showAddRemoteDialog = true }) {
                                    Text("Add Remote")
                                }
                                OutlinedButton(onClick = { activeTab = RcloneTab.CONFIG }) {
                                    Text("Edit rclone.conf")
                                }
                            }
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(
                                start = 14.dp,
                                end = 14.dp,
                                top = 8.dp,
                                bottom = 28.dp
                            ),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(filteredRemotes, key = { it.name }) { remote ->
                                val isServing = activeServers.containsKey(remote.name)
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    border = BorderStroke(
                                        1.dp,
                                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                                    ),
                                    onClick = { loadRemoteDirectory(remote, "") },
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
                                            modifier = Modifier.size(40.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    imageVector = Icons.Default.CloudDownload,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.onSurface,
                                                    modifier = Modifier.size(20.dp)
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
                                            Text(
                                                text = if (isServing) "${remote.type} · Streaming" else remote.type,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1
                                            )
                                        }
                                        IconButton(onClick = { pendingDeleteRemote = remote }) {
                                            Icon(
                                                imageVector = Icons.Default.Delete,
                                                contentDescription = "Delete remote",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(20.dp)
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
                        }
                    }
                }

                activeTab == RcloneTab.CONFIG -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .navigationBarsPadding()
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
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
                            FilledTonalButton(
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
                            .navigationBarsPadding()
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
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
                            maxLines = 6,
                            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            modifier = Modifier.fillMaxWidth()
                        )
                        FilledTonalButton(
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

    if (showAddRemoteDialog) {
        AddRcloneRemoteDialog(
            onDismiss = { showAddRemoteDialog = false },
            onOpenConfigTab = {
                showAddRemoteDialog = false
                activeTab = RcloneTab.CONFIG
            },
            onMessage = onMessage,
            onCompleted = { createdName ->
                showAddRemoteDialog = false
                onMessage("Added remote $createdName")
                loadRemotes()
            }
        )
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
                TextButton(
                    enabled = folderName.isNotBlank(),
                    onClick = {
                        val remote = activeRemote!!
                        val target = listOf(currentRemotePath, folderName.trim())
                            .filter { it.isNotEmpty() }
                            .joinToString("/")
                        showNewFolderDialog = false
                        scope.launch {
                            RcloneEngine.mkdir(context, remote.name, target)
                                .onSuccess {
                                    onMessage("Created $folderName")
                                    loadRemoteDirectory(remote, currentRemotePath)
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

    if (showSyncDialog && activeRemote != null) {
        var localPath by remember { mutableStateOf(File(localStorageRoot, "DCIM").absolutePath) }
        var selectedMode by remember { mutableStateOf(RcloneTransferMode.COPY) }
        var bisyncResync by remember { mutableStateOf(true) }
        val modes = remember { listOf(RcloneTransferMode.COPY, RcloneTransferMode.SYNC, RcloneTransferMode.BISYNC) }

        AlertDialog(
            onDismissRequest = { showSyncDialog = false },
            title = { Text("Transfer to ${activeRemote!!.name}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = localPath,
                        onValueChange = { localPath = it },
                        label = { Text("Local folder") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    FileToolScrollableChoicePillRow(
                        options = modes,
                        selectedOption = selectedMode,
                        labelFor = {
                            when (it) {
                                RcloneTransferMode.COPY -> "Copy"
                                RcloneTransferMode.SYNC -> "Sync"
                                RcloneTransferMode.BISYNC -> "Bisync"
                                RcloneTransferMode.DOWNLOAD -> "Download"
                            }
                        },
                        onSelect = { selectedMode = it }
                    )
                    if (selectedMode == RcloneTransferMode.BISYNC) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { bisyncResync = !bisyncResync }
                        ) {
                            Checkbox(
                                checked = bisyncResync,
                                onCheckedChange = { bisyncResync = it }
                            )
                            Text(
                                text = "Initial resync (--resync)",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = localPath.isNotBlank(),
                    onClick = {
                        val remote = activeRemote!!
                        val dst = "${RcloneEngine.normalizeRemoteFs(remote.name)}$currentRemotePath"
                        showSyncDialog = false
                        RcloneTransferManager.startFolderTransfer(
                            context = context,
                            mode = selectedMode,
                            localFolder = localPath.trim(),
                            remoteFsPath = dst,
                            resync = selectedMode == RcloneTransferMode.BISYNC && bisyncResync,
                            onFinished = { res ->
                                res.onSuccess { msg -> onMessage(msg) }
                                    .onFailure { err -> onMessage(err.message ?: "Transfer failed") }
                            }
                        )
                        onMessage("Started ${selectedMode.label.lowercase()}…")
                    }
                ) { Text("Start") }
            },
            dismissButton = {
                TextButton(onClick = { showSyncDialog = false }) { Text("Cancel") }
            }
        )
    }

    pendingDeleteRemote?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeleteRemote = null },
            title = { Text("Delete ${target.name}?") },
            text = { Text("Removes ${target.name} from rclone.conf. Remote cloud files are not deleted.") },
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
        val remote = activeRemote
        AlertDialog(
            onDismissRequest = { pendingDeleteEntry = null },
            title = { Text("Delete ${entry.name}?") },
            text = { Text("Permanently deletes this ${if (entry.isDir) "folder" else "file"} on ${remote?.name}.") },
            confirmButton = {
                TextButton(onClick = {
                    pendingDeleteEntry = null
                    if (remote != null) {
                        scope.launch {
                            val res = if (entry.isDir) {
                                RcloneEngine.purgeDir(context, remote.name, entry.path)
                            } else {
                                RcloneEngine.deleteFile(context, remote.name, entry.path)
                            }
                            res.onSuccess {
                                onMessage("Deleted ${entry.name}")
                                loadRemoteDirectory(remote, currentRemotePath)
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

@Composable
private fun RcloneEntryRow(
    entry: RcloneEntry,
    onClick: () -> Unit,
    onDownload: () -> Unit,
    onDelete: () -> Unit
) {
    val icon = when {
        entry.isDir -> Icons.Default.Folder
        entry.isVideo -> Icons.Default.Videocam
        entry.isImage -> Icons.Default.Image
        else -> Icons.Default.InsertDriveFile
    }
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
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(22.dp)
            )
            Column(Modifier.weight(1f)) {
                Text(
                    text = entry.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!entry.isDir && entry.size >= 0L) {
                    Text(
                        text = if (entry.isStreamableMedia) "${formatBytes(entry.size)} · Tap to stream" else formatBytes(entry.size),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (!entry.isDir) {
                IconButton(onClick = onDownload, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = Icons.Default.Download,
                        contentDescription = "Download",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            IconButton(onClick = onDelete, modifier = Modifier.size(36.dp)) {
                Icon(
                    imageVector = Icons.Default.Delete,
                    contentDescription = "Delete",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun AddRcloneRemoteDialog(
    onDismiss: () -> Unit,
    onOpenConfigTab: () -> Unit,
    onMessage: (String) -> Unit,
    onCompleted: (remoteName: String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var providerSearch by remember { mutableStateOf("") }
    var selectedPreset by remember { mutableStateOf<RcloneProviderPreset?>(null) }
    var remoteName by remember { mutableStateOf("") }
    val fieldValues = remember(selectedPreset) {
        mutableStateMapOf<String, String>().apply {
            selectedPreset?.fields?.forEach { put(it.key, it.defaultValue) }
        }
    }

    // Interactive OAuth / multi-step wizard state
    var wizardStep by remember { mutableStateOf<RcloneConfigStep?>(null) }
    var wizardAnswer by remember { mutableStateOf("") }
    var isWorking by remember { mutableStateOf(false) }
    var capturedAuthUrl by remember { mutableStateOf<String?>(null) }
    var activeOAuthJob by remember { mutableStateOf<Job?>(null) }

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

    fun cancelAndDismiss() {
        val runningJob = activeOAuthJob
        activeOAuthJob = null
        runningJob?.cancel()
        if (isWorking) {
            scope.launch { runCatching { RcloneEngine.stopOAuthServer(context) } }
        }
        isWorking = false
        capturedAuthUrl = null
        onDismiss()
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

    val preset = selectedPreset
    val activeStep = wizardStep

    AlertDialog(
        onDismissRequest = { cancelAndDismiss() },
        title = {
            Text(
                when {
                    activeStep != null -> "Configure ${remoteName.trim()}"
                    preset != null -> preset.displayName
                    else -> "Add Service"
                }
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                when {
                    preset == null -> {
                        OutlinedTextField(
                            value = providerSearch,
                            onValueChange = { providerSearch = it },
                            placeholder = { Text("Search services (OneDrive, Dropbox, Drive…)") },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Search,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        val filteredPresets = remember(providerSearch) {
                            val q = providerSearch.trim().lowercase(Locale.ROOT)
                            if (q.isEmpty()) RcloneProviderPresets.ALL
                            else RcloneProviderPresets.ALL.filter {
                                it.displayName.lowercase(Locale.ROOT).contains(q) ||
                                    it.type.lowercase(Locale.ROOT).contains(q) ||
                                    it.category.lowercase(Locale.ROOT).contains(q)
                            }
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 300.dp)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            filteredPresets.forEach { item ->
                                Surface(
                                    onClick = {
                                        selectedPreset = item
                                        remoteName = item.defaultRemoteName
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    border = BorderStroke(
                                        1.dp,
                                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                text = item.displayName,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = if (item.requiresOAuth) "${item.category} · Browser Sign-In" else item.category,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1
                                            )
                                        }
                                        Icon(
                                            imageVector = Icons.Default.ChevronRight,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                            if (filteredPresets.isEmpty()) {
                                Text(
                                    text = "No matching services",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(vertical = 12.dp)
                                )
                            }
                        }
                        OutlinedButton(
                            onClick = onOpenConfigTab,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Paste / Import rclone.conf")
                        }
                    }

                    activeStep == null -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = if (preset.requiresOAuth) "Browser OAuth setup" else "${preset.category} (${preset.type})",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            TextButton(
                                enabled = !isWorking,
                                onClick = {
                                    selectedPreset = null
                                    remoteName = ""
                                }
                            ) {
                                Text("Change")
                            }
                        }
                        if (!preset.oauthHint.isNullOrBlank()) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = BorderStroke(
                                    1.dp,
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = preset.oauthHint,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(10.dp)
                                )
                            }
                        }
                        OutlinedTextField(
                            value = remoteName,
                            onValueChange = { remoteName = it },
                            label = { Text("Remote name") },
                            placeholder = { Text(preset.defaultRemoteName) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        preset.fields.forEach { spec ->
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
                        if (isWorking) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                Text("Starting ${preset.displayName}…", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }

                    activeStep.isOAuthLocalPrompt -> {
                        Text(
                            text = "Sign in with ${preset.displayName} in your browser. Once approved, return here to finish setup.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (isWorking) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                Text(
                                    text = if (capturedAuthUrl != null) "Waiting for browser approval…" else "Starting local auth listener…",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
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
                        } else {
                            FilledTonalButton(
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
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Sign in in Browser")
                            }
                        }
                    }

                    else -> {
                        if (activeStep.error.isNotBlank()) {
                            Text(
                                text = activeStep.error,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                        Text(
                            text = activeStep.optionHelp.ifBlank { activeStep.optionName },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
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
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(max = 220.dp)
                                        .verticalScroll(rememberScrollState()),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    activeStep.examples.forEach { ex ->
                                        val selected = wizardAnswer == ex.value
                                        Surface(
                                            onClick = { wizardAnswer = ex.value },
                                            shape = RoundedCornerShape(10.dp),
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
                                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Column(Modifier.weight(1f)) {
                                                    Text(
                                                        text = ex.help.ifBlank { ex.value },
                                                        style = MaterialTheme.typography.bodySmall,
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
                                                        modifier = Modifier.size(16.dp)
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
        },
        confirmButton = {
            when {
                preset == null -> Unit
                activeStep == null -> {
                    TextButton(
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
                        }
                    ) { Text(if (preset.requiresOAuth) "Continue" else "Create") }
                }
                !activeStep.isOAuthLocalPrompt -> {
                    TextButton(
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
                        }
                    ) { Text("Next") }
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = { cancelAndDismiss() }
            ) { Text("Cancel") }
        }
    )
}
