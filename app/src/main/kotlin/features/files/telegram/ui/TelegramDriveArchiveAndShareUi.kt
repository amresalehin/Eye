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
// 4. Cloud ZIP Builder & Single-File Peek / Extract
// ============================================================================
@Composable
internal fun TelegramZipBuilderDialog(
    selectedCount: Int,
    onDismiss: () -> Unit,
    onBuildZip: (archiveName: String, encrypt: Boolean) -> Unit
) {
    var name by remember {
        mutableStateOf("Archive_${SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())}.zip")
    }
    var encrypt by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(24.dp),
        title = {
            Text(
                text = "Create ZIP ($selectedCount)",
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
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Encrypt", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = encrypt, onCheckedChange = { encrypt = it })
                }
            }
        },
        confirmButton = {
            EmrePowerPillButton(
                text = "Create",
                primary = true,
                onClick = { onBuildZip(name.trim().ifBlank { "archive.zip" }, encrypt) }
            )
        },
        dismissButton = {
            EmrePowerPillButton(text = "Cancel", onClick = onDismiss)
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TelegramCloudZipPeekSheet(
    file: TelegramDriveItem.File,
    repository: TelegramDriveRepository,
    currentChatId: Long?,
    currentVirtualFolderId: String?,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var loading by remember(file.id) { mutableStateOf(true) }
    var error by remember(file.id) { mutableStateOf<String?>(null) }
    var entries by remember(file.id) { mutableStateOf<List<TelegramZipEntryInfo>>(emptyList()) }
    var extractingEntry by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(file.id) {
        loading = true
        error = null
        repository.peekCloudZip(file) { res ->
            loading = false
            res.fold(
                onSuccess = { entries = it },
                onFailure = { error = it.message ?: "Read failed" }
            )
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(Icons.Outlined.Archive, contentDescription = null)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = file.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                    )
                    if (!loading && error == null) {
                        Text(
                            text = "${entries.size} items",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            if (loading) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 28.dp),
                    contentAlignment = Alignment.Center
                ) { CircularProgressIndicator(modifier = Modifier.size(28.dp)) }
            } else if (error != null) {
                Text(
                    text = error ?: "Read failed",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp)
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(entries.filterNot { it.isDirectory }, key = { it.name }) { entry ->
                        val isBusy = extractingEntry == entry.name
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
                                        text = entry.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 1,
                                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                    )
                                    Text(
                                        text = TelegramDriveFileUtils.formatSize(entry.size),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (isBusy) {
                                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                } else {
                                    IconButton(
                                        onClick = {
                                            extractingEntry = entry.name
                                            repository.extractSingleZipEntryFromCloud(
                                                file = file,
                                                entryName = entry.name,
                                                uploadBackToFolder = false
                                            ) { res ->
                                                extractingEntry = null
                                                val msg = res.fold(
                                                    onSuccess = { out -> "Extracted ${out.name}" },
                                                    onFailure = { err -> err.message ?: "Extract failed" }
                                                )
                                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                            }
                                        },
                                        modifier = Modifier.size(34.dp)
                                    ) {
                                        Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = "Extract", modifier = Modifier.size(18.dp))
                                    }
                                    IconButton(
                                        onClick = {
                                            extractingEntry = entry.name
                                            repository.extractSingleZipEntryFromCloud(
                                                file = file,
                                                entryName = entry.name,
                                                uploadBackToFolder = true,
                                                targetChatId = currentChatId,
                                                targetVirtualFolderId = currentVirtualFolderId ?: "0"
                                            ) { res ->
                                                extractingEntry = null
                                                val msg = res.fold(
                                                    onSuccess = { out -> "Uploaded ${out.name}" },
                                                    onFailure = { err -> err.message ?: "Extract failed" }
                                                )
                                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                            }
                                        },
                                        modifier = Modifier.size(34.dp)
                                    ) {
                                        Icon(Icons.Outlined.KeyboardArrowUp, contentDescription = "To Cloud", modifier = Modifier.size(18.dp))
                                    }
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
// 5. LAN Stream & QR Share Sheet
// ============================================================================
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TelegramLanQrShareSheet(
    session: TelegramLanShareSession,
    onStop: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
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
                .padding(horizontal = 20.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Outlined.Share, contentDescription = null)
                Text(
                    text = "LAN Share",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Text(
                text = session.fileName,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
            )
            TelegramQrCodeBox(content = session.url, size = 210.dp)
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
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = session.url,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        modifier = Modifier
                            .weight(1f)
                            .basicMarquee(iterations = Int.MAX_VALUE)
                    )
                    IconButton(
                        onClick = { copyToClipboard(context, "LAN link", session.url) },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy", modifier = Modifier.size(18.dp))
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                EmrePowerPillButton(
                    text = "Hide",
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f)
                )
                EmrePowerPillButton(
                    text = "Stop",
                    primary = true,
                    onClick = {
                        onStop()
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}


// ============================================================================
// 11. EXIF, Codec & SHA-256 Inspector Sheet
// ============================================================================
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TelegramFileInspectorSheet(
    file: TelegramDriveItem.File,
    repository: TelegramDriveRepository,
    onDismiss: () -> Unit,
    onOpenVersions: (() -> Unit)? = null
) {
    val context = LocalContext.current
    var info by remember(file.id) { mutableStateOf<TelegramFileDetailedInfo?>(null) }

    LaunchedEffect(file.id) {
        repository.inspectCloudFileDetails(file) { details -> info = details }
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
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Outlined.Info, contentDescription = null)
                Text(
                    text = "Details",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                if (onOpenVersions != null) {
                    val vCount = remember(file.id) { repository.getFileVersions(file).size }
                    EmrePowerPillButton(
                        text = if (vCount > 0) "Versions ($vCount)" else "Versions",
                        onClick = onOpenVersions
                    )
                }
            }

            val d = info
            if (d == null) {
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
                        .heightIn(max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val rows = buildList {
                        add("Name" to d.fileName)
                        add("Size" to TelegramDriveFileUtils.formatSize(d.sizeBytes))
                        add("MIME" to d.mimeType)
                        if (d.width != null && d.height != null) add("Resolution" to "${d.width} × ${d.height}")
                        if (d.durationMs != null) add("Duration" to TelegramDriveFileUtils.formatDurationCompact(d.durationMs))
                        if (d.bitrateBps != null) add("Bitrate" to "${d.bitrateBps / 1000} kbps")
                        if (!d.cameraModel.isNullOrBlank()) add("Camera" to d.cameraModel)
                        if (!d.dateTaken.isNullOrBlank()) add("Date" to d.dateTaken)
                        if (!d.gpsLatLon.isNullOrBlank()) add("GPS" to d.gpsLatLon)
                        if (d.caption.isNotBlank()) add("Caption" to d.caption)
                        if (d.tags.isNotEmpty()) add("Tags" to d.tags.joinToString(" "))
                        if (!d.sha256.isNullOrBlank()) add("SHA-256" to d.sha256)
                        if (!d.messageLink.isNullOrBlank()) add("Link" to d.messageLink)
                    }
                    items(rows) { (label, value) ->
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            onClick = { copyToClipboard(context, label, value) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = value,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontFamily = if (label == "SHA-256" || label == "Link") FontFamily.Monospace else FontFamily.Default
                                    )
                                }
                                Icon(
                                    imageVector = Icons.Outlined.ContentCopy,
                                    contentDescription = "Copy",
                                    modifier = Modifier.size(16.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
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
// 15. One-Tap Cloud File Converter & PDF OCR Sheet
// ============================================================================
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TelegramCloudConvertAndOcrSheet(
    file: TelegramDriveItem.File,
    repository: TelegramDriveRepository,
    currentChatId: Long?,
    currentVirtualFolderId: String?,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val ext = remember(file.name) { file.name.substringAfterLast('.', "").lowercase(Locale.ROOT) }
    val formats = remember(ext) {
        runCatching { FileConverterEngine.compatibleTargetsForExtension(ext) }.getOrDefault(emptyList())
    }
    val isPdf = ext == "pdf"
    var busyLabel by remember { mutableStateOf<String?>(null) }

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
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Outlined.AutoAwesome, contentDescription = null)
                Text(
                    text = "Convert & OCR",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Text(
                text = file.name,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
            )

            if (busyLabel != null) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            if (isPdf) {
                EmrePowerPillButton(
                    text = "OCR to .txt",
                    primary = true,
                    enabled = busyLabel == null,
                    onClick = {
                        busyLabel = "OCR"
                        repository.extractOcrFromCloudFile(
                            file = file,
                            uploadTxtBack = true
                        ) { res ->
                            busyLabel = null
                            res.fold(
                                onSuccess = {
                                    Toast.makeText(context, "OCR uploaded", Toast.LENGTH_SHORT).show()
                                    onDismiss()
                                },
                                onFailure = { err ->
                                    Toast.makeText(context, err.message ?: "OCR failed", Toast.LENGTH_SHORT).show()
                                }
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            if (formats.isEmpty()) {
                Text(
                    text = "Unsupported",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp)
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(formats, key = { it.name }) { fmt: ConvertFormat ->
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                            onClick = {
                                if (busyLabel == null) {
                                    busyLabel = fmt.label
                                    repository.convertCloudFile(
                                        file = file,
                                        targetFormat = fmt,
                                        uploadBackToFolder = true
                                    ) { res ->
                                        busyLabel = null
                                        res.fold(
                                            onSuccess = { outputs ->
                                                Toast.makeText(context, "Uploaded ${outputs.size} file(s)", Toast.LENGTH_SHORT).show()
                                                onDismiss()
                                            },
                                            onFailure = { err ->
                                                Toast.makeText(context, err.message ?: "Convert failed", Toast.LENGTH_SHORT).show()
                                            }
                                        )
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(fmt.label, style = MaterialTheme.typography.bodyMedium)
                                Text(".${fmt.extension}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}

