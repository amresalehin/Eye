package com.amresalehin.emre.files.rclone

import com.amresalehin.emre.core.ui.EmreTextField
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CompareArrows
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.io.File
import java.util.Locale
import com.amresalehin.emre.files.explorer.FileToolScrollableChoicePillRow
import com.amresalehin.emre.gallery.home.HomeFastScrollStateScrollbar
import com.amresalehin.emre.gallery.home.HomeFastScrollbar
import com.amresalehin.emre.gallery.home.rememberGalleryFlingBehavior
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.ui.draw.clip
import com.amresalehin.emre.gallery.albums.CatalogueSelectionAction
import com.amresalehin.emre.gallery.albums.CollectionSelectionActionBar
import com.amresalehin.emre.gallery.albums.CollectionSelectionTopBar

@Composable
internal fun RcloneRemotesTab(
    remotes: List<RcloneRemote>,
    searchQuery: String,
    isLoading: Boolean,
    activeServers: Map<String, RcloneServeInstance>,
    onAddRemote: () -> Unit,
    onImportConfig: () -> Unit,
    onOpenRemote: (RcloneRemote) -> Unit,
    onRemoteDetails: (RcloneRemote) -> Unit,
    onEditRemote: (RcloneRemote) -> Unit,
    onNewTaskForRemote: (RcloneRemote) -> Unit,
    onToggleStream: (RcloneRemote, Boolean) -> Unit,
    onDeleteRemote: (RcloneRemote) -> Unit
) {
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
        return
    }

    if (filteredRemotes.isEmpty()) {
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
                    onClick = onAddRemote,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.inverseSurface,
                        contentColor = MaterialTheme.colorScheme.inverseOnSurface
                    )
                ) {
                    Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Add Remote")
                }
                OutlinedButton(onClick = onImportConfig) {
                    Text("Import Config")
                }
            }
        }
        return
    }

    val remotesListState = rememberLazyListState()
    var selectedRemoteNames by remember { mutableStateOf<Set<String>>(emptySet()) }
    val isRemoteSelectionMode = selectedRemoteNames.isNotEmpty()
    BackHandler(enabled = isRemoteSelectionMode) { selectedRemoteNames = emptySet() }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = remotesListState,
            flingBehavior = rememberGalleryFlingBehavior(),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 14.dp,
                end = 14.dp,
                top = if (isRemoteSelectionMode) 68.dp else 8.dp,
                bottom = 92.dp
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(filteredRemotes, key = { it.name }) { remote ->
                val isServing = activeServers.containsKey(remote.name)
                val isSelected = remote.name in selectedRemoteNames
                RcloneRemoteCard(
                    remote = remote,
                    isServing = isServing,
                    isSelected = isSelected,
                    onOpen = {
                        if (isRemoteSelectionMode) {
                            selectedRemoteNames = if (isSelected) selectedRemoteNames - remote.name else selectedRemoteNames + remote.name
                        } else {
                            onOpenRemote(remote)
                        }
                    },
                    onLongClick = {
                        selectedRemoteNames = if (isSelected) selectedRemoteNames - remote.name else selectedRemoteNames + remote.name
                    },
                    onDetails = { onRemoteDetails(remote) },
                    onEdit = { onEditRemote(remote) },
                    onNewTask = { onNewTaskForRemote(remote) },
                    onToggleStream = { onToggleStream(remote, isServing) },
                    onDelete = { onDeleteRemote(remote) }
                )
            }
        }
        if (isRemoteSelectionMode) {
            CollectionSelectionTopBar(
                selectedCount = selectedRemoteNames.size,
                allSelected = filteredRemotes.isNotEmpty() && selectedRemoteNames.size == filteredRemotes.size,
                onClose = { selectedRemoteNames = emptySet() },
                onToggleSelectAll = {
                    selectedRemoteNames = if (selectedRemoteNames.size == filteredRemotes.size) {
                        emptySet()
                    } else {
                        filteredRemotes.map { it.name }.toSet()
                    }
                },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(horizontal = 14.dp, vertical = 6.dp)
            )
            CollectionSelectionActionBar(
                actions = listOf(
                    CatalogueSelectionAction(
                        label = "Delete",
                        icon = Icons.Outlined.Delete,
                        isDestructive = true,
                        onClick = {
                            val targets = filteredRemotes.filter { it.name in selectedRemoteNames }
                            selectedRemoteNames = emptySet()
                            targets.forEach(onDeleteRemote)
                        }
                    )
                ),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            )
        }
        HomeFastScrollbar(
            listState = remotesListState,
            topContentPadding = 8.dp,
            bottomContentPadding = 92.dp,
            thumbColor = MaterialTheme.colorScheme.primary
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RcloneRemoteCard(
    remote: RcloneRemote,
    isServing: Boolean,
    isSelected: Boolean = false,
    onOpen: () -> Unit,
    onLongClick: () -> Unit = {},
    onDetails: () -> Unit,
    onEdit: () -> Unit,
    onNewTask: () -> Unit,
    onToggleStream: () -> Unit,
    onDelete: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = if (isSelected) MaterialTheme.colorScheme.surfaceContainerHighest else MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            width = if (isSelected) 1.5.dp else 1.dp,
            color = if (isSelected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .combinedClickable(onClick = onOpen, onLongClick = onLongClick)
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
                    softWrap = false,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = displayNameForRemoteType(remote.type),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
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
                        imageVector = Icons.Outlined.MoreVert,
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
internal fun RcloneTasksTab(
    savedTasks: List<RcloneSavedTask>,
    hasRemotes: Boolean,
    isTransferBusy: Boolean,
    lastStatusMessage: String?,
    onCreateTask: () -> Unit,
    onRunTask: (RcloneSavedTask) -> Unit,
    onEditTask: (RcloneSavedTask) -> Unit,
    onDeleteTask: (RcloneSavedTask) -> Unit
) {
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
                enabled = hasRemotes,
                onClick = onCreateTask,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface
                )
            ) {
                Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Create Task")
            }
            lastStatusMessage?.let { status ->
                Spacer(Modifier.height(14.dp))
                Text(
                    text = status,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        return
    }

    val tasksListState = rememberLazyListState()
    var selectedTaskIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    val isTaskSelectionMode = selectedTaskIds.isNotEmpty()
    BackHandler(enabled = isTaskSelectionMode) { selectedTaskIds = emptySet() }
    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = tasksListState,
            flingBehavior = rememberGalleryFlingBehavior(),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 92.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            lastStatusMessage?.let { status ->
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
                val isSelected = task.id in selectedTaskIds
                RcloneSavedTaskCard(
                    task = task,
                    isBusy = isTransferBusy,
                    isSelected = isSelected,
                    onRun = {
                        if (isTaskSelectionMode) {
                            selectedTaskIds = if (isSelected) selectedTaskIds - task.id else selectedTaskIds + task.id
                        } else {
                            onRunTask(task)
                        }
                    },
                    onLongClick = {
                        selectedTaskIds = if (isSelected) selectedTaskIds - task.id else selectedTaskIds + task.id
                    },
                    onEdit = { onEditTask(task) },
                    onDelete = { onDeleteTask(task) }
                )
            }
        }
        if (isTaskSelectionMode) {
            CollectionSelectionTopBar(
                selectedCount = selectedTaskIds.size,
                allSelected = savedTasks.isNotEmpty() && selectedTaskIds.size == savedTasks.size,
                onClose = { selectedTaskIds = emptySet() },
                onToggleSelectAll = {
                    selectedTaskIds = if (selectedTaskIds.size == savedTasks.size) {
                        emptySet()
                    } else {
                        savedTasks.map { it.id }.toSet()
                    }
                },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(horizontal = 14.dp, vertical = 6.dp)
            )
            CollectionSelectionActionBar(
                actions = listOf(
                    CatalogueSelectionAction(
                        label = "Run",
                        icon = Icons.Outlined.PlayArrow,
                        onClick = {
                            val targets = savedTasks.filter { it.id in selectedTaskIds }
                            selectedTaskIds = emptySet()
                            targets.forEach(onRunTask)
                        }
                    ),
                    CatalogueSelectionAction(
                        label = "Delete",
                        icon = Icons.Outlined.Delete,
                        isDestructive = true,
                        onClick = {
                            val targets = savedTasks.filter { it.id in selectedTaskIds }
                            selectedTaskIds = emptySet()
                            targets.forEach(onDeleteTask)
                        }
                    )
                ),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            )
        }
        HomeFastScrollbar(
            listState = tasksListState,
            topContentPadding = 8.dp,
            bottomContentPadding = 92.dp,
            thumbColor = MaterialTheme.colorScheme.primary
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RcloneSavedTaskCard(
    task: RcloneSavedTask,
    isBusy: Boolean,
    isSelected: Boolean = false,
    onRun: () -> Unit,
    onLongClick: () -> Unit = {},
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = if (isSelected) {
            MaterialTheme.colorScheme.surfaceContainerHighest
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        border = BorderStroke(
            width = if (isSelected) 1.5.dp else 1.dp,
            color = if (isSelected) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
            }
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .combinedClickable(
                onClick = onRun,
                onLongClick = onLongClick
            )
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
                    softWrap = false,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                )
                Text(
                    text = "${task.mode.label} · ${task.direction.label}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                )
                Text(
                    text = "${File(task.localPath).name.ifBlank { task.localPath }} ↔ ${task.remoteName}:/${task.remotePath}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                )
            }
            IconButton(enabled = !isBusy, onClick = onRun) {
                Icon(
                    imageVector = Icons.Outlined.PlayArrow,
                    contentDescription = "Run task",
                    tint = if (isBusy) MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f) else MaterialTheme.colorScheme.onSurface
                )
            }
            Box {
                IconButton(onClick = { menuExpanded = true }) {
                    Icon(Icons.Outlined.MoreVert, contentDescription = "Task options", tint = MaterialTheme.colorScheme.onSurfaceVariant)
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
internal fun RcloneConfigTab(
    activeServers: Map<String, RcloneServeInstance>,
    configText: String,
    hasConfigChanges: Boolean,
    hasSavedTasks: Boolean,
    savingConfig: Boolean,
    onConfigTextChange: (String) -> Unit,
    onCopyText: (label: String, text: String, toast: String) -> Unit,
    onStopServer: (String) -> Unit,
    onImportFile: () -> Unit,
    onExportConf: () -> Unit,
    onExportZip: () -> Unit,
    onPasteConfig: () -> Unit,
    onReloadConfig: () -> Unit,
    onSaveConfig: () -> Unit
) {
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
                                onClick = { onCopyText("Serve URL", "http://${srv.addr}", "Copied stream URL") },
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(Icons.Default.ContentCopy, contentDescription = "Copy URL", modifier = Modifier.size(16.dp))
                            }
                            IconButton(
                                onClick = { onStopServer(srv.remoteName) },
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
                    onClick = onImportFile,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.inverseSurface,
                        contentColor = MaterialTheme.colorScheme.inverseOnSurface
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Outlined.Folder, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Import rclone.conf / .zip")
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        enabled = configText.isNotBlank(),
                        onClick = onExportConf,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Description, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Export .conf")
                    }
                    OutlinedButton(
                        enabled = configText.isNotBlank() || hasSavedTasks,
                        onClick = onExportZip,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Outlined.Archive, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Export .zip")
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = onPasteConfig,
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Default.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Paste")
            }
            OutlinedButton(
                enabled = configText.isNotBlank(),
                onClick = { onCopyText("rclone.conf", configText, "Copied rclone.conf") },
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Copy")
            }
        }
        EmreTextField(
            value = configText,
            onValueChange = onConfigTextChange,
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
                onClick = onReloadConfig,
                modifier = Modifier.weight(1f)
            ) {
                Text(if (hasConfigChanges) "Discard" else "Reload")
            }
            Button(
                enabled = !savingConfig && hasConfigChanges,
                onClick = onSaveConfig,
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

@Composable
internal fun RcloneRpcTab(
    rpcMethod: String,
    rpcPayload: String,
    rpcOutput: String,
    rpcRunning: Boolean,
    onRpcMethodChange: (String) -> Unit,
    onRpcPayloadChange: (String) -> Unit,
    onExecuteRpc: () -> Unit,
    onCopyOutput: () -> Unit
) {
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
                onRpcMethodChange(it)
                onRpcPayloadChange("{}")
            }
        )
        EmreTextField(
            value = rpcMethod,
            onValueChange = onRpcMethodChange,
            label = { Text("RC Method") },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
            modifier = Modifier.fillMaxWidth()
        )
        EmreTextField(
            value = rpcPayload,
            onValueChange = onRpcPayloadChange,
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
                onClick = onExecuteRpc,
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
                    Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.width(6.dp))
                Text(
                    when {
                        rpcRunning -> "Running…"
                        rpcMethod.isBlank() -> "Enter RC Method"
                        else -> "Execute RPC"
                    },
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                )
            }
            if (rpcOutput.isNotBlank()) {
                OutlinedButton(onClick = onCopyOutput) {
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
            val rpcOutputScrollState = rememberScrollState()
            Box(modifier = Modifier.fillMaxSize()) {
                Text(
                    text = rpcOutput.ifBlank { "{}" },
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rpcOutputScrollState)
                        .padding(12.dp)
                )
                HomeFastScrollStateScrollbar(
                    scrollState = rpcOutputScrollState,
                    topContentPadding = 6.dp,
                    bottomContentPadding = 6.dp,
                    thumbColor = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}
