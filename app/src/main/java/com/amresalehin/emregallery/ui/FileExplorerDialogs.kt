package com.amresalehin.emregallery.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.amresalehin.emregallery.files.FileEntry
import com.amresalehin.emregallery.files.FilePropertiesInfo
import com.amresalehin.emregallery.files.FileSortField
import com.amresalehin.emregallery.files.FileSortOrder
import com.amresalehin.emregallery.files.FileViewMode
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun CreateFileItemDialog(
    isFolder: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var name by remember { mutableStateOf(if (isFolder) "" else "untitled.txt") }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = if (isFolder) Icons.Default.CreateNewFolder else Icons.Default.Description,
                contentDescription = null
            )
        },
        title = { Text(if (isFolder) "New folder" else "New text file") },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                label = { Text(if (isFolder) "Folder name" else "File name") },
                placeholder = { Text(if (isFolder) "e.g. Documents" else "e.g. notes.txt") },
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(name.trim()) },
                enabled = name.isNotBlank()
            ) {
                Text("Create")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
fun RenameFileItemDialog(
    entry: FileEntry,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var newName by remember(entry.path) { mutableStateOf(entry.name) }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.Edit, contentDescription = null) },
        title = { Text("Rename") },
        text = {
            OutlinedTextField(
                value = newName,
                onValueChange = { newName = it },
                singleLine = true,
                label = { Text("Name") },
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(newName.trim()) },
                enabled = newName.isNotBlank() && newName.trim() != entry.name
            ) {
                Text("Rename")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
fun CompressZipDialog(
    itemCount: Int,
    defaultArchiveName: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var archiveName by remember(defaultArchiveName) { mutableStateOf(defaultArchiveName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.Archive, contentDescription = null) },
        title = { Text("Compress to ZIP") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Archive $itemCount ${if (itemCount == 1) "item" else "items"} into the current folder.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = archiveName,
                    onValueChange = { archiveName = it },
                    singleLine = true,
                    label = { Text("Archive name") },
                    suffix = { if (!archiveName.endsWith(".zip", ignoreCase = true)) Text(".zip") },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val trimmed = archiveName.trim()
                    val finalName = if (trimmed.endsWith(".zip", ignoreCase = true)) trimmed else "$trimmed.zip"
                    onConfirm(finalName)
                },
                enabled = archiveName.isNotBlank()
            ) {
                Text("Compress")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
fun DeleteFilesConfirmDialog(
    targets: List<FileEntry>,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    val hasFolders = targets.any { it.isDirectory }
    val summary = if (targets.size == 1) {
        "Permanently delete \"${targets.first().name}\"?"
    } else {
        "Permanently delete ${targets.size} selected items?"
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                Icons.Default.DeleteForever,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error
            )
        },
        title = { Text("Delete permanently") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(summary, style = MaterialTheme.typography.bodyMedium)
                if (hasFolders) {
                    Text(
                        "Folders and all of their contents will be permanently removed and cannot be undone.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError
                )
            ) {
                Text("Delete")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
fun FilePropertiesDialog(
    properties: FilePropertiesInfo?,
    loading: Boolean,
    calculatingHash: Boolean,
    onCalculateSha256: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val dateFormatter = remember { SimpleDateFormat("d MMM yyyy, h:mm:ss a", Locale.ENGLISH) }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.Info, contentDescription = null) },
        title = {
            Text(
                text = properties?.entry?.name ?: "Properties",
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        },
        text = {
            if (loading || properties == null) {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(32.dp))
                }
            } else {
                val entry = properties.entry
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    PropertyRow("Type", if (entry.isDirectory) "Folder" else entry.mimeType)
                    PropertyRow("Path", entry.path)
                    PropertyRow(
                        label = if (entry.isDirectory) "Total size" else "Size",
                        value = if (properties.recursiveSizeBytes == 0L) "0 B" else formatBytes(properties.recursiveSizeBytes)
                    )
                    if (entry.isDirectory) {
                        PropertyRow(
                            label = "Contains",
                            value = "${properties.fileCount} files, ${properties.folderCount} folders"
                        )
                    }
                    PropertyRow(
                        label = "Modified",
                        value = if (entry.lastModifiedMillis > 0L) dateFormatter.format(Date(entry.lastModifiedMillis)) else "Unknown"
                    )
                    PropertyRow("Permissions", properties.permissionsSummary)

                    if (!entry.isDirectory) {
                        if (properties.sha256 != null) {
                            PropertyRow("SHA-256", properties.sha256, monospace = true)
                        } else {
                            OutlinedButton(
                                onClick = onCalculateSha256,
                                enabled = !calculatingHash,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                if (calculatingHash) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                    Spacer(Modifier.width(8.dp))
                                    Text("Computing SHA-256…")
                                } else {
                                    Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("Compute SHA-256 checksum")
                                }
                            }
                        }
                    }

                    OutlinedButton(
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("File path", entry.path))
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Copy full path")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

@Composable
private fun PropertyRow(
    label: String,
    value: String,
    monospace: Boolean = false
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = if (monospace) {
                MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
            } else {
                MaterialTheme.typography.bodyMedium
            },
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FileSortAndViewSheet(
    sortOrder: FileSortOrder,
    viewMode: FileViewMode,
    showHidden: Boolean,
    onSortOrderChange: (FileSortOrder) -> Unit,
    onViewModeChange: (FileViewMode) -> Unit,
    onShowHiddenChange: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = "Sort & Display",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )

            // View mode
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                FilterChip(
                    selected = viewMode == FileViewMode.LIST,
                    onClick = { onViewModeChange(FileViewMode.LIST) },
                    label = { Text("List view") },
                    leadingIcon = { Icon(Icons.Default.ViewAgenda, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    modifier = Modifier.weight(1f)
                )
                FilterChip(
                    selected = viewMode == FileViewMode.GRID,
                    onClick = { onViewModeChange(FileViewMode.GRID) },
                    label = { Text("Grid view") },
                    leadingIcon = { Icon(Icons.Default.GridView, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    modifier = Modifier.weight(1f)
                )
            }

            // Sort field
            Text(
                text = "Sort by",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FileSortField.entries.forEach { field ->
                    val selected = sortOrder.field == field
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                        onClick = {
                            if (selected) {
                                onSortOrderChange(sortOrder.copy(ascending = !sortOrder.ascending))
                            } else {
                                val defaultAsc = field == FileSortField.NAME || field == FileSortField.TYPE
                                onSortOrderChange(sortOrder.copy(field = field, ascending = defaultAsc))
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = field.label,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface
                            )
                            if (selected) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = if (sortOrder.ascending) "Ascending" else "Descending",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer
                                    )
                                    Icon(
                                        imageVector = if (sortOrder.ascending) Icons.Default.ArrowUpward else Icons.Default.ArrowDownward,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                        tint = MaterialTheme.colorScheme.onSecondaryContainer
                                    )
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Folders first", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    Text("Keep directories grouped above files", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(
                    checked = sortOrder.foldersFirst,
                    onCheckedChange = { onSortOrderChange(sortOrder.copy(foldersFirst = it)) }
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Show hidden files", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    Text("Display dotfiles and hidden directories", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(
                    checked = showHidden,
                    onCheckedChange = onShowHiddenChange
                )
            }

            Spacer(Modifier.height(8.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TextFileEditorDialog(
    entry: FileEntry,
    initialText: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var content by remember(entry.path, initialText) { mutableStateOf(initialText) }
    val hasChanges = content != initialText

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text(
                                text = entry.name,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = if (hasChanges) "Unsaved changes" else formatBytes(entry.sizeBytes),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (hasChanges) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Default.Close, contentDescription = "Close editor")
                        }
                    },
                    actions = {
                        FilledTonalButton(
                            onClick = { onSave(content) },
                            enabled = hasChanges && entry.canWrite,
                            modifier = Modifier.padding(end = 8.dp)
                        ) {
                            Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Save")
                        }
                    }
                )
            }
        ) { innerPadding ->
            OutlinedTextField(
                value = content,
                onValueChange = { content = it },
                readOnly = !entry.canWrite,
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(12.dp)
            )
        }
    }
}
