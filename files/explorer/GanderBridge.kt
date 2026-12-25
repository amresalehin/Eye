package com.amresalehin.emregallery.files.explorer

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.appcompat.app.AppCompatDelegate
import com.amresalehin.emregallery.LaunchState
import com.arjun.gander.FileKind
import com.arjun.gander.InternalViewer
import com.arjun.gander.MainActivity as GanderMainActivity
import com.arjun.gander.ViewerActivity
import java.io.File
import java.util.Locale

/**
 * Bridge between Emre Gallery's Files Explorer / viewers and the bundled offline Gander
 * document viewer module (`:gander`).
 */
object GanderBridge {

    private val GANDER_DOCUMENT_EXTENSIONS = setOf(
        // Word & prose
        "docx", "docm", "dotx",
        "doc", "dot", "odt", "ott", "fodt", "rtf",
        // Spreadsheets
        "xlsx", "xls", "xlsm", "xlsb", "xltx", "ods",
        // Presentations
        "pptx", "ppsx", "pptm", "potx",
        // Books
        "epub",
        // Rich web & markup documents
        "md", "markdown", "html", "htm",
        // 3D models & CAD drawings
        "stl", "dxf"
    )

    private val GANDER_DOCUMENT_MIMES = setOf(
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.template",
        "application/vnd.ms-word.document.macroenabled.12",
        "application/msword",
        "application/vnd.oasis.opendocument.text",
        "application/vnd.oasis.opendocument.text-template",
        "application/rtf",
        "text/rtf",
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "application/vnd.openxmlformats-officedocument.spreadsheetml.template",
        "application/vnd.ms-excel",
        "application/vnd.ms-excel.sheet.macroenabled.12",
        "application/vnd.ms-excel.sheet.binary.macroenabled.12",
        "application/vnd.oasis.opendocument.spreadsheet",
        "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "application/vnd.openxmlformats-officedocument.presentationml.slideshow",
        "application/vnd.openxmlformats-officedocument.presentationml.template",
        "application/vnd.ms-powerpoint.presentation.macroenabled.12",
        "application/epub+zip",
        "text/markdown",
        "text/x-markdown",
        "text/html",
        "application/xhtml+xml",
        "model/stl",
        "model/x.stl-binary",
        "model/x.stl-ascii",
        "application/sla",
        "application/vnd.ms-pki.stl",
        "image/vnd.dxf",
        "image/x-dxf",
        "application/dxf",
        "application/x-dxf"
    )

    /**
     * Returns true for rich document, spreadsheet, slide, book, 3D model, and CAD formats
     * that Emre Gallery routes directly to the bundled Gander viewer.
     */
    fun isGanderDocumentFormat(extension: String, mimeType: String): Boolean {
        val ext = extension.trim().lowercase(Locale.ROOT)
        val mime = mimeType.trim().lowercase(Locale.ROOT)
        return ext in GANDER_DOCUMENT_EXTENSIONS || mime in GANDER_DOCUMENT_MIMES
    }

    /**
     * Returns true when Gander has a built-in surface for [entry] (including PDFs, Office docs,
     * EPUB, STL, DXF, Markdown, HTML, code/text, ZIP, images, video, and audio).
     */
    fun canOpenWithGander(entry: FileEntry): Boolean {
        if (entry.isDirectory) return false
        if (entry.name.lowercase(Locale.ROOT).endsWith(FileExplorerToolsEngine.ENCRYPTED_EXTENSION)) {
            return false
        }
        val ext = entry.extension
            .ifBlank { if (entry.name.contains('.')) entry.name.substringAfterLast('.') else "" }
            .lowercase(Locale.ROOT)
        val mime = entry.mimeType.ifBlank { FileExplorerHardening.resolveRichMimeType(ext.ifBlank { entry.name }) }
        return FileKind.detect(ext, mime) != FileKind.UNSUPPORTED
    }

