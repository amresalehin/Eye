package com.amresalehin.emregallery.files.explorer

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import androidx.compose.runtime.Immutable
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

@Immutable
data class SafMountedRoot(
    val treeUri: String,
    val label: String,
    val addedAtMillis: Long
)

@Immutable
data class ElevatedStorageStatus(
    val hasAllFilesAccess: Boolean,
    val shizukuInstalled: Boolean,
    val rootBinaryDetected: Boolean,
    val mountedSafRootsCount: Int
)

/**
 * Storage Access Framework (SAF) bridge backed by Android's built-in [DocumentsContract]
 * (zero third-party dependencies). Enables mounting, browsing, creating, deleting, and
 * copying files on removable SD cards, USB OTG drives, and user-granted SAF document trees.
 */
object SafStorageBridge {
    private const val PREFS_NAME = "eye_saf_storage_prefs"
    private const val KEY_MOUNTED_ROOTS = "saf_mounted_roots"
    const val SAF_PATH_PREFIX = "saf::"

    fun isSafPath(path: String): Boolean = path.startsWith(SAF_PATH_PREFIX)

    fun encodeSafPath(treeUri: String, documentId: String): String =
        "$SAF_PATH_PREFIX$treeUri||$documentId"

    fun rootSafPath(root: SafMountedRoot): String? = runCatching {
        val treeDocId = DocumentsContract.getTreeDocumentId(Uri.parse(root.treeUri))
        encodeSafPath(root.treeUri, treeDocId)
    }.getOrNull()

    fun decodeSafPath(safPath: String): Pair<String, String>? {
        if (!isSafPath(safPath)) return null
        val payload = safPath.removePrefix(SAF_PATH_PREFIX)
        val sep = payload.indexOf("||")
        if (sep <= 0) return null
        return payload.substring(0, sep) to payload.substring(sep + 2)
    }

