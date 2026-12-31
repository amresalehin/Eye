package com.amresalehin.emre.files.telegram

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.webkit.MimeTypeMap
import androidx.annotation.RequiresApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

sealed class TelegramClipboardDropPayload {
    data class ImageUri(val uri: Uri, val mimeType: String) : TelegramClipboardDropPayload()
    data class Url(val url: String) : TelegramClipboardDropPayload()
    data class MarkdownText(val text: String) : TelegramClipboardDropPayload()
    data object Empty : TelegramClipboardDropPayload()
}

object TelegramClipboardDrop {

    const val ACTION_CLIPBOARD_DROP = "com.amresalehin.emre.files.telegram.ACTION_CLIPBOARD_DROP"

    fun classifyClipboardText(raw: String?): TelegramClipboardDropPayload {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return TelegramClipboardDropPayload.Empty
        if ((text.startsWith("http://", ignoreCase = true) || text.startsWith("https://", ignoreCase = true)) &&
            !text.contains('\n') &&
            !text.contains(' ')
        ) {
            return TelegramClipboardDropPayload.Url(text)
        }
        return TelegramClipboardDropPayload.MarkdownText(text)
    }

    fun inspectClipboard(context: Context): TelegramClipboardDropPayload {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            ?: return TelegramClipboardDropPayload.Empty
        val clip = runCatching { cm.primaryClip }.getOrNull() ?: return TelegramClipboardDropPayload.Empty
        if (clip.itemCount <= 0) return TelegramClipboardDropPayload.Empty

        val item = clip.getItemAt(0)
        val uri = item.uri
        if (uri != null) {
            val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull().orEmpty()
            if (mime.startsWith("image/") || mime.startsWith("video/") || mime.startsWith("application/") || mime.startsWith("audio/")) {
                return TelegramClipboardDropPayload.ImageUri(uri, mime.ifBlank { "application/octet-stream" })
            }
        }
        val text = runCatching { item.coerceToText(context)?.toString() }.getOrNull()
        return classifyClipboardText(text)
    }

    fun executeDrop(
        context: Context,
        repository: TelegramDriveRepository,
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
        onResult: (Boolean, String) -> Unit
    ) {
        val payload = inspectClipboard(context)
        val targetChatId = repository.clipboardDropChatId.value.takeIf { it != 0L }
        val targetVfId = repository.clipboardDropVirtualFolderId.value.takeIf { it.isNotBlank() && it != "0" }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())

        when (payload) {
            TelegramClipboardDropPayload.Empty -> {
                onResult(false, "Clipboard empty")
            }

            is TelegramClipboardDropPayload.MarkdownText -> {
                scope.launch {
                    val fileName = "Clip_$stamp.md"
                    val outDir = File(context.cacheDir, "tg_clipboard_drops").apply { mkdirs() }
                    val outFile = File(outDir, fileName)
                    val ok = runCatching {
                        outFile.writeText(payload.text, Charsets.UTF_8)
                        true
                    }.getOrDefault(false)
                    if (!ok) {
                        withContext(Dispatchers.Main) { onResult(false, "Clipboard save failed") }
                        return@launch
                    }
                    repository.uploadFile(
                        filePath = outFile.absolutePath,
                        originalFileName = fileName,
                        chatId = targetChatId,
                        virtualFolderId = targetVfId,
                        deleteSourceAfter = true,
                        onError = { msg -> scope.launch(Dispatchers.Main) { onResult(false, msg) } },
                        onComplete = { uploaded ->
                            scope.launch(Dispatchers.Main) {
                                onResult(uploaded, if (uploaded) "Dropped $fileName" else "Upload failed")
                            }
                        }
                    )
                }
            }

            is TelegramClipboardDropPayload.Url -> {
                scope.launch {
                    val outDir = File(context.cacheDir, "tg_clipboard_drops").apply { mkdirs() }
                    val fetched = TelegramDrivePowerTools.fetchUrlToTempFile(
                        context = context,
                        rawUrl = payload.url
                    )
                    if (fetched.isSuccess) {
                        val res = fetched.getOrThrow()
                        repository.uploadFile(
                            filePath = res.file.absolutePath,
                            originalFileName = res.displayName,
                            chatId = targetChatId,
                            virtualFolderId = targetVfId,
                            deleteSourceAfter = true,
                            onError = { msg -> scope.launch(Dispatchers.Main) { onResult(false, msg) } },
                            onComplete = { uploaded ->
                                scope.launch(Dispatchers.Main) {
                                    onResult(uploaded, if (uploaded) "Dropped ${res.displayName}" else "Upload failed")
                                }
                            }
                        )
                    } else {
                        val fileName = "Link_$stamp.md"
                        val fallbackFile = File(outDir, fileName)
                        fallbackFile.writeText("${payload.url}\n", Charsets.UTF_8)
                        repository.uploadFile(
                            filePath = fallbackFile.absolutePath,
                            originalFileName = fileName,
                            chatId = targetChatId,
                            virtualFolderId = targetVfId,
                            deleteSourceAfter = true,
                            onError = { msg -> scope.launch(Dispatchers.Main) { onResult(false, msg) } },
                            onComplete = { uploaded ->
                                scope.launch(Dispatchers.Main) {
                                    onResult(uploaded, if (uploaded) "Saved link" else "Upload failed")
                                }
                            }
                        )
                    }
                }
            }

            is TelegramClipboardDropPayload.ImageUri -> {
                scope.launch {
                    val ext = MimeTypeMap.getSingleton()
                        .getExtensionFromMimeType(payload.mimeType)
                        ?.takeIf { it.isNotBlank() } ?: "png"
                    val fileName = "Clip_$stamp.$ext"
                    val outDir = File(context.cacheDir, "tg_clipboard_drops").apply { mkdirs() }
                    val outFile = File(outDir, fileName)
                    val copied = runCatching {
                        context.contentResolver.openInputStream(payload.uri)?.use { input ->
                            FileOutputStream(outFile).use { output -> input.copyTo(output) }
                        }
                        outFile.exists() && outFile.length() > 0L
                    }.getOrDefault(false)
                    if (!copied) {
                        withContext(Dispatchers.Main) { onResult(false, "Cannot read clipboard item") }
                        return@launch
                    }
                    repository.uploadFile(
                        filePath = outFile.absolutePath,
                        originalFileName = fileName,
                        chatId = targetChatId,
                        virtualFolderId = targetVfId,
                        deleteSourceAfter = true,
                        onError = { msg -> scope.launch(Dispatchers.Main) { onResult(false, msg) } },
                        onComplete = { uploaded ->
                            scope.launch(Dispatchers.Main) {
                                onResult(uploaded, if (uploaded) "Dropped $fileName" else "Upload failed")
                            }
                        }
                    )
                }
            }
        }
    }
}

/**
 * Android Quick Settings Tile ("Clipboard Drop") that launches [TelegramShareReceiverActivity]
 * with [TelegramClipboardDrop.ACTION_CLIPBOARD_DROP] so foreground focus enables Android 10+
 * clipboard reading and immediate upload to the user's configured Telegram Drive drop folder.
 */
@RequiresApi(Build.VERSION_CODES.N)
class TelegramClipboardDropTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            label = "Clipboard Drop"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                subtitle = "Telegram Drive"
            }
            updateTile()
        }
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        super.onClick()
        val intent = Intent(this, TelegramShareReceiverActivity::class.java).apply {
            action = TelegramClipboardDrop.ACTION_CLIPBOARD_DROP
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pi = PendingIntent.getActivity(
                this,
                7741,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            startActivityAndCollapse(pi)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}
