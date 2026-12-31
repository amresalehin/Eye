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

private fun copyToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
    Toast.makeText(context, "Copied $label", Toast.LENGTH_SHORT).show()
}

// ============================================================================
// Emre Style Monochrome Primitives (Floating Top Bar + Pill Buttons)
// ============================================================================
@Composable
private fun EmrePowerPillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    primary: Boolean = false,
    destructive: Boolean = false
) {
    val containerColor = when {
        primary -> MaterialTheme.colorScheme.inverseSurface
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val contentColor = when {
        primary -> MaterialTheme.colorScheme.inverseOnSurface
        destructive -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurface
    }
    Surface(
        shape = CircleShape,
        color = containerColor,
        contentColor = contentColor,
        enabled = enabled,
        onClick = onClick,
        modifier = modifier.graphicsLayer { alpha = if (enabled) 1f else 0.38f }
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun EmrePowerFloatingTopBar(
    title: String,
    subtitle: String? = null,
    onClose: () -> Unit,
    actionLabel: String? = null,
    actionEnabled: Boolean = true,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 4.dp,
            shadowElevation = 8.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                IconButton(onClick = onClose) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Close",
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                        )
                    }
                }
                if (actionLabel != null && onAction != null) {
                    EmrePowerPillButton(
                        text = actionLabel,
                        onClick = onAction,
                        enabled = actionEnabled,
                        primary = true,
                        modifier = Modifier.padding(end = 4.dp)
                    )
                }
            }
        }
    }
}

