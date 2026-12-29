package com.amresalehin.emre.files.telegram

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * Translucent Android Share-Sheet target ("Save to Telegram Drive") accepting
 * single or multiple shared files (`ACTION_SEND` / `ACTION_SEND_MULTIPLE`) from any app.
 *
 * Keeps Emre's existing [com.amresalehin.emre.ShareReceiverActivity] Downloader/Gallery
 * share flow completely untouched.
 */
class TelegramShareReceiverActivity : ComponentActivity() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val uris = extractSharedUris(intent)
        if (uris.isEmpty()) {
            Toast.makeText(this, "No file found to upload to Telegram Drive", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        val appContext = applicationContext
        val graph = TelegramDriveGraph.get(appContext)
        val repo = graph.driveRepository
        val destChatId = repo.backupDestinationChatId.value.takeIf { it != 0L }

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
                        deleteSourceAfter = true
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

        finish()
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
