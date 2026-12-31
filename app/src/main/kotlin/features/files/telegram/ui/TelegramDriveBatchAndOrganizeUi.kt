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
// 6. Bulk Caption & #Tag Editor Dialog
// ============================================================================
@Composable
internal fun TelegramBulkCaptionTagDialog(
    files: List<TelegramDriveItem.File>,
    onDismiss: () -> Unit,
    onApply: (appendTags: List<String>, removeTags: List<String>, replaceCaption: String?) -> Unit
) {
    var appendInput by remember { mutableStateOf("") }
    var removeInput by remember { mutableStateOf("") }
    var replaceCaption by remember {
        mutableStateOf(if (files.size == 1) files.first().caption else "")
    }
    var shouldReplaceCaption by remember { mutableStateOf(files.size == 1) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(24.dp),
        title = {
            Text(
                text = "Captions & Tags (${files.size})",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                EmreTextField(
                    value = appendInput,
                    onValueChange = { appendInput = it },
                    label = { Text("Add #tags") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                EmreTextField(
                    value = removeInput,
                    onValueChange = { removeInput = it },
                    label = { Text("Remove #tags") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Caption", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = shouldReplaceCaption, onCheckedChange = { shouldReplaceCaption = it })
                }
                if (shouldReplaceCaption) {
                    EmreTextField(
                        value = replaceCaption,
                        onValueChange = { replaceCaption = it },
                        label = { Text("Caption") },
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        },
        confirmButton = {
            EmrePowerPillButton(
                text = "Apply",
                primary = true,
                onClick = {
                    val add = appendInput.split(Regex("[\\s,]+")).filter { it.isNotBlank() }
                    val rem = removeInput.split(Regex("[\\s,]+")).filter { it.isNotBlank() }
                    onApply(add, rem, if (shouldReplaceCaption) replaceCaption else null)
                }
            )
        },
        dismissButton = {
            EmrePowerPillButton(text = "Cancel", onClick = onDismiss)
        }
    )
}

// ============================================================================
// 7. Batch Virtual Rename Dialog (with Live Preview)
// ============================================================================
@Composable
internal fun TelegramBatchRenameDialog(
    files: List<TelegramDriveItem.File>,
    onDismiss: () -> Unit,
    onApply: (TelegramBatchRenameRule) -> Unit
) {
    var prefix by remember { mutableStateOf("") }
    var suffix by remember { mutableStateOf("") }
    var findText by remember { mutableStateOf("") }
    var replaceText by remember { mutableStateOf("") }
    var addNumbering by remember { mutableStateOf(false) }

    val rule = remember(prefix, suffix, findText, replaceText, addNumbering) {
        TelegramBatchRenameRule(
            prefix = prefix,
            suffix = suffix,
            findText = findText,
            replaceText = replaceText,
            useNumbering = addNumbering
        )
    }
    val preview = remember(files, rule) {
        TelegramDrivePowerTools.previewBatchRename(files.take(4), rule)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(24.dp),
        title = {
            Text(
                text = "Batch Rename (${files.size})",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    EmreTextField(
                        value = prefix,
                        onValueChange = { prefix = it },
                        label = { Text("Prefix") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    EmreTextField(
                        value = suffix,
                        onValueChange = { suffix = it },
                        label = { Text("Suffix") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    EmreTextField(
                        value = findText,
                        onValueChange = { findText = it },
                        label = { Text("Find") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    EmreTextField(
                        value = replaceText,
                        onValueChange = { replaceText = it },
                        label = { Text("Replace") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Numbering", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = addNumbering, onCheckedChange = { addNumbering = it })
                }
                if (preview.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            preview.forEach { (f, newName) ->
                                Text(
                                    text = "${f.name} → $newName",
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            EmrePowerPillButton(
                text = "Rename",
                primary = true,
                onClick = { onApply(rule) }
            )
        },
        dismissButton = {
            EmrePowerPillButton(text = "Cancel", onClick = onDismiss)
        }
    )
}

// ============================================================================
// 8. Smart Duplicate Cleanup Dialog
// ============================================================================
@Composable
internal fun TelegramSmartDuplicateCleanupDialog(
    groups: List<TelegramDuplicateGroup>,
    onDismiss: () -> Unit,
    onCleanup: (TelegramDuplicateKeepMode) -> Unit
) {
    var mode by remember { mutableStateOf(TelegramDuplicateKeepMode.KEEP_NEWEST) }
    val victims = remember(groups, mode) { TelegramDrivePowerTools.selectDuplicatesToTrash(groups, mode) }
    val reclaimBytes = remember(victims) { victims.sumOf { it.size } }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(24.dp),
        title = {
            Text(
                text = "Duplicates",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "${victims.size} · ${TelegramDriveFileUtils.formatSize(reclaimBytes)}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FileToolScrollableChoicePillRow(
                    options = listOf(
                        TelegramDuplicateKeepMode.KEEP_NEWEST,
                        TelegramDuplicateKeepMode.KEEP_LARGEST
                    ),
                    selectedOption = mode,
                    labelFor = {
                        when (it) {
                            TelegramDuplicateKeepMode.KEEP_NEWEST -> "Keep Newest"
                            TelegramDuplicateKeepMode.KEEP_LARGEST -> "Keep Largest"
                        }
                    },
                    onSelect = { mode = it },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            EmrePowerPillButton(
                text = "Trash (${victims.size})",
                primary = true,
                enabled = victims.isNotEmpty(),
                onClick = { onCleanup(mode) }
            )
        },
        dismissButton = {
            EmrePowerPillButton(text = "Cancel", onClick = onDismiss)
        }
    )
}

// ============================================================================
// 9. Save Smart Filter Dialog
// ============================================================================
@Composable
internal fun TelegramSaveSmartFilterDialog(
    initialQuery: String,
    initialFilter: TelegramFileFilter,
    onDismiss: () -> Unit,
    onSave: (name: String, query: String, filter: TelegramFileFilter) -> Unit
) {
    var name by remember { mutableStateOf(initialQuery.ifBlank { initialFilter.label }) }
    var query by remember { mutableStateOf(initialQuery) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(24.dp),
        title = {
            Text(
                text = "Smart Filter",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
                    label = { Text("Query") },
                    singleLine = true,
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
                    if (name.trim().isNotBlank()) onSave(name.trim(), query.trim(), initialFilter)
                }
            )
        },
        dismissButton = {
            EmrePowerPillButton(text = "Cancel", onClick = onDismiss)
        }
    )
}

// ============================================================================
// 10. Folder Cover & Folder Note Dialog
// ============================================================================
@Composable
internal fun TelegramFolderCoverAndNoteDialog(
    folder: TelegramDriveItem.Folder,
    candidateImages: List<TelegramDriveItem.File>,
    onDismiss: () -> Unit,
    onSave: (coverFileId: Long?, coverThumbPath: String?, note: String?) -> Unit
) {
    var note by remember { mutableStateOf(folder.note.orEmpty()) }
    var selectedCoverId by remember { mutableStateOf<Long?>(null) }
    var selectedCoverPath by remember { mutableStateOf(folder.coverThumbPath) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(24.dp),
        title = {
            Text(
                text = "Folder Details",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                EmreTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("Note") },
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )
                if (candidateImages.isNotEmpty()) {
                    Text(
                        text = "Cover",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 180.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        item(key = "clear_cover") {
                            Surface(
                                shape = CircleShape,
                                color = if (selectedCoverPath == null) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                                onClick = {
                                    selectedCoverId = null
                                    selectedCoverPath = null
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "None",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (selectedCoverPath == null) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp)
                                )
                            }
                        }
                        items(candidateImages.take(20), key = { it.id }) { img ->
                            val active = selectedCoverId == img.id || (selectedCoverId == null && selectedCoverPath != null && selectedCoverPath == img.thumbnailPath)
                            Surface(
                                shape = CircleShape,
                                color = if (active) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                                onClick = {
                                    selectedCoverId = img.id
                                    selectedCoverPath = img.thumbnailPath ?: img.localPath
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = img.name,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (active) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    modifier = Modifier
                                        .padding(horizontal = 14.dp, vertical = 9.dp)
                                        .basicMarquee(iterations = Int.MAX_VALUE)
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            EmrePowerPillButton(
                text = "Save",
                primary = true,
                onClick = { onSave(selectedCoverId, selectedCoverPath, note.trim().ifBlank { null }) }
            )
        },
        dismissButton = {
            EmrePowerPillButton(text = "Cancel", onClick = onDismiss)
        }
    )
}


// ============================================================================
// 16. Trash Viewer & Restore-to-Original-Folder Sheet
// ============================================================================
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TelegramTrashSheet(
    repository: TelegramDriveRepository,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val trashItems by repository.observeTrashItems().collectAsState(initial = emptyList())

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
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Outlined.Delete, contentDescription = null)
                    Text(
                        text = "Trash (${trashItems.size})",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                if (trashItems.isNotEmpty()) {
                    EmrePowerPillButton(
                        text = "Empty",
                        destructive = true,
                        onClick = {
                            repository.emptyTrash { count ->
                                Toast.makeText(context, "Deleted $count item(s)", Toast.LENGTH_SHORT).show()
                            }
                        }
                    )
                }
            }

            if (trashItems.isEmpty()) {
                Text(
                    text = "Empty",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp)
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(trashItems, key = { "${it.parentChatId}_${it.id}" }) { item ->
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
                                        text = item.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 1,
                                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                    )
                                    Text(
                                        text = TelegramDriveFileUtils.formatSize(item.size),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        repository.restoreFilesFromTrash(listOf(item))
                                        Toast.makeText(context, "Restored ${item.name}", Toast.LENGTH_SHORT).show()
                                    },
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Icon(Icons.Outlined.Restore, contentDescription = "Restore", modifier = Modifier.size(19.dp))
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}

// ============================================================================
// 17. Virtual Shortcut (Multi-Folder Link) Picker Dialog
// ============================================================================
@Composable
internal fun TelegramAddShortcutFolderDialog(
    files: List<TelegramDriveItem.File>,
    folders: List<TelegramDriveItem.Folder>,
    onDismiss: () -> Unit,
    onPickFolder: (virtualFolderId: String) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(24.dp),
        title = {
            Text(
                text = "Add Shortcut (${files.size})",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            if (folders.isEmpty()) {
                Text(
                    text = "No folders",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp)
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 220.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(folders.filter { it.virtualId != null }, key = { it.virtualId!! }) { folder ->
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            onClick = { onPickFolder(folder.virtualId!!) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Outlined.Folder, contentDescription = null, modifier = Modifier.size(18.dp))
                                Text(
                                    text = folder.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            EmrePowerPillButton(text = "Cancel", onClick = onDismiss)
        }
    )
}