    fun buildOpenTreeIntent(initialUri: Uri? = null): Intent {
        return Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
            )
            if (initialUri != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                putExtra(DocumentsContract.EXTRA_INITIAL_URI, initialUri)
            }
        }
    }

    fun persistTreeUri(context: Context, treeUri: Uri): SafMountedRoot? {
        return runCatching {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            runCatching {
                context.contentResolver.takePersistableUriPermission(treeUri, flags)
            }
            val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val friendlyLabel = deriveFriendlyLabel(treeDocId)
            val root = SafMountedRoot(
                treeUri = treeUri.toString(),
                label = friendlyLabel,
                addedAtMillis = System.currentTimeMillis()
            )
            val existing = loadMountedRoots(context).filterNot { it.treeUri == root.treeUri }
            saveMountedRoots(context, existing + root)
            root
        }.getOrNull()
    }

    fun unmountTreeUri(context: Context, treeUriString: String) {
        val remaining = loadMountedRoots(context).filterNot { it.treeUri == treeUriString }
        saveMountedRoots(context, remaining)
        runCatching {
            val uri = Uri.parse(treeUriString)
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            context.contentResolver.releasePersistableUriPermission(uri, flags)
        }
    }

    fun loadMountedRoots(context: Context): List<SafMountedRoot> {
        val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = sp.getString(KEY_MOUNTED_ROOTS, null) ?: return emptyList()
        val persistedSet = context.contentResolver.persistedUriPermissions
            .map { it.uri.toString() }
            .toSet()
        return runCatching {
            val array = JSONArray(raw)
            buildList(array.length()) {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val uriStr = obj.optString("treeUri")
                    if (uriStr.isBlank()) continue
                    if (persistedSet.isNotEmpty() && uriStr !in persistedSet) continue
                    add(
                        SafMountedRoot(
                            treeUri = uriStr,
                            label = obj.optString("label", "External Storage (SAF)"),
                            addedAtMillis = obj.optLong("addedAtMillis", 0L)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun loadMountedVolumes(context: Context): List<StorageVolumeInfo> {
        return loadMountedRoots(context).mapNotNull { root ->
            runCatching {
                val treeUri = Uri.parse(root.treeUri)
                val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
                StorageVolumeInfo(
                    name = "${root.label} (SAF)",
                    rootPath = encodeSafPath(root.treeUri, treeDocId),
                    totalBytes = 0L,
                    freeBytes = 0L,
                    isRemovable = true,
                    safTreeUri = root.treeUri
                )
            }.getOrNull()
        }
    }

    fun listSafDirectory(
        context: Context,
        safPath: String,
        showHidden: Boolean,
        sortOrder: FileSortOrder
    ): List<FileEntry> {
        val (treeUriStr, docId) = decodeSafPath(safPath) ?: return emptyList()
        val treeUri = Uri.parse(treeUriStr)
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_FLAGS
        )
        val entries = mutableListOf<FileEntry>()
        runCatching {
            context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val sizeIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_SIZE)
                val modIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                val flagsIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_FLAGS)
                while (cursor.moveToNext()) {
                    val childId = cursor.getString(idIdx) ?: continue
                    val name = cursor.getString(nameIdx) ?: continue
                    if (!showHidden && name.startsWith(".")) continue
                    val rawMime = cursor.getString(mimeIdx) ?: "application/octet-stream"
                    val isDir = rawMime == DocumentsContract.Document.MIME_TYPE_DIR
                    val ext = if (isDir) "" else name.substringAfterLast('.', "").lowercase(Locale.ROOT)
                    val resolvedMime = if (isDir) "inode/directory" else {
                        if (rawMime == "application/octet-stream" && ext.isNotEmpty()) {
                            FileExplorerEngine.resolveMimeType(ext)
                        } else {
                            rawMime
                        }
                    }
                    val size = if (isDir) 0L else cursor.getLong(sizeIdx).coerceAtLeast(0L)
                    val lastMod = cursor.getLong(modIdx).coerceAtLeast(0L)
                    val flags = cursor.getInt(flagsIdx)
                    val canWrite = (flags and DocumentsContract.Document.FLAG_SUPPORTS_WRITE) != 0 ||
                        (flags and DocumentsContract.Document.FLAG_DIR_SUPPORTS_CREATE) != 0
                    entries.add(
                        FileEntry(
                            path = encodeSafPath(treeUriStr, childId),
                            name = name,
                            isDirectory = isDir,
                            sizeBytes = size,
                            lastModifiedMillis = lastMod,
                            extension = ext,
                            mimeType = resolvedMime,
                            childCount = -1,
                            isHidden = name.startsWith("."),
                            canRead = true,
                            canWrite = canWrite,
                            category = if (isDir) FileCategory.ALL else FileExplorerEngine.classifyCategory(ext)
                        )
                    )
                }
            }
        }
        return FileExplorerEngine.sortEntries(entries, sortOrder)
    }

    fun createSafFolder(context: Context, parentSafPath: String, folderName: String): FileOperationResult {
        val cleanName = FileExplorerHardening.validateFileName(folderName).getOrElse {
            return FileOperationResult(0, 1, it.message ?: "Invalid folder name")
        }
        val (treeUriStr, parentDocId) = decodeSafPath(parentSafPath)
            ?: return FileOperationResult(0, 1, "Invalid SAF path")
        return runCatching {
            val treeUri = Uri.parse(treeUriStr)
            val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentDocId)
            val created = DocumentsContract.createDocument(
                context.contentResolver,
                parentDocUri,
                DocumentsContract.Document.MIME_TYPE_DIR,
                cleanName
            )
            if (created != null) {
                FileOperationResult(1, 0, "Created folder \"$cleanName\"")
            } else {
                FileOperationResult(0, 1, "Could not create folder \"$cleanName\"")
            }
        }.getOrElse {
            FileOperationResult(0, 1, "SAF create failed: ${it.message}")
        }
    }

    fun deleteSafPaths(context: Context, safPaths: List<String>): FileOperationResult {
        var success = 0
        var failure = 0
        for (safPath in safPaths) {
            val (treeUriStr, docId) = decodeSafPath(safPath) ?: run {
                failure++
                continue
            }
            val deleted = runCatching {
                val docUri = DocumentsContract.buildDocumentUriUsingTree(Uri.parse(treeUriStr), docId)
                DocumentsContract.deleteDocument(context.contentResolver, docUri)
            }.getOrDefault(false)
            if (deleted) success++ else failure++
        }
        val msg = when {
            failure == 0 -> "Deleted $success ${if (success == 1) "item" else "items"}"
            success == 0 -> "Failed to delete selected SAF items"
            else -> "Deleted $success, failed $failure"
        }
        return FileOperationResult(success, failure, msg)
    }

    fun copySafFileToLocal(context: Context, safPath: String, localDestDir: File): FileOperationResult {
        val (treeUriStr, docId) = decodeSafPath(safPath)
            ?: return FileOperationResult(0, 1, "Invalid SAF path")
        val docUri = DocumentsContract.buildDocumentUriUsingTree(Uri.parse(treeUriStr), docId)
        val displayName = docId.substringAfterLast('/').substringAfterLast(':').ifBlank { "exported_file" }
        val target = FileExplorerEngine.resolveNonConflictingTarget(localDestDir, displayName, isDirectory = false)
        return runCatching {
            context.contentResolver.openInputStream(docUri)?.use { input ->
                FileOutputStream(target).use { output ->
                    input.copyTo(output, bufferSize = 32 * 1024)
                }
            } ?: error("Unable to open SAF document stream")
            FileOperationResult(1, 0, "Copied \"${target.name}\"", listOf(target.absolutePath))
        }.getOrElse {
            runCatching { target.delete() }
            FileOperationResult(0, 1, "SAF copy failed: ${it.message}")
        }
    }

    fun openSafDocumentWithSystemApp(context: Context, entry: FileEntry): Boolean {
        val (treeUriStr, docId) = decodeSafPath(entry.path) ?: return false
        return runCatching {
            val docUri = DocumentsContract.buildDocumentUriUsingTree(Uri.parse(treeUriStr), docId)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(docUri, entry.mimeType.ifBlank { "*/*" })
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(Intent.createChooser(intent, "Open ${entry.name}"))
            true
        }.getOrDefault(false)
    }

    fun parentSafPath(safPath: String): String? {
        val (treeUriStr, docId) = decodeSafPath(safPath) ?: return null
        val treeDocId = runCatching { DocumentsContract.getTreeDocumentId(Uri.parse(treeUriStr)) }.getOrNull()
        if (docId == treeDocId) return null
        val lastSlash = docId.lastIndexOf('/')
        val parentDocId = if (lastSlash > 0) docId.substring(0, lastSlash) else treeDocId ?: return null
        return encodeSafPath(treeUriStr, parentDocId)
    }

    fun inspectElevatedAccess(context: Context): ElevatedStorageStatus {
        val hasAllFiles = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            android.os.Environment.isExternalStorageManager()
        } else {
            true
        }
        val shizukuInstalled = runCatching {
            context.packageManager.getPackageInfo("moe.shizuku.privileged.api", 0)
            true
        }.getOrDefault(false)
        val rootDetected = listOf(
            "/system/bin/su",
            "/system/xbin/su",
            "/sbin/su",
            "/su/bin/su",
            "/data/local/su"
        ).any { runCatching { File(it).exists() }.getOrDefault(false) }

        return ElevatedStorageStatus(
            hasAllFilesAccess = hasAllFiles,
            shizukuInstalled = shizukuInstalled,
            rootBinaryDetected = rootDetected,
            mountedSafRootsCount = loadMountedRoots(context).size
        )
    }

    private fun deriveFriendlyLabel(treeDocId: String): String {
        val cleaned = treeDocId.substringAfter(':').trim('/')
        if (cleaned.isNotEmpty()) {
            return cleaned.substringAfterLast('/')
        }
        val volumePart = treeDocId.substringBefore(':').trim()
        return if (volumePart.equals("primary", ignoreCase = true)) {
            "Internal Storage"
        } else {
            volumePart.ifBlank { "External Volume" }
        }
    }

    private fun saveMountedRoots(context: Context, roots: List<SafMountedRoot>) {
        val array = JSONArray()
        roots.forEach { root ->
            array.put(
                JSONObject().apply {
                    put("treeUri", root.treeUri)
                    put("label", root.label)
                    put("addedAtMillis", root.addedAtMillis)
                }
            )
        }
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_MOUNTED_ROOTS, array.toString())
            .apply()
    }
}
