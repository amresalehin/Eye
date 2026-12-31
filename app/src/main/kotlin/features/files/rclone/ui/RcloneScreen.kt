package com.amresalehin.emre.files.rclone

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.files.explorer.FileEntry
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.ui.Alignment
import com.amresalehin.emre.files.explorer.FileViewerMode
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.outlined.Delete
import com.amresalehin.emre.gallery.albums.CatalogueSelectionAction
import com.amresalehin.emre.gallery.albums.CollectionSelectionActionBar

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
    val state = rememberRcloneScreenState(
        localStorageRoot = localStorageRoot,
        onOpenMediaInViewer = onOpenMediaInViewer,
        onOpenFileInViewer = onOpenFileInViewer,
        onMessage = onMessage
    )
    val transferState by RcloneTransferManager.state.collectAsState()
    val activeServers by RcloneServeManager.servers.collectAsState()

    val importFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            state.handlePickedImportUri(uri)
        }
    }

    val exportConfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri != null) {
            state.exportConfigToUri(uri)
        }
    }

    val exportZipLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        if (uri != null) {
            state.exportBackupZipToUri(uri)
        }
    }

    fun launchImportFilePicker() {
        importFileLauncher.launch(arrayOf("*/*"))
    }

    LaunchedEffect(Unit) {
        state.loadRemotes()
    }

    DisposableEffect(Unit) {
        onDispose {
            state.dispose()
        }
    }

    // Dedicated full-screen Round Sync subscreens or main tabbed/browser scaffold
    when (val currentRoute = state.route) {
        is RcloneRoute.AddProviderPicker -> {
            RcloneAddProviderScreen(
                isVisible = isVisible,
                onSelectProvider = { preset ->
                    state.route = RcloneRoute.ConfigureProvider(preset)
                },
                onImportConfig = ::launchImportFilePicker,
                onBack = { state.route = RcloneRoute.Root }
            )
        }

        is RcloneRoute.ConfigureProvider -> {
            RcloneConfigureProviderScreen(
                preset = currentRoute.preset,
                editingRemoteName = currentRoute.editingRemoteName,
                initialParams = currentRoute.initialParams,
                isVisible = isVisible,
                onBack = {
                    state.route = if (currentRoute.editingRemoteName != null) {
                        RcloneRoute.Root
                    } else {
                        RcloneRoute.AddProviderPicker
                    }
                },
                onImportConfig = ::launchImportFilePicker,
                onMessage = onMessage,
                onCompleted = { savedName ->
                    val wasEdit = currentRoute.editingRemoteName != null
                    state.route = RcloneRoute.Root
                    state.activeTab = RcloneTab.REMOTES
                    onMessage(if (wasEdit) "Updated $savedName" else "Added remote $savedName")
                    state.loadRemotes()
                }
            )
        }

        is RcloneRoute.RemoteDetails -> {
            RcloneRemoteDetailsScreen(
                remote = currentRoute.remote,
                activeServe = activeServers[currentRoute.remote.name],
                isVisible = isVisible,
                onBrowse = { state.loadRemoteDirectory(currentRoute.remote, "") },
                onEdit = { state.openEditRemote(currentRoute.remote) },
                onNewTask = {
                    state.route = RcloneRoute.EditTask(
                        existing = null,
                        prefillRemoteName = currentRoute.remote.name,
                        prefillRemotePath = ""
                    )
                },
                onToggleStream = {
                    val isServing = activeServers[currentRoute.remote.name] != null
                    state.toggleRemoteServe(currentRoute.remote.name, isServing)
                },
                onCopyUrl = { url -> state.copyText("Rclone Serve URL", url, "Copied stream URL") },
                onDelete = {
                    state.route = RcloneRoute.Root
                    state.pendingDeleteRemote = currentRoute.remote
                },
                onBack = { state.route = RcloneRoute.Root }
            )
        }

        is RcloneRoute.EditTask -> {
            RcloneEditTaskScreen(
                remotes = state.remotes,
                localStorageRoot = localStorageRoot,
                existingTask = currentRoute.existing,
                prefillRemoteName = currentRoute.prefillRemoteName,
                prefillRemotePath = currentRoute.prefillRemotePath,
                isVisible = isVisible,
                onSave = state::saveTask,
                onBack = {
                    state.route = RcloneRoute.Root
                    state.activeTab = RcloneTab.TRANSFERS
                }
            )
        }

        else -> {
            val activeRemote = state.activeRemote
            val currentRemotePath = state.currentRemotePath
            val inSelectionMode = state.inSelectionMode

            BackHandler(enabled = isVisible && activeRemote != null) {
                state.handleBrowserBack()
            }

            val currentRemoteServer = activeRemote?.let { activeServers[it.name] }
            val hasPreviewableEntries = remember(state.entries) { state.entries.any { it.isImage || it.isVideo } }
            LaunchedEffect(activeRemote?.name, hasPreviewableEntries) {
                val remote = activeRemote ?: return@LaunchedEffect
                if (hasPreviewableEntries && activeServers[remote.name] == null) {
                    RcloneServeManager.ensureHttpServer(context, remote.name)
                }
            }

            Scaffold(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("rclone_screen"),
                containerColor = MaterialTheme.colorScheme.background,
                topBar = {
                    RcloneTopBar(
                        state = state,
                        currentRemoteServer = currentRemoteServer,
                        onBack = onBack,
                        transferProgressLabel = transferState.activeTransfer?.let { active ->
                            when {
                                active.totalBytes > 0L -> "${((active.bytes.toFloat() / active.totalBytes.toFloat()) * 100f).toInt().coerceIn(0, 100)}%"
                                active.totalTransfers > 0 -> "${active.transfers}/${active.totalTransfers}"
                                else -> "…"
                            }
                        },
                        onCancelTransfer = transferState.activeTransfer?.let {
                            { RcloneTransferManager.cancelActiveJob(context) }
                        }
                    )
                },
                bottomBar = {
                    when {
                        inSelectionMode && activeRemote != null -> {
                            CollectionSelectionActionBar(
                                actions = listOf(
                                    CatalogueSelectionAction(
                                        label = "Download",
                                        icon = Icons.Default.Download,
                                        onClick = { state.downloadSelectedFiles() }
                                    ),
                                    CatalogueSelectionAction(
                                        label = "Delete",
                                        icon = Icons.Outlined.Delete,
                                        isDestructive = true,
                                        onClick = { state.pendingBatchDelete = true }
                                    )
                                ),
                                modifier = Modifier
                                    .navigationBarsPadding()
                                    .padding(horizontal = 16.dp, vertical = 12.dp)
                            )
                        }
                        activeRemote == null -> {
                            RcloneBottomNavigationBar(
                                activeTab = state.activeTab,
                                onSelectTab = { state.activeTab = it },
                                modifier = Modifier
                                    .navigationBarsPadding()
                                    .padding(horizontal = 16.dp, vertical = 12.dp)
                            )
                        }
                    }
                },
                floatingActionButton = {
                    when {
                        activeRemote != null && !inSelectionMode -> {
                            RcloneBrowserFabSpeedDial(
                                expanded = state.browserFabExpanded,
                                isServing = currentRemoteServer != null,
                                onToggleExpanded = { state.browserFabExpanded = !state.browserFabExpanded },
                                onToggleServe = {
                                    state.browserFabExpanded = false
                                    state.toggleRemoteServe(
                                        remoteName = activeRemote.name,
                                        isCurrentlyServing = currentRemoteServer != null,
                                        copyOnStart = true
                                    )
                                },
                                onSyncFolder = {
                                    state.browserFabExpanded = false
                                    state.route = RcloneRoute.EditTask(
                                        existing = null,
                                        prefillRemoteName = activeRemote.name,
                                        prefillRemotePath = currentRemotePath
                                    )
                                },
                                onNewFolder = {
                                    state.browserFabExpanded = false
                                    state.showNewFolderDialog = true
                                }
                            )
                        }

                        activeRemote == null && state.activeTab == RcloneTab.REMOTES -> {
                            FloatingActionButton(
                                onClick = { state.route = RcloneRoute.AddProviderPicker },
                                shape = RoundedCornerShape(18.dp),
                                containerColor = MaterialTheme.colorScheme.inverseSurface,
                                contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                                modifier = Modifier.testTag("rclone_add_remote_button")
                            ) {
                                Icon(Icons.Outlined.Add, contentDescription = "Add remote")
                            }
                        }

                        activeRemote == null && state.activeTab == RcloneTab.TRANSFERS -> {
                            FloatingActionButton(
                                onClick = {
                                    if (state.remotes.isEmpty()) {
                                        onMessage("Add a remote first")
                                    } else {
                                        state.route = RcloneRoute.EditTask(
                                            existing = null,
                                            prefillRemoteName = state.remotes.first().name
                                        )
                                    }
                                },
                                shape = RoundedCornerShape(18.dp),
                                containerColor = MaterialTheme.colorScheme.inverseSurface,
                                contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                                modifier = Modifier.testTag("rclone_add_task_button")
                            ) {
                                Icon(Icons.Outlined.Add, contentDescription = "New sync task")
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
                    // Active transfer progress is now rendered as a compact pill inside RcloneTopBar (tap to cancel).

                    if (!state.isAvailable && state.activeTab != RcloneTab.CONFIG) {
                        RcloneUnavailableBanner(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                        )
                    }

                    val rcloneHaptic = LocalHapticFeedback.current
                    val rclonePullRefreshState = rememberPullToRefreshState()
                    PullToRefreshBox(
                        isRefreshing = state.isLoading,
                        onRefresh = {
                            rcloneHaptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            if (activeRemote != null) {
                                state.loadRemoteDirectory(activeRemote, currentRemotePath)
                            } else {
                                state.loadRemotes()
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                        state = rclonePullRefreshState,
                        indicator = {
                            PullToRefreshDefaults.Indicator(
                                state = rclonePullRefreshState,
                                isRefreshing = state.isLoading,
                                modifier = Modifier.align(Alignment.TopCenter)
                            )
                        }
                    ) {
                    when {
                        activeRemote != null -> {
                            RcloneBrowserContent(
                                activeRemote = activeRemote,
                                currentRemotePath = currentRemotePath,
                                currentRemoteServer = currentRemoteServer,
                                state = state
                            )
                        }

                        state.activeTab == RcloneTab.REMOTES -> {
                            RcloneRemotesTab(
                                remotes = state.remotes,
                                searchQuery = state.searchQuery,
                                isLoading = state.isLoading,
                                activeServers = activeServers,
                                onAddRemote = { state.route = RcloneRoute.AddProviderPicker },
                                onImportConfig = ::launchImportFilePicker,
                                onOpenRemote = { remote -> state.loadRemoteDirectory(remote, "") },
                                onRemoteDetails = { remote -> state.route = RcloneRoute.RemoteDetails(remote) },
                                onEditRemote = state::openEditRemote,
                                onNewTaskForRemote = { remote ->
                                    state.route = RcloneRoute.EditTask(existing = null, prefillRemoteName = remote.name)
                                },
                                onToggleStream = { remote, isServing ->
                                    state.toggleRemoteServe(remote.name, isServing)
                                },
                                onDeleteRemote = { remote -> state.pendingDeleteRemote = remote }
                            )
                        }

                        state.activeTab == RcloneTab.TRANSFERS -> {
                            RcloneTasksTab(
                                savedTasks = state.savedTasks,
                                hasRemotes = state.remotes.isNotEmpty(),
                                isTransferBusy = transferState.activeTransfer != null,
                                lastStatusMessage = transferState.lastStatusMessage,
                                onCreateTask = {
                                    if (state.remotes.isEmpty()) {
                                        onMessage("Add a remote first")
                                    } else {
                                        state.route = RcloneRoute.EditTask(
                                            existing = null,
                                            prefillRemoteName = state.remotes.first().name
                                        )
                                    }
                                },
                                onRunTask = state::runSavedTask,
                                onEditTask = { task -> state.route = RcloneRoute.EditTask(existing = task) },
                                onDeleteTask = state::deleteTask
                            )
                        }

                        state.activeTab == RcloneTab.CONFIG -> {
                            RcloneConfigTab(
                                activeServers = activeServers,
                                configText = state.configText,
                                hasConfigChanges = state.hasConfigChanges,
                                hasSavedTasks = state.savedTasks.isNotEmpty(),
                                savingConfig = state.savingConfig,
                                onConfigTextChange = { state.configText = it },
                                onCopyText = state::copyText,
                                onStopServer = { remoteName -> state.stopRemoteServe(remoteName) },
                                onImportFile = ::launchImportFilePicker,
                                onExportConf = { exportConfLauncher.launch("rclone.conf") },
                                onExportZip = { exportZipLauncher.launch("emre-rclone-backup.zip") },
                                onPasteConfig = state::pasteConfigFromClipboard,
                                onReloadConfig = state::reloadConfig,
                                onSaveConfig = state::saveConfig
                            )
                        }

                        state.activeTab == RcloneTab.RPC -> {
                            RcloneRpcTab(
                                rpcMethod = state.rpcMethod,
                                rpcPayload = state.rpcPayload,
                                rpcOutput = state.rpcOutput,
                                rpcRunning = state.rpcRunning,
                                onRpcMethodChange = { state.rpcMethod = it },
                                onRpcPayloadChange = { state.rpcPayload = it },
                                onExecuteRpc = state::executeRpc,
                                onCopyOutput = { state.copyText("Rclone RPC", state.rpcOutput, "Copied RPC output") }
                            )
                        }
                    }
                    }
                }
            }
        }
    }

    RcloneDialogs(state = state)
}
