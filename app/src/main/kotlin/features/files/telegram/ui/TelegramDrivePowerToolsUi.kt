package com.amresalehin.emre.files.telegram

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import android.os.Environment
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Audiotrack
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Send
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.KeyboardArrowLeft
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import com.amresalehin.emre.files.converter.ConvertFormat
import com.amresalehin.emre.files.converter.FileConverterEngine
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
        icon = { Icon(Icons.Outlined.Share, contentDescription = null) },
        title = { Text("Fetch URL to Cloud") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Downloads a direct file link and uploads it straight to the current Telegram folder.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("https://...") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = customName,
                    onValueChange = { customName = it },
                    label = { Text("File name (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Encrypt on upload", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = encrypt, onCheckedChange = { encrypt = it })
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (url.trim().isNotBlank()) {
                        onFetch(url.trim(), customName.trim().ifBlank { null }, encrypt)
                    }
                },
                enabled = url.trim().startsWith("http://", true) || url.trim().startsWith("https://", true),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface
                )
            ) { Text("Fetch & Upload") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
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
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Outlined.Close, contentDescription = "Close")
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "New Cloud Note",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        val words = content.trim().split(Regex("\\s+")).count { it.isNotBlank() }
                        Text(
                            text = "$words words · ${if (asMarkdown) ".md" else ".txt"}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Button(
                        onClick = {
                            val finalTitle = title.trim().ifBlank {
                                "Note_${SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())}"
                            }
                            onSave(finalTitle, content, asMarkdown, encrypt)
                        },
                        enabled = content.isNotBlank() || title.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.inverseSurface,
                            contentColor = MaterialTheme.colorScheme.inverseOnSurface
                        ),
                        shape = RoundedCornerShape(12.dp)
                    ) { Text("Save to Cloud") }
                }

                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Note title") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    listOf(true to "Markdown (.md)", false to "Plain Text (.txt)").forEach { (isMd, label) ->
                        val active = asMarkdown == isMd
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (active) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                            onClick = { asMarkdown = isMd }
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (active) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                            )
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    Icon(Icons.Outlined.Lock, contentDescription = null, modifier = Modifier.size(16.dp))
                    Switch(checked = encrypt, onCheckedChange = { encrypt = it })
                }

                OutlinedTextField(
                    value = content,
                    onValueChange = { content = it },
                    label = { Text("Write note or paste content...") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                )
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
            Toast.makeText(context, "Could not start microphone: ${it.message}", Toast.LENGTH_SHORT).show()
        }
    }

    fun stopRec() {
        runCatching { recorder?.stop() }
        runCatching { recorder?.release() }
        recorder = null
        isRecording = false
    }

    ModalBottomSheet(onDismissRequest = {
        if (isRecording) stopRec()
        onDismiss()
    }) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = "Voice Memo to Cloud",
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
                border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.onSurface),
                onClick = { if (isRecording) stopRec() else startRec() },
                modifier = Modifier.size(68.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (isRecording) Icons.Outlined.Close else Icons.Outlined.Audiotrack,
                        contentDescription = if (isRecording) "Stop" else "Record",
                        tint = if (isRecording) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(30.dp)
                    )
                }
            }

            OutlinedTextField(
                value = memoTitle,
                onValueChange = { memoTitle = it },
                label = { Text("Recording name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Encrypt voice memo", style = MaterialTheme.typography.bodyMedium)
                Switch(checked = encrypt, onCheckedChange = { encrypt = it })
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                TextButton(
                    onClick = {
                        if (isRecording) stopRec()
                        recordedFile?.delete()
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f)
                ) { Text("Cancel") }

                Button(
                    onClick = {
                        if (isRecording) stopRec()
                        val f = recordedFile
                        if (f != null && f.exists() && f.length() > 0L) {
                            val clean = memoTitle.trim().ifBlank { "VoiceMemo" }
                            val finalName = if (clean.endsWith(".m4a", true)) clean else "$clean.m4a"
                            onUploadVoiceMemo(f, finalName, encrypt)
                        }
                    },
                    enabled = recordedFile != null && !isRecording,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.inverseSurface,
                        contentColor = MaterialTheme.colorScheme.inverseOnSurface
                    ),
                    modifier = Modifier.weight(1.3f)
                ) { Text("Upload Memo") }
            }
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
        icon = { Icon(Icons.Outlined.Archive, contentDescription = null) },
        title = { Text("Create Cloud ZIP") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Packs $selectedCount selected file${if (selectedCount == 1) "" else "s"} into a ZIP archive and uploads it to this folder.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Archive name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Encrypt archive", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = encrypt, onCheckedChange = { encrypt = it })
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onBuildZip(name.trim().ifBlank { "archive.zip" }, encrypt) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface
                )
            ) { Text("Build & Upload") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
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
                onFailure = { error = it.message ?: "Failed to read archive" }
            )
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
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
                    Text(
                        text = if (loading) "Inspecting archive..." else "${entries.size} entries",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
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
                    text = error ?: "Failed to read archive",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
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
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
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
                                        Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = "Extract to Downloads", modifier = Modifier.size(18.dp))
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
                                                    onSuccess = { out -> "Extracted & uploaded ${out.name}" },
                                                    onFailure = { err -> err.message ?: "Extract failed" }
                                                )
                                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                            }
                                        },
                                        modifier = Modifier.size(34.dp)
                                    ) {
                                        Icon(Icons.Outlined.KeyboardArrowUp, contentDescription = "Extract to Cloud", modifier = Modifier.size(18.dp))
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
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Outlined.Share, contentDescription = null)
                Text(
                    text = "LAN Stream & QR Share",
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
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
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
            Text(
                text = "Open on any device on the same Wi-Fi network. Supports Range seeking.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f)
                ) { Text("Keep Running") }
                Button(
                    onClick = {
                        onStop()
                        onDismiss()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.inverseSurface,
                        contentColor = MaterialTheme.colorScheme.inverseOnSurface
                    ),
                    modifier = Modifier.weight(1f)
                ) { Text("Stop Sharing") }
            }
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
        icon = { Icon(Icons.Outlined.Edit, contentDescription = null) },
        title = { Text("Edit Captions & #Tags (${files.size})") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = appendInput,
                    onValueChange = { appendInput = it },
                    label = { Text("Add #tags (space or comma separated)") },
                    placeholder = { Text("#work #invoice") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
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
                    Text("Set caption text", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = shouldReplaceCaption, onCheckedChange = { shouldReplaceCaption = it })
                }
                if (shouldReplaceCaption) {
                    OutlinedTextField(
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
            Button(
                onClick = {
                    val add = appendInput.split(Regex("[\\s,]+")).filter { it.isNotBlank() }
                    val rem = removeInput.split(Regex("[\\s,]+")).filter { it.isNotBlank() }
                    onApply(add, rem, if (shouldReplaceCaption) replaceCaption else null)
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface
                )
            ) { Text("Apply") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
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
        icon = { Icon(Icons.Outlined.Edit, contentDescription = null) },
        title = { Text("Batch Rename (${files.size})") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = prefix,
                        onValueChange = { prefix = it },
                        label = { Text("Prefix") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = suffix,
                        onValueChange = { suffix = it },
                        label = { Text("Suffix") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = findText,
                        onValueChange = { findText = it },
                        label = { Text("Find") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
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
                    Text("Sequential numbering (01, 02...)", style = MaterialTheme.typography.bodySmall)
                    Switch(checked = addNumbering, onCheckedChange = { addNumbering = it })
                }
                if (preview.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "Preview",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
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
            Button(
                onClick = { onApply(rule) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface
                )
            ) { Text("Rename All") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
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
        icon = { Icon(Icons.Outlined.DeleteSweep, contentDescription = null) },
        title = { Text("Smart Duplicate Cleanup") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "${victims.size} duplicate file${if (victims.size == 1) "" else "s"} (${TelegramDriveFileUtils.formatSize(reclaimBytes)}) will be moved to Telegram Trash (restorable anytime).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                listOf(
                    TelegramDuplicateKeepMode.KEEP_NEWEST to "Keep Newest Copy",
                    TelegramDuplicateKeepMode.KEEP_LARGEST to "Keep Largest Copy"
                ).forEach { (m, label) ->
                    val active = mode == m
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (active) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                        onClick = { mode = m },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (active) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onCleanup(mode) },
                enabled = victims.isNotEmpty(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface
                )
            ) { Text("Move ${victims.size} to Trash") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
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
        icon = { Icon(Icons.Outlined.AutoAwesome, contentDescription = null) },
        title = { Text("Save Smart Filter") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Pins this search & filter query to your Telegram Drive Home Dashboard.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Filter name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("Query (e.g. #receipt ext:pdf size:>1mb)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (name.trim().isNotBlank()) onSave(name.trim(), query.trim(), initialFilter)
                },
                enabled = name.trim().isNotBlank(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface
                )
            ) { Text("Pin to Home") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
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
        icon = { Icon(Icons.Outlined.Image, contentDescription = null) },
        title = { Text("Folder Cover & Note") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("Folder description / note") },
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )
                if (candidateImages.isNotEmpty()) {
                    Text(
                        text = "Pick Cover Image",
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
                                shape = RoundedCornerShape(10.dp),
                                color = if (selectedCoverPath == null) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerLow,
                                onClick = {
                                    selectedCoverId = null
                                    selectedCoverPath = null
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "No cover image",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (selectedCoverPath == null) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                )
                            }
                        }
                        items(candidateImages.take(20), key = { it.id }) { img ->
                            val active = selectedCoverId == img.id || (selectedCoverId == null && selectedCoverPath != null && selectedCoverPath == img.thumbnailPath)
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (active) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerLow,
                                onClick = {
                                    selectedCoverId = img.id
                                    selectedCoverPath = img.thumbnailPath ?: img.localPath
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = img.name,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (active) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    modifier = Modifier
                                        .padding(horizontal = 12.dp, vertical = 8.dp)
                                        .basicMarquee(iterations = Int.MAX_VALUE)
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(selectedCoverId, selectedCoverPath, note.trim().ifBlank { null }) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface
                )
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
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
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var info by remember(file.id) { mutableStateOf<TelegramFileDetailedInfo?>(null) }

    LaunchedEffect(file.id) {
        repository.inspectCloudFileDetails(file) { details -> info = details }
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Outlined.Info, contentDescription = null)
                Text(
                    text = "File Inspector",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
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
                        add("File Name" to d.fileName)
                        add("Size" to TelegramDriveFileUtils.formatSize(d.sizeBytes))
                        add("MIME Type" to d.mimeType)
                        if (d.width != null && d.height != null) add("Resolution" to "${d.width} × ${d.height}")
                        if (d.durationMs != null) add("Duration" to TelegramDriveFileUtils.formatDurationCompact(d.durationMs))
                        if (d.bitrateBps != null) add("Bitrate" to "${d.bitrateBps / 1000} kbps")
                        if (!d.cameraModel.isNullOrBlank()) add("Camera" to d.cameraModel)
                        if (!d.dateTaken.isNullOrBlank()) add("Date Taken" to d.dateTaken)
                        if (!d.gpsLatLon.isNullOrBlank()) add("GPS" to d.gpsLatLon)
                        if (d.caption.isNotBlank()) add("Caption" to d.caption)
                        if (d.tags.isNotEmpty()) add("Tags" to d.tags.joinToString(" "))
                        if (!d.sha256.isNullOrBlank()) add("SHA-256" to d.sha256)
                        if (!d.messageLink.isNullOrBlank()) add("Telegram Link" to d.messageLink)
                    }
                    items(rows) { (label, value) ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            onClick = { copyToClipboard(context, label, value) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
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
                                        fontFamily = if (label == "SHA-256" || label == "Telegram Link") FontFamily.Monospace else FontFamily.Default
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

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Pull from Rclone to Telegram",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )

            if (remotes.isEmpty() && !loading) {
                Text(
                    text = "No Rclone remotes configured yet. Add a remote in Emre File Explorer first.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    remotes.take(4).forEach { r ->
                        val active = selectedRemote == r
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (active) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerLow,
                            onClick = {
                                selectedRemote = r
                                currentPath = ""
                                loadEntries(r, "")
                            }
                        ) {
                            Text(
                                text = r,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (active) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }
                }

                if (currentPath.isNotBlank()) {
                    TextButton(onClick = {
                        val parent = currentPath.substringBeforeLast('/', "")
                        currentPath = parent
                        selectedRemote?.let { loadEntries(it, parent) }
                    }) { Text("← Up ($currentPath)") }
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
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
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
                    Text("Encrypt pulled files", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = encrypt, onCheckedChange = { encrypt = it })
                }

                Button(
                    onClick = {
                        val r = selectedRemote ?: return@Button
                        if (selectedEntries.isNotEmpty()) {
                            onPullFiles(r, currentPath, selectedEntries.toList(), encrypt)
                        }
                    },
                    enabled = selectedEntries.isNotEmpty() && selectedRemote != null,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.inverseSurface,
                        contentColor = MaterialTheme.colorScheme.inverseOnSurface
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Pull ${selectedEntries.size} File${if (selectedEntries.size == 1) "" else "s"} to Telegram") }
            }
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
        icon = { Icon(Icons.Outlined.Send, contentDescription = null) },
        title = { Text("Send $selectedCount File${if (selectedCount == 1) "" else "s"}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (otherAccounts.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(false to "Forward to Chat", true to "Copy to Account").forEach { (isAcc, label) ->
                            val active = showAccountsTab == isAcc
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (active) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerLow,
                                onClick = { showAccountsTab = isAcc },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (active) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                                )
                            }
                        }
                    }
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
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                onClick = { onCopyToAccount(acc) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                                    Text(acc.displayName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                    Text((acc.phoneNumber ?: "").ifBlank { acc.username ?: acc.id }, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    } else {
                        items(chats.filterNot { it.isHidden }, key = { it.chatId }) { chat ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                onClick = { onForwardToChat(chat) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                                    Text(chat.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                                    Text(chat.typeLabel, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } }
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
    var syncingId by remember { mutableStateOf<String?>(null) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Watched Local Folders",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = "Automatically deduplicates by quick-hash and syncs new files from local folders to Telegram Drive.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = newPath,
                    onValueChange = { newPath = it },
                    label = { Text("Local folder path") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                Button(
                    onClick = {
                        val trimmed = newPath.trim()
                        if (trimmed.isNotBlank()) {
                            val label = File(trimmed).name.ifBlank { trimmed }
                            repository.saveWatchedFolderRule(
                                TelegramWatchedFolderRule(
                                    id = "wf_${System.currentTimeMillis()}",
                                    localPath = trimmed,
                                    targetFolderLabel = label,
                                    encryptOnUpload = encrypt
                                )
                            )
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.inverseSurface,
                        contentColor = MaterialTheme.colorScheme.inverseOnSurface
                    )
                ) { Text("Add") }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Encrypt newly watched folder", style = MaterialTheme.typography.bodySmall)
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
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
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
                                Text(rule.targetFolderLabel, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                Text(
                                    text = rule.localPath,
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
                                        repository.syncWatchedFolderRule(rule.id) { up, skip ->
                                            syncingId = null
                                            Toast.makeText(context, "Synced: $up uploaded, $skip skipped", Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                    modifier = Modifier.size(32.dp)
                                ) { Icon(Icons.Outlined.Refresh, contentDescription = "Sync now", modifier = Modifier.size(18.dp)) }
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

    ModalBottomSheet(onDismissRequest = onDismiss) {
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
                Text(busyLabel ?: "", style = MaterialTheme.typography.labelSmall)
            }

            if (isPdf) {
                Button(
                    onClick = {
                        busyLabel = "Running OCR on ${file.name}..."
                        repository.extractOcrFromCloudFile(
                            file = file,
                            uploadTxtBack = true
                        ) { res ->
                            busyLabel = null
                            res.fold(
                                onSuccess = {
                                    Toast.makeText(context, "OCR text extracted & uploaded", Toast.LENGTH_SHORT).show()
                                    onDismiss()
                                },
                                onFailure = { err ->
                                    Toast.makeText(context, err.message ?: "OCR failed", Toast.LENGTH_SHORT).show()
                                }
                            )
                        }
                    },
                    enabled = busyLabel == null,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.inverseSurface,
                        contentColor = MaterialTheme.colorScheme.inverseOnSurface
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Extract Searchable OCR Text (.txt → Cloud)") }
            }

            if (formats.isEmpty()) {
                Text(
                    text = "No direct format conversions available for .$ext",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Text("Convert to Format (uploads back to folder)", style = MaterialTheme.typography.labelMedium)
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(formats, key = { it.name }) { fmt: ConvertFormat ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                            onClick = {
                                if (busyLabel == null) {
                                    busyLabel = "Converting to ${fmt.label}..."
                                    repository.convertCloudFile(
                                        file = file,
                                        targetFormat = fmt,
                                        uploadBackToFolder = true
                                    ) { res ->
                                        busyLabel = null
                                        res.fold(
                                            onSuccess = { outputs ->
                                                Toast.makeText(context, "Converted & uploaded ${outputs.size} file(s)", Toast.LENGTH_SHORT).show()
                                                onDismiss()
                                            },
                                            onFailure = { err ->
                                                Toast.makeText(context, err.message ?: "Conversion failed", Toast.LENGTH_SHORT).show()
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

    ModalBottomSheet(onDismissRequest = onDismiss) {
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
                        text = "Telegram Trash (${trashItems.size})",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                if (trashItems.isNotEmpty()) {
                    TextButton(onClick = {
                        repository.emptyTrash { count ->
                            Toast.makeText(context, "Permanently deleted $count item(s)", Toast.LENGTH_SHORT).show()
                        }
                    }) { Text("Empty Trash") }
                }
            }

            if (trashItems.isEmpty()) {
                Text(
                    text = "Trash is empty. Moved files stay restorable to their original virtual folder.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 18.dp)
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
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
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
        icon = { Icon(Icons.Outlined.Folder, contentDescription = null) },
        title = { Text("Add Virtual Shortcut (${files.size})") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Shows these file(s) inside another virtual folder with zero extra Telegram uploads.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (folders.isEmpty()) {
                    Text("Create a virtual folder first.", style = MaterialTheme.typography.bodySmall)
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 220.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(folders.filter { it.virtualId != null }, key = { it.virtualId!! }) { folder ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                onClick = { onPickFolder(folder.virtualId!!) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(Icons.Outlined.Folder, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Text(folder.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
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
            Toast.makeText(context, "Unable to stream ${track.name}", Toast.LENGTH_SHORT).show()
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
            Toast.makeText(context, "Playback error: ${it.message}", Toast.LENGTH_SHORT).show()
        }
    }

    DisposableEffect(Unit) {
        onDispose { releasePlayer() }
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.inverseSurface,
        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
        shadowElevation = 6.dp,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 6.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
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
                    text = "Track ${currentIndex + 1} of ${queue.size}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.inverseOnSurface.copy(alpha = 0.72f)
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
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.inverseOnSurface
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
            ) { Icon(Icons.Outlined.Close, contentDescription = "Close queue", modifier = Modifier.size(18.dp)) }
        }
    }
}