    /**
     * Resolves a local or SAF-mounted [FileEntry] to a readable [Uri] for the embedded
     * Compose document viewer (`GanderDocumentController`).
     */
    fun resolveDocumentUri(context: Context, entry: FileEntry): Uri? {
        if (entry.isDirectory) return null
        if (SafStorageBridge.isSafPath(entry.path)) {
            val (treeUriStr, docId) = SafStorageBridge.decodeSafPath(entry.path) ?: return null
            return runCatching {
                DocumentsContract.buildDocumentUriUsingTree(Uri.parse(treeUriStr), docId)
            }.getOrNull()
        }
        val file = File(entry.path)
        if (!file.exists() || !file.isFile) return null
        return FileExplorerHardening.safeGetShareableUri(context, file) ?: Uri.fromFile(file)
    }

    /**
     * Opens a local or SAF-mounted [FileEntry] inside Gander's bundled [InternalViewer].
     */
    fun openFile(context: Context, entry: FileEntry): Boolean {
        if (entry.isDirectory) return false
        syncNightMode(context)

        if (SafStorageBridge.isSafPath(entry.path)) {
            return openSafEntry(context, entry)
        }

        val file = File(entry.path)
        if (!file.exists() || !file.isFile) return false

        val ext = entry.extension
            .ifBlank { if (entry.name.contains('.')) entry.name.substringAfterLast('.') else "" }
            .lowercase(Locale.ROOT)
        val mime = entry.mimeType
            .takeIf { it.isNotBlank() && it != "*/*" && it != "application/octet-stream" }
            ?: FileExplorerHardening.resolveRichMimeType(ext.ifBlank { entry.name })

        return runCatching {
            val contentUri = FileExplorerHardening.safeGetShareableUri(context, file)
            val intent = Intent(context, InternalViewer::class.java).apply {
                action = Intent.ACTION_VIEW
                if (contentUri != null) {
                    setDataAndType(contentUri, mime)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                } else {
                    putExtra(ViewerActivity.EXTRA_PATH, file.absolutePath)
                    type = mime
                }
                if (context !is Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    /**
     * Opens Gander's bundled standalone hub (recents, SAF folders, supported file types, and licences).
     */
    fun openGanderHome(context: Context): Boolean {
        syncNightMode(context)
        return runCatching {
            val intent = Intent(context, GanderMainActivity::class.java).apply {
                if (context !is Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    private fun openSafEntry(context: Context, entry: FileEntry): Boolean {
        val (treeUriStr, docId) = SafStorageBridge.decodeSafPath(entry.path) ?: return false
        val mime = entry.mimeType.ifBlank {
            val ext = entry.extension.ifBlank {
                if (entry.name.contains('.')) entry.name.substringAfterLast('.') else ""
            }
            FileExplorerHardening.resolveRichMimeType(ext.ifBlank { entry.name })
        }
        return runCatching {
            val docUri = DocumentsContract.buildDocumentUriUsingTree(Uri.parse(treeUriStr), docId)
            val intent = Intent(context, InternalViewer::class.java).apply {
                action = Intent.ACTION_VIEW
                setDataAndType(docUri, mime)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                if (context !is Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    /**
     * Keeps Gander's Material 3 DayNight theme aligned with Emre Gallery's saved theme preference.
     */
    private fun syncNightMode(context: Context) {
        runCatching {
            val savedTheme = context.applicationContext
                .getSharedPreferences(LaunchState.PREFS_NAME, Context.MODE_PRIVATE)
                .getString("theme", "system")
            val mode = when (savedTheme) {
                "dark" -> AppCompatDelegate.MODE_NIGHT_YES
                "light" -> AppCompatDelegate.MODE_NIGHT_NO
                else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            }
            if (AppCompatDelegate.getDefaultNightMode() != mode) {
                AppCompatDelegate.setDefaultNightMode(mode)
            }
        }
    }
}
