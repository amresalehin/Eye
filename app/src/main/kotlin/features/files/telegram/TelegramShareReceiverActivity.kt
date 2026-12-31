package com.amresalehin.emre.files.telegram

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.amresalehin.emre.core.ui.EmreTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * Emre Style translucent Android Share-Sheet target ("Save to Telegram Drive") accepting:
 * - Single or multiple shared files (`ACTION_SEND` / `ACTION_SEND_MULTIPLE`)
 * - Shared HTTP/HTTPS URLs (`EXTRA_TEXT` → direct cloud fetch into chosen folder)
 * - Shared plain text / snippets (`EXTRA_TEXT` → instant `.md` note into chosen folder)
 *
 * Lets the user pick the target Virtual Folder, Upload Mode (Original vs. Media),
 * and Encrypt on Upload toggle before queueing.
 */
class TelegramShareReceiverActivity : ComponentActivity() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var pendingClipboardDrop = false
    private var clipboardDropHandled = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (intent?.action == TelegramClipboardDrop.ACTION_CLIPBOARD_DROP) {
            pendingClipboardDrop = true
            return
        }

        val uris = extractSharedUris(intent)
        val sharedText = intent?.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
        val sharedSubject = intent?.getStringExtra(Intent.EXTRA_SUBJECT)?.trim().orEmpty()

        if (uris.isEmpty() && sharedText.isBlank()) {
            Toast.makeText(this, "Nothing found to save to Telegram Drive", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        val isUrlShare = uris.isEmpty() && (
            sharedText.startsWith("http://", ignoreCase = true) ||
                sharedText.startsWith("https://", ignoreCase = true)
            ) && !sharedText.contains('\n') && !sharedText.contains(' ')

        val appContext = applicationContext
        val graph = TelegramDriveGraph.get(appContext)
        val repo = graph.driveRepository

        setContent {
            EmreTheme {
                TelegramShareFolderPickerOverlay(
                    repository = repo,
                    urisCount = uris.size,
                    sharedText = sharedText,
                    sharedSubject = sharedSubject,
                    isUrlShare = isUrlShare,
                    onCancel = { finish() },
                    onConfirm = { selectedFolderId, uploadMode, encryptOnUpload ->
                        val destChatId = repo.backupDestinationChatId.value.takeIf { it != 0L }
                        when {
                            uris.isNotEmpty() -> {
                                scope.launch {
                                    var queued = 0
                                    uris.forEach { uri ->
                                        val staged = stageUriToScopedCache(uri)
                                        if (staged != null) {
                                            val (file, displayName) = staged
                                            repo.uploadFile(
                                                filePath = file.absolutePath,
                                                originalFileName = displayName,
                                                chatId = destChatId,
                                                virtualFolderId = selectedFolderId,
                                                deleteSourceAfter = true,
                                                uploadMode = uploadMode,
                                                encryptOnUpload = encryptOnUpload
                                            )
                                            queued++
                                        }
                                    }
                                    withContext(Dispatchers.Main) {
                                        val msg = when {
                                            queued == 0 -> "Could not read shared file(s) for Telegram Drive"
                                            queued == 1 -> "Queued 1 file for Telegram Drive"
                                            else -> "Queued $queued files for Telegram Drive"
                                        }
                                        Toast.makeText(appContext, msg, Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                            isUrlShare -> {
                                Toast.makeText(appContext, "Fetching URL to Telegram Drive...", Toast.LENGTH_SHORT).show()
                                repo.uploadFromUrl(
                                    url = sharedText,
                                    chatId = destChatId,
                                    virtualFolderId = selectedFolderId ?: "0",
                                    encrypt = encryptOnUpload,
                                    uploadMode = uploadMode,
                                    onComplete = { res ->
                                        val msg = res.fold(
                                            onSuccess = { name -> "Queued $name to Telegram Drive" },
                                            onFailure = { err -> err.message ?: "URL fetch failed" }
                                        )
                                        Toast.makeText(appContext, msg, Toast.LENGTH_SHORT).show()
                                    }
                                )
                            }
                            else -> {
                                val noteTitle = sharedSubject.ifBlank {
                                    "Shared Note ${System.currentTimeMillis() / 1000}"
                                }
                                repo.createTextNote(
                                    title = noteTitle,
                                    content = sharedText,
                                    isMarkdown = true,
                                    chatId = destChatId,
                                    virtualFolderId = selectedFolderId ?: "0",
                                    encrypt = encryptOnUpload,
                                    onComplete = { res ->
                                        val msg = res.fold(
                                            onSuccess = { name -> "Saved $name to Telegram Drive" },
                                            onFailure = { err -> err.message ?: "Note save failed" }
                                        )
                                        Toast.makeText(appContext, msg, Toast.LENGTH_SHORT).show()
                                    }
                                )
                            }
                        }
                        finish()
                    }
                )
            }
        }
    }


    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && pendingClipboardDrop && !clipboardDropHandled) {
            clipboardDropHandled = true
            val appContext = applicationContext
            val repo = TelegramDriveGraph.get(appContext).driveRepository
            TelegramClipboardDrop.executeDrop(
                context = this,
                repository = repo,
                scope = scope
            ) { _, message ->
                Toast.makeText(appContext, message, Toast.LENGTH_SHORT).show()
                finish()
            }
        }
    }

    private fun extractSharedUris(intent: Intent?): List<Uri> {
        if (intent == null) return emptyList()
        return when (intent.action) {
            Intent.ACTION_SEND -> {
                val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                listOfNotNull(uri)
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val list = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
                }
                list.orEmpty().filterNotNull()
            }
            else -> emptyList()
        }
    }

    private fun stageUriToScopedCache(uri: Uri): Pair<File, String>? {
        return runCatching {
            var displayName = "shared_${System.currentTimeMillis()}"
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    c.getString(0)?.takeIf { it.isNotBlank() }?.let { displayName = it }
                }
            }
            val safeName = displayName.replace(Regex("[\\\\/:*?\"<>|]"), "_")
            val dest = File(
                TelegramDriveFileUtils.scopedStagingDir(applicationContext),
                "share_${System.nanoTime()}_$safeName"
            )
            contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(dest).use { out -> input.copyTo(out) }
            } ?: return null
            dest to displayName
        }.getOrNull()
    }
}

