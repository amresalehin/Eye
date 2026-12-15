package com.amresalehin.emregallery.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.amresalehin.emregallery.files.BatchRenameOptions
import androidx.compose.material3.FilterChip
import androidx.compose.foundation.horizontalScroll
import com.amresalehin.emregallery.files.BatchRenameCase
import com.amresalehin.emregallery.files.BatchRenamePreviewItem
import com.amresalehin.emregallery.files.DuplicateGroup
import com.amresalehin.emregallery.files.FileEntry
import com.amresalehin.emregallery.files.FileExplorerToolsEngine
import com.amresalehin.emregallery.files.FilePropertiesInfo
import com.amresalehin.emregallery.files.MultiHashResult
import com.amresalehin.emregallery.files.StorageAnalysisReport
import com.amresalehin.emregallery.files.TrashedFileItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BatchRenameDialog(
    entries: List<FileEntry>,
    onConfirm: (List<BatchRenamePreviewItem>) -> Unit,
    onDismiss: () -> Unit
) {
    var prefix by remember { mutableStateOf("") }
    var suffix by remember { mutableStateOf("") }
    var findText by remember { mutableStateOf("") }
    var replaceText by remember { mutableStateOf("") }
    var useNumbering by remember { mutableStateOf(false) }
    var startNumberText by remember { mutableStateOf("1") }
    var padDigitsText by remember { mutableStateOf("2") }
    var useRegex by remember { mutableStateOf(false) }
    var caseTransform by remember { mutableStateOf(BatchRenameCase.NONE) }
    var customExtension by remember { mutableStateOf("") }

    val startNumber = startNumberText.toIntOrNull()?.coerceAtLeast(0) ?: 1
    val padDigits = padDigitsText.toIntOrNull()?.coerceIn(1, 6) ?: 2

    val options = remember(prefix, suffix, findText, replaceText, useNumbering, startNumber, padDigits, useRegex, caseTransform, customExtension) {
        BatchRenameOptions(
            prefix = prefix,
            suffix = suffix,
            findText = findText,
            replaceText = replaceText,
            useNumbering = useNumbering,
            startNumber = startNumber,
            padDigits = padDigits,
            useRegex = useRegex,
            caseTransform = caseTransform,
            customExtension = customExtension
        )
    }

    val previewItems = remember(entries, options) {
        FileExplorerToolsEngine.previewBatchRename(entries, options)
    }
    val conflictCount = remember(previewItems) { previewItems.count { it.hasConflict } }
    val changedCount = remember(previewItems) {
        previewItems.count { it.newName != it.originalEntry.name }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                FileToolFloatingTopBar(
                    title = "Batch Rename",
                    subtitle = "${entries.size} selected · $changedCount will change",
                    onBack = onDismiss,
                    actions = {
                        Button(
                            onClick = { onConfirm(previewItems) },
                            enabled = changedCount > 0 && conflictCount == 0,
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                            modifier = Modifier
                                .padding(end = 4.dp)
                                .height(36.dp)
                        ) {
                            Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Rename", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                )
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = prefix,
                        onValueChange = { prefix = it },
                        singleLine = true,
                        label = { Text("Prefix ({date})") },
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = suffix,
                        onValueChange = { suffix = it },
                        singleLine = true,
                        label = { Text("Suffix") },
                        modifier = Modifier.weight(1f)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = findText,
                        onValueChange = { findText = it },
                        singleLine = true,
                        label = { Text("Find") },
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = replaceText,
                        onValueChange = { replaceText = it },
                        singleLine = true,
                        label = { Text("Replace") },
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilterChip(
                        selected = useRegex,
                        onClick = { useRegex = !useRegex },
                        label = { Text("Regex") }
                    )
                    BatchRenameCase.entries.forEach { mode ->
                        FilterChip(
                            selected = caseTransform == mode,
                            onClick = { caseTransform = mode },
                            label = { Text(mode.label) }
                        )
                    }
                }
                OutlinedTextField(
                    value = customExtension,
                    onValueChange = { customExtension = it },
                    singleLine = true,
                    label = { Text("Change extension (optional, e.g. jpg)") },
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Sequential numbering",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "Append zero-padded index to each name",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = useNumbering,
                        onCheckedChange = { useNumbering = it }
                    )
                }

                if (useNumbering) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = startNumberText,
                            onValueChange = { startNumberText = it.filter { ch -> ch.isDigit() } },
                            singleLine = true,
                            label = { Text("Start at") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = padDigitsText,
                            onValueChange = { padDigitsText = it.filter { ch -> ch.isDigit() } },
                            singleLine = true,
                            label = { Text("Pad digits (1-6)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                if (conflictCount > 0) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                Icons.Default.Warning,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "$conflictCount naming ${if (conflictCount == 1) "conflict" else "conflicts"} detected. Adjust rules before renaming.",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                Text(
                    text = "Live preview",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    contentPadding = PaddingValues(bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(previewItems, key = { it.originalEntry.path }) { item ->
                        val isChanged = item.newName != item.originalEntry.name
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = when {
                                item.hasConflict -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f)
                                isChanged -> MaterialTheme.colorScheme.surfaceContainerHigh
                                else -> MaterialTheme.colorScheme.surfaceContainerLow
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = item.originalEntry.name,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = "→ ${item.newName}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = if (isChanged) FontWeight.SemiBold else FontWeight.Normal,
                                        color = when {
                                            item.hasConflict -> MaterialTheme.colorScheme.error
                                            isChanged -> MaterialTheme.colorScheme.primary
                                            else -> MaterialTheme.colorScheme.onSurface
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (item.hasConflict) {
                                        Icon(
                                            Icons.Default.Warning,
                                            contentDescription = "Conflict",
                                            tint = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(16.dp)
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

@Composable
fun MultiHashPropertiesDialog(
    properties: FilePropertiesInfo?,
    loading: Boolean,
    multiHash: MultiHashResult?,
    computingHashes: Boolean,
    onComputeAllHashes: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val dateFormatter = remember { SimpleDateFormat("d MMM yyyy, h:mm:ss a", Locale.ENGLISH) }
    var copiedLabel by remember { mutableStateOf<String?>(null) }

    fun copyText(label: String, text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
        copiedLabel = label
    }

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
                    PowerPropertyRow("Type", if (entry.isDirectory) "Folder" else entry.mimeType)
                    PowerPropertyRow("Path", entry.path)
                    PowerPropertyRow(
                        label = if (entry.isDirectory) "Total size" else "Size",
                        value = if (properties.recursiveSizeBytes == 0L) "0 B" else formatBytes(properties.recursiveSizeBytes)
                    )
                    if (entry.isDirectory) {
                        PowerPropertyRow(
                            label = "Contains",
                            value = "${properties.fileCount} files, ${properties.folderCount} folders"
                        )
                    }
                    PowerPropertyRow(
                        label = "Modified",
                        value = if (entry.lastModifiedMillis > 0L) dateFormatter.format(Date(entry.lastModifiedMillis)) else "Unknown"
                    )
                    PowerPropertyRow("Permissions", properties.permissionsSummary)

                    if (!entry.isDirectory) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                        if (multiHash != null) {
                            var verifyHashInput by remember(entry.path) { mutableStateOf("") }
                            val matchedAlgo = remember(verifyHashInput, multiHash) {
                                multiHash.matchesChecksum(verifyHashInput)
                            }
                            OutlinedTextField(
                                value = verifyHashInput,
                                onValueChange = { verifyHashInput = it },
                                singleLine = true,
                                label = { Text("Paste checksum to verify") },
                                supportingText = if (verifyHashInput.isNotBlank()) {
                                    {
                                        Text(
                                            text = if (matchedAlgo != null) "Match verified ($matchedAlgo)" else "Checksum does not match",
                                            color = if (matchedAlgo != null) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.error
                                            }
                                        )
                                    }
                                } else null,
                                modifier = Modifier.fillMaxWidth()
                            )
                            if (multiHash.crc32.isNotEmpty()) {
                                CopyableHashRow("CRC32", multiHash.crc32, copiedLabel == "CRC32") {
                                    copyText("CRC32", multiHash.crc32)
                                }
                            }
                            CopyableHashRow("MD5", multiHash.md5, copiedLabel == "MD5") {
                                copyText("MD5", multiHash.md5)
                            }
                            CopyableHashRow("SHA-1", multiHash.sha1, copiedLabel == "SHA-1") {
                                copyText("SHA-1", multiHash.sha1)
                            }
                            CopyableHashRow("SHA-256", multiHash.sha256, copiedLabel == "SHA-256") {
                                copyText("SHA-256", multiHash.sha256)
                            }
                            CopyableHashRow("SHA-512", multiHash.sha512, copiedLabel == "SHA-512") {
                                copyText("SHA-512", multiHash.sha512)
                            }
                        } else {
                            if (properties.sha256 != null) {
                                CopyableHashRow("SHA-256", properties.sha256, copiedLabel == "SHA-256") {
                                    copyText("SHA-256", properties.sha256)
                                }
                            }
                            OutlinedButton(
                                onClick = onComputeAllHashes,
                                enabled = !computingHashes,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                if (computingHashes) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                    Spacer(Modifier.width(8.dp))
                                    Text("Computing checksums…")
                                } else {
                                    Icon(Icons.Default.Key, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("Compute CRC32 / MD5 / SHA-1 / 256 / 512")
                                }
                            }
                        }
                    }

                    OutlinedButton(
                        onClick = { copyText("File path", entry.path) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = if (copiedLabel == "File path") Icons.Default.Check else Icons.Default.ContentCopy,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(if (copiedLabel == "File path") "Path copied" else "Copy full path")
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
private fun PowerPropertyRow(
    label: String,
    value: String
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun CopyableHashRow(
    label: String,
    hashValue: String,
    copied: Boolean,
    onCopy: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = if (copied) "$label (Copied)" else label,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (copied) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = hashValue,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp
                    ),
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            IconButton(onClick = onCopy) {
                Icon(
                    imageVector = if (copied) Icons.Default.Check else Icons.Default.ContentCopy,
                    contentDescription = "Copy $label",
                    tint = if (copied) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}
