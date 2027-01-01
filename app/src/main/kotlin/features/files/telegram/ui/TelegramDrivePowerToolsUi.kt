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

internal fun copyToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
    Toast.makeText(context, "Copied $label", Toast.LENGTH_SHORT).show()
}

// ============================================================================
// Emre Style Monochrome Primitives (Floating Top Bar + Pill Buttons)
// ============================================================================
@Composable
internal fun EmrePowerPillButton(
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
internal fun EmrePowerFloatingTopBar(
    title: String,
    subtitle: String? = null,
    onClose: () -> Unit,
    actionLabel: String? = null,
    actionEnabled: Boolean = true,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
            tonalElevation = 6.dp,
            shadowElevation = 8.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
            onClick = onClose,
            modifier = Modifier.size(44.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = "Close",
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
            tonalElevation = 6.dp,
            shadowElevation = 8.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
            modifier = Modifier
                .weight(1f, fill = false)
                .padding(horizontal = 10.dp)
        ) {
            Column(
                modifier = Modifier.padding(
                    horizontal = 16.dp,
                    vertical = if (subtitle.isNullOrBlank()) 10.dp else 6.dp
                ),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                    )
                }
            }
        }

        if (actionLabel != null && onAction != null) {
            EmrePowerPillButton(
                text = actionLabel,
                onClick = onAction,
                enabled = actionEnabled,
                primary = true
            )
        } else {
            Spacer(modifier = Modifier.size(44.dp))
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