@Composable
private fun TelegramShareFolderPickerOverlay(
    repository: TelegramDriveRepository,
    urisCount: Int,
    sharedText: String,
    sharedSubject: String,
    isUrlShare: Boolean,
    onCancel: () -> Unit,
    onConfirm: (virtualFolderId: String?, uploadMode: TelegramUploadMode, encryptOnUpload: Boolean) -> Unit
) {
    val allItems by repository.observeItems(null, "0").collectAsState(initial = emptyList())
    val folders = remember(allItems) {
        allItems.filterIsInstance<TelegramDriveItem.Folder>()
            .filter { it.isVirtual && it.virtualId != null }
            .sortedBy { it.name.lowercase() }
    }
    val defaultMode by repository.uploadMode.collectAsState()
    var selectedFolderId by remember { mutableStateOf<String?>(null) }
    var uploadMode by remember(defaultMode) { mutableStateOf(defaultMode) }
    var encryptOnUpload by remember { mutableStateOf(false) }

    val subtitle = when {
        urisCount == 1 -> "1 file ready to upload"
        urisCount > 1 -> "$urisCount files ready to upload"
        isUrlShare -> sharedText
        else -> sharedSubject.ifBlank { sharedText.take(80) }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.52f))
            .clickable(onClick = onCancel),
        contentAlignment = Alignment.BottomCenter
    ) {
        Surface(
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 4.dp,
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = false) {}
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.size(38.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = when {
                                    isUrlShare -> Icons.Outlined.Share
                                    urisCount == 0 -> Icons.Outlined.Description
                                    else -> Icons.Outlined.Add
                                },
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Save to Telegram Drive",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                        )
                    }
                    IconButton(onClick = onCancel) {
                        Icon(Icons.Outlined.Close, contentDescription = "Close")
                    }
                }

                // Destination folder list
                Text(
                    text = "Destination Folder",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 210.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    item(key = "root_saved") {
                        ShareFolderRow(
                            title = "Saved Messages (Root)",
                            selected = selectedFolderId == null,
                            onClick = { selectedFolderId = null }
                        )
                    }
                    items(folders, key = { it.virtualId ?: it.name }) { folder ->
                        val vfId = folder.virtualId
                        ShareFolderRow(
                            title = folder.name,
                            selected = selectedFolderId == vfId,
                            onClick = { selectedFolderId = vfId }
                        )
                    }
                }

                // Upload Mode pills (when uploading files or URL)
                if (urisCount > 0 || isUrlShare) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        TelegramUploadMode.entries.forEach { mode ->
                            val active = uploadMode == mode
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (active) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                                onClick = { uploadMode = mode },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    text = if (mode == TelegramUploadMode.ORIGINAL) "Original Quality" else "Compressed Media",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (active) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                                )
                            }
                        }
                    }
                }

                // Encrypt on Upload toggle
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Lock,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Encrypt on Upload",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "AES-GCM encrypt before sending to Telegram",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = encryptOnUpload,
                            onCheckedChange = { encryptOnUpload = it }
                        )
                    }
                }

                Spacer(Modifier.height(2.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    TextButton(
                        onClick = onCancel,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Cancel")
                    }
                    Button(
                        onClick = { onConfirm(selectedFolderId, uploadMode, encryptOnUpload) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.inverseSurface,
                            contentColor = MaterialTheme.colorScheme.inverseOnSurface
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1.4f)
                    ) {
                        Text(
                            text = when {
                                isUrlShare -> "Fetch & Save"
                                urisCount == 0 -> "Save Note"
                                else -> "Upload"
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ShareFolderRow(
    title: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (selected) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
        ),
        onClick = onClick,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.Folder,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier
                    .weight(1f)
                    .basicMarquee(iterations = Int.MAX_VALUE)
            )
            if (selected) {
                Icon(
                    imageVector = Icons.Outlined.Check,
                    contentDescription = "Selected",
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}