// ============================================================================
// 1. Direct URL -> Telegram Cloud Fetch Dialog
// ============================================================================
@Composable
internal fun TelegramUrlFetchDialog(
    initialUrl: String = "",
    onDismiss: () -> Unit,
    onFetch: (url: String, customFileName: String?, encrypt: Boolean) -> Unit
) {
    var url by remember { mutableStateOf(initialUrl) }
    var customName by remember { mutableStateOf("") }
    var encrypt by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(24.dp),
        title = {
            Text(
                text = "Fetch URL",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                EmreTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                EmreTextField(
                    value = customName,
                    onValueChange = { customName = it },
                    label = { Text("File name") },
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
                text = "Fetch",
                primary = true,
                enabled = url.trim().startsWith("http://", true) || url.trim().startsWith("https://", true),
                onClick = {
                    if (url.trim().isNotBlank()) {
                        onFetch(url.trim(), customName.trim().ifBlank { null }, encrypt)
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
// 2. Full-Screen Markdown / Text Note Creator
// ============================================================================
@Composable
internal fun TelegramMarkdownNoteEditorDialog(
    initialTitle: String = "",
    initialContent: String = "",
    onDismiss: () -> Unit,
    onSave: (title: String, content: String, asMarkdown: Boolean, encrypt: Boolean) -> Unit
) {
    var title by remember { mutableStateOf(initialTitle) }
    var content by remember { mutableStateOf(initialContent) }
    var asMarkdown by remember { mutableStateOf(true) }
    var encrypt by remember { mutableStateOf(false) }

    val words = remember(content) {
        content.trim().split(Regex("\\s+")).count { it.isNotBlank() }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .navigationBarsPadding()
                    .imePadding()
            ) {
                EmrePowerFloatingTopBar(
                    title = "New Note",
                    subtitle = "$words words · ${if (asMarkdown) ".md" else ".txt"}",
                    onClose = onDismiss,
                    actionLabel = "Save",
                    actionEnabled = content.isNotBlank() || title.isNotBlank(),
                    onAction = {
                        val finalTitle = title.trim().ifBlank {
                            "Note_${SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())}"
                        }
                        onSave(finalTitle, content, asMarkdown, encrypt)
                    }
                )

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    EmreTextField(
                        value = title,
                        onValueChange = { title = it },
                        label = { Text("Title") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FileToolScrollableChoicePillRow(
                            options = listOf(".md", ".txt"),
                            selectedOption = if (asMarkdown) ".md" else ".txt",
                            labelFor = { it },
                            onSelect = { asMarkdown = it == ".md" },
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            imageVector = Icons.Outlined.Lock,
                            contentDescription = "Encrypt",
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Switch(checked = encrypt, onCheckedChange = { encrypt = it })
                    }

                    EmreTextField(
                        value = content,
                        onValueChange = { content = it },
                        label = { Text("Content") },
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    )
                }
            }
        }
    }
}

// ============================================================================
// 3. Voice Memo -> Cloud Folder Sheet
// ============================================================================
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TelegramVoiceMemoSheet(
    onDismiss: () -> Unit,
    onUploadVoiceMemo: (file: File, displayName: String, encrypt: Boolean) -> Unit
) {
    val context = LocalContext.current
    var hasMicPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> hasMicPermission = granted }

    var isRecording by remember { mutableStateOf(false) }
    var elapsedSec by remember { mutableIntStateOf(0) }
    var recordedFile by remember { mutableStateOf<File?>(null) }
    var memoTitle by remember {
        mutableStateOf("Voice_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}")
    }
    var encrypt by remember { mutableStateOf(false) }
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }

    LaunchedEffect(isRecording) {
        if (isRecording) {
            elapsedSec = 0
            while (isRecording) {
                delay(1000L)
                elapsedSec++
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { recorder?.stop() }
            runCatching { recorder?.release() }
        }
    }

    fun startRec() {
        if (!hasMicPermission) {
            permLauncher.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        val outFile = File(
            TelegramDriveFileUtils.scopedStagingDir(context),
            "voice_${System.currentTimeMillis()}.m4a"
        )
        runCatching {
            val mr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(context)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
            mr.setAudioSource(MediaRecorder.AudioSource.MIC)
            mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            mr.setAudioEncodingBitRate(128_000)
            mr.setAudioSamplingRate(44_100)
            mr.setOutputFile(outFile.absolutePath)
            mr.prepare()
            mr.start()
            recorder = mr
            recordedFile = outFile
            isRecording = true
        }.onFailure {
            Toast.makeText(context, it.message ?: "Mic error", Toast.LENGTH_SHORT).show()
        }
    }

    fun stopRec() {
        runCatching { recorder?.stop() }
        runCatching { recorder?.release() }
        recorder = null
        isRecording = false
    }

    ModalBottomSheet(
        onDismissRequest = {
            if (isRecording) stopRec()
            onDismiss()
        },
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
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = "Voice Memo",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = String.format(Locale.US, "%02d:%02d", elapsedSec / 60, elapsedSec % 60),
                style = MaterialTheme.typography.displaySmall,
                fontFamily = FontFamily.Monospace
            )

            Surface(
                shape = CircleShape,
                color = if (isRecording) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                onClick = { if (isRecording) stopRec() else startRec() },
                modifier = Modifier.size(68.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (isRecording) Icons.Outlined.Close else Icons.Outlined.Audiotrack,
                        contentDescription = if (isRecording) "Stop" else "Record",
                        tint = if (isRecording) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(28.dp)
                    )
                }
            }

            EmreTextField(
                value = memoTitle,
                onValueChange = { memoTitle = it },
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

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                EmrePowerPillButton(
                    text = "Cancel",
                    onClick = {
                        if (isRecording) stopRec()
                        recordedFile?.delete()
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f)
                )
                EmrePowerPillButton(
                    text = "Upload",
                    primary = true,
                    enabled = recordedFile != null && !isRecording,
                    onClick = {
                        if (isRecording) stopRec()
                        val f = recordedFile
                        if (f != null && f.exists() && f.length() > 0L) {
                            val clean = memoTitle.trim().ifBlank { "VoiceMemo" }
                            val finalName = if (clean.endsWith(".m4a", true)) clean else "$clean.m4a"
                            onUploadVoiceMemo(f, finalName, encrypt)
                        }
                    },
                    modifier = Modifier.weight(1.3f)
                )
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}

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

// ============================================================================
// 18. Floating Folder Audio Queue Mini-Player Bar
// ============================================================================
@Composable
internal fun TelegramFolderAudioQueueBar(
    queue: List<TelegramDriveItem.File>,
    repository: TelegramDriveRepository,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (queue.isEmpty()) return
    val context = LocalContext.current
    var currentIndex by remember(queue) { mutableIntStateOf(0) }
    var isPlaying by remember { mutableStateOf(false) }
    var isLoading by remember { mutableStateOf(false) }
    var player by remember { mutableStateOf<MediaPlayer?>(null) }

    val track = queue.getOrNull(currentIndex) ?: return

    fun releasePlayer() {
        runCatching { player?.stop() }
        runCatching { player?.release() }
        player = null
        isPlaying = false
    }

    LaunchedEffect(track.id, currentIndex) {
        releasePlayer()
        isLoading = true
        val local = track.localPath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
        val dataSource = local?.absolutePath ?: repository.registerLazyStreamUrl(track)
        if (dataSource.isNullOrBlank()) {
            isLoading = false
            Toast.makeText(context, "Stream unavailable", Toast.LENGTH_SHORT).show()
            return@LaunchedEffect
        }
        runCatching {
            val mp = MediaPlayer().apply {
                setDataSource(dataSource)
                setOnPreparedListener {
                    isLoading = false
                    start()
                    isPlaying = true
                }
                setOnCompletionListener {
                    isPlaying = false
                    if (currentIndex + 1 < queue.size) {
                        currentIndex++
                    }
                }
                setOnErrorListener { _, _, _ ->
                    isLoading = false
                    isPlaying = false
                    true
                }
                prepareAsync()
            }
            player = mp
        }.onFailure {
            isLoading = false
            Toast.makeText(context, it.message ?: "Playback error", Toast.LENGTH_SHORT).show()
        }
    }

    DisposableEffect(Unit) {
        onDispose { releasePlayer() }
    }

    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 4.dp,
        shadowElevation = 8.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .height(54.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(Icons.Outlined.Audiotrack, contentDescription = null, modifier = Modifier.size(18.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track.name,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                )
                Text(
                    text = "${currentIndex + 1} / ${queue.size}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(
                onClick = { if (currentIndex > 0) currentIndex-- },
                enabled = currentIndex > 0,
                modifier = Modifier.size(32.dp)
            ) { Icon(Icons.Outlined.KeyboardArrowLeft, contentDescription = "Previous", modifier = Modifier.size(20.dp)) }

            if (isLoading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp
                )
            } else {
                IconButton(
                    onClick = {
                        val mp = player ?: return@IconButton
                        if (isPlaying) {
                            runCatching { mp.pause() }
                            isPlaying = false
                        } else {
                            runCatching { mp.start() }
                            isPlaying = true
                        }
                    },
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                        contentDescription = if (isPlaying) "Pause" else "Play",
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            IconButton(
                onClick = { if (currentIndex + 1 < queue.size) currentIndex++ },
                enabled = currentIndex + 1 < queue.size,
                modifier = Modifier.size(32.dp)
            ) { Icon(Icons.Outlined.KeyboardArrowRight, contentDescription = "Next", modifier = Modifier.size(20.dp)) }

            IconButton(
                onClick = {
                    releasePlayer()
                    onClose()
                },
                modifier = Modifier.size(30.dp)
            ) { Icon(Icons.Outlined.Close, contentDescription = "Close", modifier = Modifier.size(18.dp)) }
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
