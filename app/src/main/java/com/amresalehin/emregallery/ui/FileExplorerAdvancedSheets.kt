package com.amresalehin.emregallery.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.amresalehin.emregallery.files.ConflictDecision
import com.amresalehin.emregallery.files.ConflictPolicy
import com.amresalehin.emregallery.files.ElevatedStorageStatus
import com.amresalehin.emregallery.files.FileCategory
import com.amresalehin.emregallery.files.FileConflictInfo
import com.amresalehin.emregallery.files.FileEntry
import com.amresalehin.emregallery.files.FileExplorerEngine
import com.amresalehin.emregallery.files.FileExplorerToolsEngine
import com.amresalehin.emregallery.files.FileSearchFilter
import com.amresalehin.emregallery.files.InstalledAppItem
import com.amresalehin.emregallery.files.SafMountedRoot
import com.amresalehin.emregallery.files.SafStorageBridge
import com.amresalehin.emregallery.files.TransferQueueState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun FileTransferProgressBanner(
    transferState: TransferQueueState,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    val active = transferState.activeJob ?: return
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        tonalElevation = 2.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = buildString {
                            append(active.label)
                            if (transferState.queuedCount > 0) {
                                append(" (+${transferState.queuedCount} queued)")
                            }
                        },
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val subtitle = buildString {
                        if (active.currentItemName.isNotBlank()) {
                            append(active.currentItemName)
                        }
                        if (active.totalBytes > 0L) {
                            if (isNotEmpty()) append(" · ")
                            append("${formatBytes(active.bytesTransferred)} / ${formatBytes(active.totalBytes)}")
                        } else if (active.totalItems > 0) {
                            if (isNotEmpty()) append(" · ")
                            append("${active.completedItems}/${active.totalItems}")
                        }
                    }
                    if (subtitle.isNotEmpty()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (active.isCancellable) {
                    IconButton(onClick = onCancel, modifier = Modifier.size(32.dp)) {
                        Icon(
                            imageVector = Icons.Default.Cancel,
                            contentDescription = "Cancel transfer",
                            tint = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                }
            }
            if (active.totalBytes > 0L || active.totalItems > 0) {
                LinearProgressIndicator(
                    progress = { active.fraction },
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
fun FileConflictResolutionDialog(
    conflict: FileConflictInfo,
    onDecision: (ConflictDecision) -> Unit,
    onCancelTransfer: () -> Unit
) {
    var applyToAll by remember(conflict.sourcePath, conflict.destinationPath) { mutableStateOf(false) }
    val dateFmt = remember { SimpleDateFormat("MMM d, yyyy HH:mm", Locale.getDefault()) }
    val bothDirs = conflict.sourceIsDirectory && conflict.destinationIsDirectory

    AlertDialog(
        onDismissRequest = onCancelTransfer,
        icon = { Icon(Icons.Default.Warning, contentDescription = null) },
        title = {
            Text(
                text = if (bothDirs) "Folder already exists" else "File already exists",
                style = MaterialTheme.typography.titleMedium
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "\"${conflict.sourceName}\" already exists in the destination folder.",
                    style = MaterialTheme.typography.bodyMedium
                )
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "Source: ${if (conflict.sourceIsDirectory) "Folder" else formatBytes(conflict.sourceSizeBytes)} · ${dateFmt.format(Date(conflict.sourceModifiedMillis))}",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Text(
                            text = "Existing: ${if (conflict.destinationIsDirectory) "Folder" else formatBytes(conflict.destinationSizeBytes)} · ${dateFmt.format(Date(conflict.destinationModifiedMillis))}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { applyToAll = !applyToAll }
                ) {
                    Checkbox(checked = applyToAll, onCheckedChange = { applyToAll = it })
                    Spacer(Modifier.width(4.dp))
                    Text("Apply to all remaining conflicts", style = MaterialTheme.typography.bodySmall)
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (bothDirs) {
                        Button(
                            onClick = { onDecision(ConflictDecision(ConflictPolicy.MERGE, applyToAll)) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Merge folders")
                        }
                    }
                    FilledTonalButton(
                        onClick = { onDecision(ConflictDecision(ConflictPolicy.OVERWRITE, applyToAll)) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Overwrite existing")
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { onDecision(ConflictDecision(ConflictPolicy.RENAME, applyToAll)) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Keep both")
                        }
                        OutlinedButton(
                            onClick = { onDecision(ConflictDecision(ConflictPolicy.SKIP, applyToAll)) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Skip")
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onCancelTransfer) {
                Text("Cancel transfer")
            }
        }
    )
}

@Composable
fun FileAdvancedSearchFilterBar(
    filter: FileSearchFilter,
    onFilterChange: (FileSearchFilter) -> Unit,
    modifier: Modifier = Modifier
) {
    val scroll = rememberScrollState()
    val sizePresetLabel = when (filter.minSizeBytes) {
        100L * 1024L * 1024L -> "> 100 MB"
        50L * 1024L * 1024L -> "> 50 MB"
        10L * 1024L * 1024L -> "> 10 MB"
        else -> if (filter.maxSizeBytes == 1024L * 1024L) "< 1 MB" else "Any size"
    }
    val now = System.currentTimeMillis()
    val datePresetLabel = when {
        filter.modifiedAfterMillis == null -> "Any date"
        (now - filter.modifiedAfterMillis) <= 30L * 60L * 60L * 1000L -> "Last 24h"
        (now - filter.modifiedAfterMillis) <= 8L * 24L * 60L * 60L * 1000L -> "Last 7d"
        else -> "Last 30d"
    }
    val typeLabel = filter.category?.takeIf { it != FileCategory.ALL }?.label ?: "Any type"

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(scroll),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(
                selected = filter.includeSubfolders,
                onClick = { onFilterChange(filter.copy(includeSubfolders = !filter.includeSubfolders)) },
                label = { Text("Subfolders") }
            )
            FilterChip(
                selected = filter.useRegex,
                onClick = { onFilterChange(filter.copy(useRegex = !filter.useRegex)) },
                label = { Text("Regex") }
            )
            FilterChip(
                selected = filter.minSizeBytes != null || filter.maxSizeBytes != null,
                onClick = {
                    val next = when {
                        filter.minSizeBytes == null && filter.maxSizeBytes == null ->
                            filter.copy(minSizeBytes = 10L * 1024L * 1024L, maxSizeBytes = null)
                        filter.minSizeBytes == 10L * 1024L * 1024L ->
                            filter.copy(minSizeBytes = 50L * 1024L * 1024L, maxSizeBytes = null)
                        filter.minSizeBytes == 50L * 1024L * 1024L ->
                            filter.copy(minSizeBytes = 100L * 1024L * 1024L, maxSizeBytes = null)
                        filter.minSizeBytes == 100L * 1024L * 1024L ->
                            filter.copy(minSizeBytes = null, maxSizeBytes = 1024L * 1024L)
                        else -> filter.copy(minSizeBytes = null, maxSizeBytes = null)
                    }
                    onFilterChange(next)
                },
                label = { Text(sizePresetLabel) }
            )
            FilterChip(
                selected = filter.modifiedAfterMillis != null,
                onClick = {
                    val cur = filter.modifiedAfterMillis
                    val nextAfter = when {
                        cur == null -> System.currentTimeMillis() - 24L * 60L * 60L * 1000L
                        (System.currentTimeMillis() - cur) <= 30L * 60L * 60L * 1000L ->
                            System.currentTimeMillis() - 7L * 24L * 60L * 60L * 1000L
                        (System.currentTimeMillis() - cur) <= 8L * 24L * 60L * 60L * 1000L ->
                            System.currentTimeMillis() - 30L * 24L * 60L * 60L * 1000L
                        else -> null
                    }
                    onFilterChange(filter.copy(modifiedAfterMillis = nextAfter))
                },
                label = { Text(datePresetLabel) }
            )
            FilterChip(
                selected = filter.category != null && filter.category != FileCategory.ALL,
                onClick = {
                    val order = listOf(
                        null,
                        FileCategory.IMAGES,
                        FileCategory.VIDEOS,
                        FileCategory.AUDIO,
                        FileCategory.DOCUMENTS,
                        FileCategory.ARCHIVES,
                        FileCategory.APKS
                    )
                    val idx = order.indexOf(filter.category)
                    val nextCat = order[(idx + 1) % order.size]
                    onFilterChange(filter.copy(category = nextCat))
                },
                label = { Text(typeLabel) }
            )
            if (filter.hasActiveConstraints) {
                TextButton(
                    onClick = {
                        onFilterChange(
                            FileSearchFilter(
                                includeSubfolders = filter.includeSubfolders,
                                showHidden = filter.showHidden
                            )
                        )
                    }
                ) {
                    Text("Reset")
                }
            }
        }
        Text(
            text = if (filter.useRegex) "Regex mode active (case-insensitive)" else "Operators: * wildcard · ? char · | OR · ! exclude",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp)
        )
    }
}

@Composable
fun MultiItemPropertiesDialog(
    entries: List<FileEntry>,
    onDismiss: () -> Unit
) {
    var summary by remember(entries) { mutableStateOf<Triple<Long, Int, Int>?>(null) }
    LaunchedEffect(entries) {
        summary = withContext(Dispatchers.IO) {
            FileExplorerEngine.inspectMultipleProperties(entries)
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Selection properties") },
        text = {
            if (summary == null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                    Text("Calculating total size…")
                }
            } else {
                val (totalBytes, fileCount, folderCount) = summary!!
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Selected items: ${entries.size}", style = MaterialTheme.typography.bodyMedium)
                    Text("Contains: $fileCount files, $folderCount folders", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        text = "Total size: ${formatBytes(totalBytes)}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InstalledAppsBackupSheet(
    backupDestinationDir: String,
    onBackupComplete: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var includeSystem by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf("") }
    var apps by remember { mutableStateOf<List<InstalledAppItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var backingUpPkg by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(includeSystem) {
        loading = true
        apps = withContext(Dispatchers.IO) {
            FileExplorerToolsEngine.listInstalledApps(context, includeSystemApps = includeSystem)
        }
        loading = false
    }

    val filtered = remember(apps, search) {
        val q = search.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) apps else apps.filter {
            it.appName.lowercase(Locale.ROOT).contains(q) || it.packageName.lowercase(Locale.ROOT).contains(q)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Apps, contentDescription = null)
                    Text("App Manager & APK Backup", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = "Close")
                }
            }
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                singleLine = true,
                placeholder = { Text("Filter apps by name or package…") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                modifier = Modifier.fillMaxWidth()
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Include system apps (${filtered.size} shown)", style = MaterialTheme.typography.bodySmall)
                Switch(checked = includeSystem, onCheckedChange = { includeSystem = it })
            }
            if (loading) {
                Box(modifier = Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(filtered, key = { it.packageName }) { app ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surface,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = app.appName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${app.packageName} · v${app.versionName.ifBlank { "?" }} · ${formatBytes(app.apkSizeBytes)}" +
                                            if (app.splitApkPaths.isNotEmpty()) " (${app.splitApkPaths.size + 1} splits)" else "",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                FilledTonalButton(
                                    enabled = backingUpPkg == null,
                                    onClick = {
                                        backingUpPkg = app.packageName
                                        scope.launch {
                                            val res = withContext(Dispatchers.IO) {
                                                FileExplorerToolsEngine.backupInstalledAppApk(app, backupDestinationDir)
                                            }
                                            backingUpPkg = null
                                            onBackupComplete(res.message)
                                        }
                                    }
                                ) {
                                    if (backingUpPkg == app.packageName) {
                                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                    } else {
                                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(if (app.splitApkPaths.isNotEmpty()) "APKS" else "APK")
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EmptyFolderCleanerSheet(
    rootPath: String,
    onCleanComplete: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var emptyFolders by remember { mutableStateOf<List<FileEntry>>(emptyList()) }
    var scanning by remember { mutableStateOf(true) }
    var deleting by remember { mutableStateOf(false) }
    var reloadKey by remember { mutableIntStateOf(0) }

    LaunchedEffect(rootPath, reloadKey) {
        scanning = true
        emptyFolders = withContext(Dispatchers.IO) {
            FileExplorerToolsEngine.findEmptyFolders(rootPath, includeHidden = false)
        }
        scanning = false
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.DeleteSweep, contentDescription = null)
                    Text("Empty Folder Cleaner", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = {
                        FileExplorerToolsEngine.invalidateToolScanCache(rootPath)
                        reloadKey++
                    }, enabled = !scanning && !deleting) {
                        Icon(Icons.Default.Refresh, contentDescription = "Rescan empty folders")
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "Close")
                    }
                }
            }
            if (scanning) {
                Box(modifier = Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else if (emptyFolders.isEmpty()) {
                Text(
                    text = "No empty folders found under this storage root.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 20.dp)
                )
            } else {
                Text(
                    text = "Found ${emptyFolders.size} empty ${if (emptyFolders.size == 1) "folder" else "folders"}.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(emptyFolders, key = { it.path }) { folder ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.Folder, contentDescription = null, modifier = Modifier.size(18.dp))
                            Text(
                                text = folder.path.removePrefix(rootPath).trimStart('/'),
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                Button(
                    enabled = !deleting,
                    onClick = {
                        deleting = true
                        scope.launch {
                            val res = withContext(Dispatchers.IO) {
                                FileExplorerEngine.deletePaths(emptyFolders.map { it.path })
                            }
                            deleting = false
                            onCleanComplete(res.message)
                            onDismiss()
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Delete ${emptyFolders.size} empty folders")
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
fun FilePassphraseDialog(
    entry: FileEntry,
    isDecrypt: Boolean,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var passphrase by remember(entry.path, isDecrypt) { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = if (isDecrypt) Icons.Default.LockOpen else Icons.Default.Lock,
                contentDescription = null
            )
        },
        title = {
            Text(if (isDecrypt) "Decrypt ${entry.name}" else "Encrypt ${entry.name} (AES-256)")
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = if (isDecrypt) {
                        "Enter the passphrase to decrypt this portable .emreenc file."
                    } else {
                        "Creates a portable AES-256-GCM encrypted copy (${entry.name}.emreenc) that survives app reinstalls."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = passphrase,
                    onValueChange = { passphrase = it },
                    singleLine = true,
                    label = { Text("Passphrase") },
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                enabled = passphrase.length >= 4,
                onClick = { onConfirm(passphrase) }
            ) {
                Text(if (isDecrypt) "Decrypt" else "Encrypt")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StorageAccessStatusSheet(
    onRequestMountSaf: () -> Unit,
    onOpenSafRoot: (SafMountedRoot) -> Unit,
    onUnmountSafRoot: (SafMountedRoot) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var status by remember { mutableStateOf<ElevatedStorageStatus?>(null) }
    var mountedRoots by remember { mutableStateOf<List<SafMountedRoot>>(emptyList()) }

    LaunchedEffect(Unit) {
        status = SafStorageBridge.inspectElevatedAccess(context)
        mountedRoots = SafStorageBridge.loadMountedRoots(context)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Shield, contentDescription = null)
                    Text("Storage Reach & SAF Roots", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = "Close")
                }
            }
            status?.let { s ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "All Files Access: ${if (s.hasAllFilesAccess) "Granted" else "Not granted"}",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Text(
                            text = "Mounted SAF Volumes: ${s.mountedSafRootsCount}",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Text(
                            text = "Shizuku Service: ${if (s.shizukuInstalled) "Installed" else "Not installed"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "Root (su): ${if (s.rootBinaryDetected) "Detected" else "Not detected"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            Button(
                onClick = {
                    onDismiss()
                    onRequestMountSaf()
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Mount SD Card / USB OTG / Folder (SAF)")
            }
            if (mountedRoots.isNotEmpty()) {
                HorizontalDivider()
                Text("Mounted SAF Roots", style = MaterialTheme.typography.labelLarge)
                mountedRoots.forEach { root ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onDismiss()
                                onOpenSafRoot(root)
                            }
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.Storage, contentDescription = null, modifier = Modifier.size(20.dp))
                            Text(
                                text = root.label,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            TextButton(
                                onClick = {
                                    onUnmountSafRoot(root)
                                    mountedRoots = SafStorageBridge.loadMountedRoots(context)
                                }
                            ) {
                                Text("Unmount")
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}
