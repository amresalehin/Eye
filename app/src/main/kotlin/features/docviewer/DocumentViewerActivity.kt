package com.amresalehin.emre.docviewer

import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.amresalehin.emre.LaunchState
import com.amresalehin.emre.core.preferences.PreferencesRepository
import com.amresalehin.emre.core.ui.EmreTheme
import com.amresalehin.emre.core.ui.applyEmreWindowTheme
import com.amresalehin.emre.core.ui.resolveEmreDarkTheme
import com.amresalehin.emre.files.explorer.DocumentViewerContent
import com.amresalehin.emre.files.explorer.FileEntry
import com.amresalehin.emre.files.explorer.FileExplorerHardening
import kotlinx.coroutines.flow.catch
import java.util.Locale

/**
 * Native Jetpack Compose host for external `ACTION_VIEW` document intents,
 * rendering directly inside Emre's [DocumentViewerContent] with [EmreTheme].
 */
class DocumentViewerActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent?.data
        if (uri == null) {
            finish()
            return
        }

        val entry = buildEntryForUri(uri, intent?.type)
        enableEdgeToEdge()

        val preferences = PreferencesRepository.getInstance(applicationContext)
        val themeFlow = preferences.theme.catch { error ->
            Log.e("DocumentViewerActivity", "Unable to read saved theme; using system theme", error)
            emit("system")
        }
        val systemDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        applyEmreWindowTheme(
            window = window,
            darkTheme = resolveEmreDarkTheme(LaunchState.theme, systemDark)
        )

        setContent {
            val theme by themeFlow.collectAsStateWithLifecycle(initialValue = LaunchState.theme)
            LaunchedEffect(theme) {
                if (LaunchState.theme != theme) {
                    LaunchState.persistTheme(applicationContext, theme)
                }
            }
            EmreTheme(theme = theme, window = window) {
                DocumentViewerContent(
                    entry = entry,
                    directUri = uri,
                    onBack = { finish() },
                    onShare = { shareUri(uri, entry.mimeType, entry.name) },
                    onOpenExternal = { openExternalUri(uri, entry.mimeType) },
                    onShowMessage = { msg ->
                        Toast.makeText(this@DocumentViewerActivity, msg, Toast.LENGTH_SHORT).show()
                    }
                )
            }
        }
    }

    private fun buildEntryForUri(uri: Uri, intentMime: String?): FileEntry {
        var displayName = uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { null } ?: "Document"
        var sizeBytes = 0L
        runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIdx >= 0) {
                        c.getString(nameIdx)?.takeIf { it.isNotBlank() }?.let { displayName = it }
                    }
                    val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                    if (sizeIdx >= 0 && !c.isNull(sizeIdx)) {
                        sizeBytes = c.getLong(sizeIdx).coerceAtLeast(0L)
                    }
                }
            }
        }
        val ext = if (displayName.contains('.')) displayName.substringAfterLast('.').lowercase(Locale.ROOT) else ""
        val mime = intentMime
            ?.takeIf { it.isNotBlank() && it != "*/*" && it != "application/octet-stream" }
            ?: runCatching { contentResolver.getType(uri) }.getOrNull()
                ?.takeIf { it.isNotBlank() && it != "*/*" && it != "application/octet-stream" }
            ?: FileExplorerHardening.resolveRichMimeType(ext.ifBlank { displayName })
        return FileEntry(
            name = displayName,
            path = uri.toString(),
            isDirectory = false,
            sizeBytes = sizeBytes,
            lastModifiedMillis = System.currentTimeMillis(),
            extension = ext,
            mimeType = mime,
            isHidden = false
        )
    }

    private fun shareUri(uri: Uri, mime: String, name: String) {
        runCatching {
            val share = Intent(Intent.ACTION_SEND).apply {
                type = mime.ifBlank { "*/*" }
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, name)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(share, name))
        }.onFailure {
            Toast.makeText(this, "Unable to share this file", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openExternalUri(uri: Uri, mime: String) {
        runCatching {
            val open = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mime.ifBlank { "*/*" })
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(open, "Open with"))
        }.onFailure {
            Toast.makeText(this, "No app available to open this file", Toast.LENGTH_SHORT).show()
        }
    }
}
