package com.amresalehin.emre.files.telegram

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Audiotrack
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import com.amresalehin.emre.core.ui.EmreTextField
import com.amresalehin.emre.files.converter.ConvertFormat
import com.amresalehin.emre.files.converter.FileConverterEngine
import com.amresalehin.emre.files.explorer.FileToolScrollableChoicePillRow
import com.amresalehin.emre.files.rclone.RcloneEngine
import com.amresalehin.emre.files.rclone.RcloneEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ============================================================================
// 12. Direct Rclone -> Telegram Pull Sheet
// ============================================================================
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TelegramRclonePullSheet(
    onDismiss: () -> Unit,
    onPullFiles: (remoteName: String, remotePath: String, entries: List<RcloneEntry>, encrypt: Boolean) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var remotes by remember { mutableStateOf<List<String>>(emptyList()) }
    var selectedRemote by remember { mutableStateOf<String?>(null) }
    var currentPath by remember { mutableStateOf("") }
    var entries by remember { mutableStateOf<List<RcloneEntry>>(emptyList()) }
    val selectedEntries = remember { mutableStateListOf<RcloneEntry>() }
    var loading by remember { mutableStateOf(true) }
    var encrypt by remember { mutableStateOf(false) }

    fun loadEntries(remote: String, path: String) {
        loading = true
        selectedEntries.clear()
        scope.launch {
            val list = withContext(Dispatchers.IO) {
                runCatching { RcloneEngine.listEntries(context, remote, path).getOrDefault(emptyList()) }
                    .getOrDefault(emptyList())
            }
            entries = list
            loading = false
        }
    }

    LaunchedEffect(Unit) {
        loading = true
        val list = withContext(Dispatchers.IO) {
            runCatching { RcloneEngine.listRemotes(context).getOrDefault(emptyList()).map { it.name } }
                .getOrDefault(emptyList())
        }
        remotes = list
        if (list.isNotEmpty()) {
            selectedRemote = list.first()
            loadEntries(list.first(), "")
        } else {
            loading = false
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Rclone Pull",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )

            if (remotes.isEmpty() && !loading) {
                Text(
                    text = "No remotes",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp)
                )
            } else {
                if (remotes.isNotEmpty()) {
                    FileToolScrollableChoicePillRow(
                        options = remotes,
                        selectedOption = selectedRemote ?: remotes.first(),
                        labelFor = { it },
                        onSelect = { r ->
                            selectedRemote = r
                            currentPath = ""
                            loadEntries(r, "")
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                if (currentPath.isNotBlank()) {
                    EmrePowerPillButton(
                        text = "↑ $currentPath",
                        onClick = {
                            val parent = currentPath.substringBeforeLast('/', "")
                            currentPath = parent
                            selectedRemote?.let { loadEntries(it, parent) }
                        }
                    )
                }

                if (loading) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp),
                        contentAlignment = Alignment.Center
                    ) { CircularProgressIndicator(modifier = Modifier.size(26.dp)) }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 300.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(entries, key = { "${it.isDir}_${it.path}" }) { entry ->
                            val checked = selectedEntries.any { it.path == entry.path }
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                onClick = {
                                    if (entry.isDir) {
                                        currentPath = entry.path
                                        selectedRemote?.let { loadEntries(it, entry.path) }
                                    } else {
                                        if (checked) selectedEntries.removeAll { it.path == entry.path }
                                        else selectedEntries.add(entry)
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = if (entry.isDir) Icons.Outlined.Folder else Icons.Outlined.Description,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = entry.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            maxLines = 1,
                                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                        )
                                        if (!entry.isDir) {
                                            Text(
                                                text = TelegramDriveFileUtils.formatSize(entry.size),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    if (!entry.isDir) {
                                        Checkbox(
                                            checked = checked,
                                            onCheckedChange = { c ->
                                                if (c) selectedEntries.add(entry)
                                                else selectedEntries.removeAll { it.path == entry.path }
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Encrypt", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = encrypt, onCheckedChange = { encrypt = it })
                }

                EmrePowerPillButton(
                    text = "Pull (${selectedEntries.size})",
                    primary = true,
                    enabled = selectedEntries.isNotEmpty() && selectedRemote != null,
                    onClick = {
                        val r = selectedRemote ?: return@EmrePowerPillButton
                        if (selectedEntries.isNotEmpty()) {
                            onPullFiles(r, currentPath, selectedEntries.toList(), encrypt)
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}

// ============================================================================
// 13. Forward to Chat / Multi-Account Cross-Copy Picker Dialog
// ============================================================================
@Composable
internal fun TelegramForwardOrCrossAccountDialog(
    selectedCount: Int,
    chats: List<TelegramLinkableChat>,
    accounts: List<TelegramAccountProfile>,
    activeAccountId: String,
    onDismiss: () -> Unit,
    onForwardToChat: (TelegramLinkableChat) -> Unit,
    onCopyToAccount: (TelegramAccountProfile) -> Unit
) {
    val otherAccounts = remember(accounts, activeAccountId) {
        accounts.filter { it.id != activeAccountId }
    }
    var showAccountsTab by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(24.dp),
        title = {
            Text(
                text = "Send ($selectedCount)",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (otherAccounts.isNotEmpty()) {
                    FileToolScrollableChoicePillRow(
                        options = listOf("Chat", "Account"),
                        selectedOption = if (showAccountsTab) "Account" else "Chat",
                        labelFor = { it },
                        onSelect = { showAccountsTab = it == "Account" },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (showAccountsTab) {
                        items(otherAccounts, key = { it.id }) { acc ->
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                onClick = { onCopyToAccount(acc) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                                    Text(
                                        text = acc.displayName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                    )
                                    Text(
                                        text = (acc.phoneNumber ?: "").ifBlank { acc.username ?: acc.id },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    } else {
                        items(chats.filterNot { it.isHidden }, key = { it.chatId }) { chat ->
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                onClick = { onForwardToChat(chat) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                                    Text(
                                        text = chat.title,
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 1,
                                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                    )
                                    Text(
                                        text = chat.typeLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            EmrePowerPillButton(text = "Close", onClick = onDismiss)
        }
    )
}

// ============================================================================
// 14. Watched Local Folders Auto-Backup Sheet
// ============================================================================
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TelegramWatchedFoldersSheet(
    repository: TelegramDriveRepository,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val rules by repository.watchedFolderRules.collectAsState()
    var newPath by remember { mutableStateOf("/storage/emulated/0/Download") }
    var encrypt by remember { mutableStateOf(false) }
    var syncDirection by remember { mutableStateOf(TelegramSyncDirection.TWO_WAY) }
    var syncingId by remember { mutableStateOf<String?>(null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Watched Folders",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                EmreTextField(
                    value = newPath,
                    onValueChange = { newPath = it },
                    label = { Text("Folder path") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                EmrePowerPillButton(
                    text = "Add",
                    primary = true,
                    onClick = {
                        val trimmed = newPath.trim()
                        if (trimmed.isNotBlank()) {
                            val label = File(trimmed).name.ifBlank { trimmed }
                            repository.saveWatchedFolderRule(
                                TelegramWatchedFolderRule(
                                    id = "wf_${System.currentTimeMillis()}",
                                    localPath = trimmed,
                                    targetFolderLabel = label,
                                    encryptOnUpload = encrypt,
                                    syncDirection = syncDirection
                                )
                            )
                        }
                    }
                )
            }

            FileToolScrollableChoicePillRow(
                options = TelegramSyncDirection.entries,
                selectedOption = syncDirection,
                labelFor = { it.label },
                onSelect = { syncDirection = it },
                modifier = Modifier.fillMaxWidth()
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Encrypt", style = MaterialTheme.typography.bodyMedium)
                Switch(checked = encrypt, onCheckedChange = { encrypt = it })
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 260.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(rules, key = { it.id }) { rule ->
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = rule.targetFolderLabel,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                )
                                Text(
                                    text = "${rule.syncDirection.label} · ${rule.localPath}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                )
                            }
                            if (syncingId == rule.id) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            } else {
                                IconButton(
                                    onClick = {
                                        syncingId = rule.id
                                        repository.syncWatchedFolderRuleTwoWay(rule.id) { res ->
                                            syncingId = null
                                            val summary = if (rule.syncDirection == TelegramSyncDirection.TWO_WAY) {
                                                "↑${res.uploaded} · ↓${res.downloaded} · ${res.skipped} skipped"
                                            } else {
                                                "↑${res.uploaded} · ${res.skipped} skipped"
                                            }
                                            Toast.makeText(context, summary, Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                    modifier = Modifier.size(32.dp)
                                ) { Icon(Icons.Outlined.Refresh, contentDescription = "Sync", modifier = Modifier.size(18.dp)) }
                            }
                            IconButton(
                                onClick = { repository.deleteWatchedFolderRule(rule.id) },
                                modifier = Modifier.size(32.dp)
                            ) { Icon(Icons.Outlined.Delete, contentDescription = "Remove", modifier = Modifier.size(18.dp)) }
                        }
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}


// ============================================================================
// 19. File Version History Sheet (Emre Style Monochrome)
// ============================================================================
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TelegramFileVersionHistorySheet(
    file: TelegramDriveItem.File,
    repository: TelegramDriveRepository,
    onDismiss: () -> Unit,
    onRestored: () -> Unit = {}
) {
    val context = LocalContext.current
    var versions by remember(file.id) { mutableStateOf(repository.getFileVersions(file)) }
    val dateFmt = remember { SimpleDateFormat("MMM d, HH:mm", Locale.US) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Versions",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )

            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = file.name,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                        )
                        Text(
                            text = "Current · ${TelegramDriveFileUtils.formatSize(file.size)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            if (versions.isEmpty()) {
                Text(
                    text = "No older versions",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 18.dp)
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 280.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(versions, key = { it.messageId }) { entry ->
                        val tsMs = if (entry.uploadedAt > 1_000_000_000_000L) entry.uploadedAt else entry.uploadedAt * 1000L
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "v${entry.versionNumber} · ${TelegramDriveFileUtils.formatSize(entry.sizeBytes)}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1
                                    )
                                    Text(
                                        text = dateFmt.format(Date(tsMs)),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1
                                    )
                                }
                                EmrePowerPillButton(
                                    text = "Restore",
                                    primary = true,
                                    onClick = {
                                        repository.restoreFileVersion(file, entry) { ok ->
                                            if (ok) {
                                                versions = repository.getFileVersions(file)
                                                Toast.makeText(context, "Restored v${entry.versionNumber}", Toast.LENGTH_SHORT).show()
                                                onRestored()
                                            }
                                        }
                                    }
                                )
                                IconButton(
                                    onClick = {
                                        repository.deleteFileVersion(file, entry.messageId)
                                        versions = repository.getFileVersions(file)
                                    },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(Icons.Outlined.Delete, contentDescription = "Delete", modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// ============================================================================
// 20. Smart Virtual Folder Creator Dialog (Presets + Category + Age + Size)
// ============================================================================
@Composable
internal fun TelegramSmartVirtualFolderDialog(
    initialQuery: String = "",
    onDismiss: () -> Unit,
    onSave: (TelegramSmartFilter) -> Unit
) {
    val presets = remember { TelegramDriveAdvancedHelpers.builtInSmartFilterPresets() }
    val categories = remember { listOf("Any", "Photos", "Videos", "PDFs", "Audio", "Documents") }
    val ages = remember { listOf("Any" to null, "7d" to 7, "30d" to 30, "90d" to 90) }
    val sizes = remember {
        listOf(
            "Any" to null,
            "10 MB" to 10L * 1024L * 1024L,
            "100 MB" to 100L * 1024L * 1024L,
            "500 MB" to 500L * 1024L * 1024L
        )
    }

    var name by remember { mutableStateOf(initialQuery.ifBlank { "" }) }
    var query by remember { mutableStateOf(initialQuery) }
    var selectedCategory by remember { mutableStateOf("Any") }
    var selectedAge by remember { mutableStateOf(ages.first()) }
    var selectedSize by remember { mutableStateOf(sizes.first()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(24.dp),
        title = {
            Text(
                text = "Smart Folder",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                FileToolScrollableChoicePillRow(
                    options = presets,
                    selectedOption = presets.firstOrNull { it.name == name },
                    labelFor = { it.name },
                    onSelect = { preset ->
                        name = preset.name
                        query = preset.query
                        selectedCategory = categories.firstOrNull { it.equals(preset.categoryKey, ignoreCase = true) } ?: "Any"
                        selectedAge = ages.firstOrNull { it.second == preset.maxAgeDays } ?: ages.first()
                        selectedSize = sizes.firstOrNull { it.second == preset.minSizeBytes } ?: sizes.first()
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                EmreTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                EmreTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("Query or #tag") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                FileToolScrollableChoicePillRow(
                    options = categories,
                    selectedOption = selectedCategory,
                    labelFor = { it },
                    onSelect = { selectedCategory = it },
                    modifier = Modifier.fillMaxWidth()
                )
                FileToolScrollableChoicePillRow(
                    options = ages,
                    selectedOption = selectedAge,
                    labelFor = { it.first },
                    onSelect = { selectedAge = it },
                    modifier = Modifier.fillMaxWidth()
                )
                FileToolScrollableChoicePillRow(
                    options = sizes,
                    selectedOption = selectedSize,
                    labelFor = { it.first },
                    onSelect = { selectedSize = it },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            EmrePowerPillButton(
                text = "Pin",
                primary = true,
                enabled = name.trim().isNotBlank(),
                onClick = {
                    val trimmedName = name.trim()
                    if (trimmedName.isNotBlank()) {
                        onSave(
                            TelegramSmartFilter(
                                id = "sf_${System.currentTimeMillis()}",
                                name = trimmedName,
                                query = query.trim(),
                                categoryKey = selectedCategory.takeUnless { it == "Any" }?.lowercase(Locale.US),
                                minSizeBytes = selectedSize.second,
                                maxAgeDays = selectedAge.second,
                                pinnedToHome = true
                            )
                        )
                    }
                }
            )
        },
        dismissButton = {
            EmrePowerPillButton(text = "Cancel", onClick = onDismiss)
        }
    )
}

// ============================================================================
// 21. Smart Virtual Folder Live Results Dialog (Full-Screen Floating Top Bar)
// ============================================================================
@Composable
internal fun TelegramSmartFolderResultsDialog(
    filter: TelegramSmartFilter,
    repository: TelegramDriveRepository,
    onDismiss: () -> Unit,
    onOpenFile: (TelegramDriveItem.File) -> Unit,
    onDeleteFilter: (String) -> Unit
) {
    var matched by remember(filter.id) { mutableStateOf<List<TelegramDriveItem.File>>(emptyList()) }
    var loading by remember(filter.id) { mutableStateOf(true) }

    LaunchedEffect(filter.id) {
        loading = true
        matched = withContext(Dispatchers.IO) { repository.evaluateSmartFilter(filter) }
        loading = false
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                EmrePowerFloatingTopBar(
                    title = filter.name,
                    onClose = onDismiss,
                    actionLabel = "Delete",
                    onAction = {
                        onDeleteFilter(filter.id)
                        onDismiss()
                    }
                )

                if (loading) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(strokeWidth = 2.dp)
                    }
                } else if (matched.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = "No matches",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(matched, key = { "${it.parentChatId}_${it.id}" }) { file ->
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                                onClick = { onOpenFile(file) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(Icons.Outlined.Description, contentDescription = null, modifier = Modifier.size(20.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = file.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                        )
                                        Text(
                                            text = TelegramDriveFileUtils.formatSize(file.size),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// ============================================================================
// 22. Multi-Account Unified View & Folder Routing Dialog (Full-Screen)
// ============================================================================
@Composable
internal fun TelegramUnifiedAccountsDialog(
    repository: TelegramDriveRepository,
    onDismiss: () -> Unit,
    onSelectAccountFile: (accountId: String, file: TelegramDriveItem.File) -> Unit
) {
    val context = LocalContext.current
    val accounts by remember(context) { TelegramDriveGraph.accountsFlow(context) }.collectAsState()
    val routingRules by repository.accountRoutingRules.collectAsState()
    var showRouting by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var selectedAccountFilter by remember { mutableStateOf<String?>(null) }
    var itemsList by remember { mutableStateOf<List<TelegramUnifiedAccountFile>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }

    // Routing form state
    var routeFolderName by remember { mutableStateOf("") }
    var routeTargetAccount by remember(accounts) { mutableStateOf(accounts.firstOrNull()) }

    LaunchedEffect(searchQuery, selectedAccountFilter, showRouting) {
        if (!showRouting) {
            loading = true
            itemsList = withContext(Dispatchers.IO) {
                repository.loadUnifiedAccountFiles(
                    query = searchQuery,
                    accountFilterId = selectedAccountFilter
                )
            }
            loading = false
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                EmrePowerFloatingTopBar(
                    title = if (showRouting) "Folder Routing" else "All Accounts",
                    onClose = onDismiss,
                    actionLabel = if (showRouting) "Files" else "Routing",
                    onAction = { showRouting = !showRouting }
                )

                if (showRouting) {
                    EmreTextField(
                        value = routeFolderName,
                        onValueChange = { routeFolderName = it },
                        label = { Text("Folder name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (accounts.isNotEmpty()) {
                        FileToolScrollableChoicePillRow(
                            options = accounts,
                            selectedOption = routeTargetAccount,
                            labelFor = { it.label },
                            onSelect = { routeTargetAccount = it },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        EmrePowerPillButton(
                            text = "Add Rule",
                            primary = true,
                            enabled = routeFolderName.trim().isNotBlank() && routeTargetAccount != null,
                            onClick = {
                                val acc = routeTargetAccount ?: return@EmrePowerPillButton
                                val name = routeFolderName.trim()
                                if (name.isNotBlank()) {
                                    repository.saveAccountRoutingRule(
                                        TelegramAccountRoutingRule(
                                            id = "route_${System.currentTimeMillis()}",
                                            folderName = name,
                                            targetAccountId = acc.id,
                                            targetAccountLabel = acc.label
                                        )
                                    )
                                    routeFolderName = ""
                                }
                            }
                        )
                    }
                    if (routingRules.isEmpty()) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                text = "No routing rules",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(routingRules, key = { it.id }) { rule ->
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 14.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = rule.folderName,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                            )
                                            Text(
                                                text = rule.targetAccountLabel,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1
                                            )
                                        }
                                        IconButton(
                                            onClick = { repository.deleteAccountRoutingRule(rule.id) },
                                            modifier = Modifier.size(32.dp)
                                        ) {
                                            Icon(Icons.Outlined.Delete, contentDescription = "Delete", modifier = Modifier.size(18.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    EmreTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        label = { Text("Search all accounts") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    val filterOptions = remember(accounts) {
                        listOf<Pair<String?, String>>(null to "All") + accounts.map { it.id to it.label }
                    }
                    FileToolScrollableChoicePillRow(
                        options = filterOptions,
                        selectedOption = filterOptions.firstOrNull { it.first == selectedAccountFilter } ?: filterOptions.first(),
                        labelFor = { it.second },
                        onSelect = { selectedAccountFilter = it.first },
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (loading) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(strokeWidth = 2.dp)
                        }
                    } else if (itemsList.isEmpty()) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                text = "No files",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(itemsList, key = { "${it.accountId}_${it.file.parentChatId}_${it.file.id}" }) { entry ->
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                                    onClick = { onSelectAccountFile(entry.accountId, entry.file) },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 14.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Icon(Icons.Outlined.Description, contentDescription = null, modifier = Modifier.size(20.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = entry.file.name,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                            )
                                            Text(
                                                text = "${entry.accountLabel} · ${TelegramDriveFileUtils.formatSize(entry.file.size)}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
