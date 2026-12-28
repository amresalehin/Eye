package com.amresalehin.emregallery.files.rclone

import com.amresalehin.emregallery.core.ui.EmreTextField
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.amresalehin.emregallery.core.media.formatBytes
import com.amresalehin.emregallery.files.explorer.FileTypeIconBadge
import com.amresalehin.emregallery.files.explorer.resolveFileExtensionBadge

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RcloneEntryPropertiesSheet(
    remote: RcloneRemote,
    entry: RcloneEntry,
    onDismiss: () -> Unit,
    onOpen: (forceExternal: Boolean) -> Unit,
    onDownload: () -> Unit,
    onRename: () -> Unit,
    onCreatePublicLink: () -> Unit,
    onDelete: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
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
                        FileTypeIconBadge(
                            icon = entryIconFor(entry),
                            badge = resolveFileExtensionBadge(entry.name, mimeType = entry.mimeType, isDir = entry.isDir),
                            tint = MaterialTheme.colorScheme.onSurface,
                            iconSize = 22.dp
                        )
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        text = entry.name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                    )
                    Text(
                        text = "${remote.name}:/${entry.path}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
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
                    Text(entry.mimeType, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false, modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE))
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

            if (!entry.isDir) {
                RcloneSheetActionRow(
                    label = if (entry.isStreamableMedia) "Stream in viewer" else "Open directly",
                    icon = if (entry.isStreamableMedia) Icons.Default.PlayCircle else Icons.Outlined.Visibility
                ) {
                    onDismiss()
                    onOpen(false)
                }
                RcloneSheetActionRow("Open with another app", Icons.Default.Language) {
                    onDismiss()
                    onOpen(true)
                }
                RcloneSheetActionRow("Download to device", Icons.Default.Download) {
                    onDismiss()
                    onDownload()
                }
                RcloneSheetActionRow("Rename", Icons.Outlined.Edit) {
                    onDismiss()
                    onRename()
                }
            }
            RcloneSheetActionRow("Create public link", Icons.Outlined.Share) {
                onDismiss()
                onCreatePublicLink()
            }
            RcloneSheetActionRow("Delete", Icons.Outlined.Delete) {
                onDismiss()
                onDelete()
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
internal fun RcloneDialogs(state: RcloneScreenState) {
    val activeRemote = state.activeRemote

    state.propertiesSheetEntry?.let { entry ->
        if (activeRemote != null) {
            RcloneEntryPropertiesSheet(
                remote = activeRemote,
                entry = entry,
                onDismiss = { state.propertiesSheetEntry = null },
                onOpen = { forceExternal -> state.openRemoteFile(activeRemote, entry, forceExternal = forceExternal) },
                onDownload = { state.downloadEntry(activeRemote, entry) },
                onRename = { state.renameTargetEntry = entry },
                onCreatePublicLink = { state.createPublicLink(activeRemote, entry) },
                onDelete = { state.pendingDeleteEntry = entry }
            )
        }
    }

    if (state.showNewFolderDialog && activeRemote != null) {
        var folderName by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { state.showNewFolderDialog = false },
            title = { Text("New Folder") },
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
                    enabled = isValidRcloneEntryName(folderName),
                    onClick = { state.createFolder(folderName) }
                ) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { state.showNewFolderDialog = false }) { Text("Cancel") }
            }
        )
    }

    state.renameTargetEntry?.let { entry ->
        if (activeRemote != null) {
            var newName by remember(entry) { mutableStateOf(entry.name) }
            AlertDialog(
                onDismissRequest = { state.renameTargetEntry = null },
                title = { Text("Rename") },
                text = {
                    EmreTextField(
                        value = newName,
                        onValueChange = { newName = it },
                        label = { Text("New name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                },
                confirmButton = {
                    TextButton(
                        enabled = isValidRcloneEntryName(newName, unchangedName = entry.name),
                        onClick = { state.renameEntry(activeRemote, entry, newName) }
                    ) { Text("Rename") }
                },
                dismissButton = {
                    TextButton(onClick = { state.renameTargetEntry = null }) { Text("Cancel") }
                }
            )
        }
    }

    state.pendingImportUri?.let { uri ->
        AlertDialog(
            onDismissRequest = { state.pendingImportUri = null },
            title = { Text("Import Configuration") },
            text = {
                Text(
                    "You already have remotes configured. Merge will keep your existing remotes and add or update the imported ones; Replace will overwrite your current config."
                )
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = {
                        state.pendingImportUri = null
                        state.executeImportUri(uri, merge = false)
                    }) { Text("Replace") }
                    Button(
                        onClick = {
                            state.pendingImportUri = null
                            state.executeImportUri(uri, merge = true)
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.inverseSurface,
                            contentColor = MaterialTheme.colorScheme.inverseOnSurface
                        )
                    ) { Text("Merge") }
                }
            },
            dismissButton = {
                TextButton(onClick = { state.pendingImportUri = null }) { Text("Cancel") }
            }
        )
    }

    state.pendingDeleteRemote?.let { target ->
        AlertDialog(
            onDismissRequest = { state.pendingDeleteRemote = null },
            title = { Text("Delete ${target.name}?") },
            text = { Text("Removes ${target.name} from rclone.conf. Cloud files are not deleted.") },
            confirmButton = {
                TextButton(onClick = { state.deleteRemote(target) }) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { state.pendingDeleteRemote = null }) { Text("Cancel") }
            }
        )
    }

    state.pendingDeleteEntry?.let { entry ->
        AlertDialog(
            onDismissRequest = { state.pendingDeleteEntry = null },
            title = { Text("Delete ${entry.name}?") },
            text = { Text("Permanently deletes this ${if (entry.isDir) "folder" else "file"} on ${activeRemote?.name}.") },
            confirmButton = {
                TextButton(onClick = { state.deleteEntry(entry) }) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { state.pendingDeleteEntry = null }) { Text("Cancel") }
            }
        )
    }

    if (state.pendingBatchDelete && activeRemote != null) {
        val targets = state.entries.filter { it.path in state.selectedEntryPaths }
        AlertDialog(
            onDismissRequest = { state.pendingBatchDelete = false },
            title = { Text("Delete ${targets.size} items?") },
            text = { Text("Permanently deletes the selected items on ${activeRemote.name}.") },
            confirmButton = {
                TextButton(onClick = { state.batchDeleteSelected(targets) }) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { state.pendingBatchDelete = false }) { Text("Cancel") }
            }
        )
    }
}
