package com.amresalehin.emre.files.explorer

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.amresalehin.emre.docviewer.FileKind
import java.io.File
import java.util.Locale

/**
 * Format detection and URI resolution bridge between Emre's Files Explorer and
 * Emre's integrated offline document rendering engine.
 */
object DocumentViewerBridge {

    private val DOCUMENT_EXTENSIONS = setOf(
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

    private val DOCUMENT_MIMES = setOf(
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
     * routed directly to Emre's integrated offline document viewer.
     */
    fun isDocumentFormat(extension: String, mimeType: String): Boolean {
        val ext = extension.trim().lowercase(Locale.ROOT)
        val mime = mimeType.trim().lowercase(Locale.ROOT)
        return ext in DOCUMENT_EXTENSIONS || mime in DOCUMENT_MIMES
    }

    /**
     * Returns true when Emre's offline document viewer has a built-in renderer for [entry].
     */
    fun canOpenInDocumentViewer(entry: FileEntry): Boolean {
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
     * Resolves a local or SAF-mounted [FileEntry] to a readable [Uri] for [DocumentViewerController].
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
}
