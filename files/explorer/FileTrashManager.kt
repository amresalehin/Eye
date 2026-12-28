package com.amresalehin.emregallery.files.explorer

import android.content.Context
import android.os.Environment
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * Thread-safe local Recycle Bin backed by an atomic JSON manifest and O(1) external-storage moves.
 */
internal object FileTrashManager {

    private const val TRASH_DIR_NAME = "eye_files_trash"
    private const val TRASH_MANIFEST_NAME = "manifest.json"
    private val trashLock = Any()

    // -------------------------------------------------------------------------
    // Safe Files Recycle Bin
    // -------------------------------------------------------------------------

    fun moveToTrash(context: Context, paths: List<String>): FileOperationResult {
        if (paths.isEmpty()) {
            return FileOperationResult(0, 0, "No items selected")
        }
        return synchronized(trashLock) {
            val trashDir = ensureTrashDir(context)
            val manifest = readTrashManifestLocked(trashDir).toMutableList()
            var success = 0
            var failure = 0
            val affected = mutableListOf<String>()

            for (path in paths) {
                val src = File(path)
                if (!src.exists()) {
                    failure++
                    continue
                }
                val isDir = src.isDirectory
                val sizeBytes = computeRecursiveSize(src)
                val id = UUID.randomUUID().toString()
                val trashedFile = File(trashDir, id)
                val moved = moveRecursivelySafe(src, trashedFile)
                if (moved) {
                    manifest.add(
                        TrashedFileItem(
                            id = id,
                            originalPath = src.absolutePath,
                            originalName = src.name.ifBlank { src.absolutePath },
                            trashedPath = trashedFile.absolutePath,
                            deletedAtMillis = System.currentTimeMillis(),
                            sizeBytes = sizeBytes,
                            isDirectory = isDir
                        )
                    )
                    success++
                    affected.add(src.absolutePath)
                } else {
                    failure++
                }
            }

            writeTrashManifestLocked(trashDir, manifest)
            val msg = when {
                failure == 0 -> "Moved $success ${if (success == 1) "item" else "items"} to Trash"
                success == 0 -> "Could not move selected items to Trash"
                else -> "Moved $success to Trash, failed $failure"
            }
            FileOperationResult(success, failure, msg, affected)
        }
    }

    fun listTrash(context: Context): List<TrashedFileItem> {
        return synchronized(trashLock) {
            val trashDir = ensureTrashDir(context)
            val items = readTrashManifestLocked(trashDir)
            val valid = items.filter { File(it.trashedPath).exists() }
            if (valid.size != items.size) {
                writeTrashManifestLocked(trashDir, valid)
            }
            valid.sortedByDescending { it.deletedAtMillis }
        }
    }

    fun restoreFromTrash(context: Context, itemIds: List<String>): FileOperationResult {
        if (itemIds.isEmpty()) {
            return FileOperationResult(0, 0, "No items selected to restore")
        }
        val idSet = itemIds.toSet()
        return synchronized(trashLock) {
            val trashDir = ensureTrashDir(context)
            val manifest = readTrashManifestLocked(trashDir)
            val remaining = mutableListOf<TrashedFileItem>()
            var success = 0
            var failure = 0
            val affected = mutableListOf<String>()

            for (item in manifest) {
                if (item.id !in idSet) {
                    remaining.add(item)
                    continue
                }
                val trashedFile = File(item.trashedPath)
                if (!trashedFile.exists()) {
                    failure++
                    continue
                }
                val originalFile = File(item.originalPath)
                val parentDir = originalFile.parentFile
                if (parentDir != null && !parentDir.exists()) {
                    parentDir.mkdirs()
                }
                val targetFile = if (originalFile.exists() && parentDir != null) {
                    FileExplorerEngine.resolveNonConflictingTarget(parentDir, item.originalName)
                } else {
                    originalFile
                }
                if (moveRecursivelySafe(trashedFile, targetFile)) {
                    success++
                    affected.add(targetFile.absolutePath)
                } else {
                    remaining.add(item)
                    failure++
                }
            }

            writeTrashManifestLocked(trashDir, remaining)
            val msg = when {
                failure == 0 -> "Restored $success ${if (success == 1) "item" else "items"}"
                success == 0 -> "Could not restore selected items"
                else -> "Restored $success, failed $failure"
            }
            FileOperationResult(success, failure, msg, affected)
        }
    }

    fun deleteFromTrashPermanently(context: Context, itemIds: List<String>): FileOperationResult {
        if (itemIds.isEmpty()) {
            return FileOperationResult(0, 0, "No items selected")
        }
        val idSet = itemIds.toSet()
        return synchronized(trashLock) {
            val trashDir = ensureTrashDir(context)
            val manifest = readTrashManifestLocked(trashDir)
            val remaining = mutableListOf<TrashedFileItem>()
            var success = 0
            var failure = 0
            val affected = mutableListOf<String>()

            for (item in manifest) {
                if (item.id !in idSet) {
                    remaining.add(item)
                    continue
                }
                val trashedFile = File(item.trashedPath)
                val deleted = if (!trashedFile.exists()) {
                    true
                } else {
                    runCatching {
                        if (trashedFile.isDirectory) trashedFile.deleteRecursively() else trashedFile.delete()
                    }.getOrDefault(false)
                }
                if (deleted) {
                    success++
                    affected.add(item.originalPath)
                } else {
                    remaining.add(item)
                    failure++
                }
            }

            writeTrashManifestLocked(trashDir, remaining)
            val msg = when {
                failure == 0 -> "Permanently deleted $success ${if (success == 1) "item" else "items"}"
                success == 0 -> "Could not delete selected items"
                else -> "Deleted $success, failed $failure"
            }
            FileOperationResult(success, failure, msg, affected)
        }
    }

    fun emptyTrash(context: Context): FileOperationResult {
        return synchronized(trashLock) {
            val trashDir = ensureTrashDir(context)
            val manifest = readTrashManifestLocked(trashDir)
            var success = 0
            var failure = 0
            val affected = mutableListOf<String>()
            val remaining = mutableListOf<TrashedFileItem>()

            for (item in manifest) {
                val trashedFile = File(item.trashedPath)
                val deleted = if (!trashedFile.exists()) {
                    true
                } else {
                    runCatching {
                        if (trashedFile.isDirectory) trashedFile.deleteRecursively() else trashedFile.delete()
                    }.getOrDefault(false)
                }
                if (deleted) {
                    success++
                    affected.add(item.originalPath)
                } else {
                    remaining.add(item)
                    failure++
                }
            }

            // Clean up any orphaned files in the trash directory besides the manifest
            trashDir.listFiles().orEmpty().forEach { child ->
                if (child.name != TRASH_MANIFEST_NAME && remaining.none { it.trashedPath == child.absolutePath }) {
                    runCatching {
                        if (child.isDirectory) child.deleteRecursively() else child.delete()
                    }
                }
            }

            writeTrashManifestLocked(trashDir, remaining)
            val msg = when {
                manifest.isEmpty() -> "Trash is already empty"
                failure == 0 -> "Emptied Trash ($success ${if (success == 1) "item" else "items"})"
                else -> "Deleted $success, failed $failure"
            }
            FileOperationResult(success, failure, msg, affected)
        }
    }

    // -------------------------------------------------------------------------
    // Internal Helpers
    // -------------------------------------------------------------------------

    private fun ensureTrashDir(context: Context): File {
        // Prefer hidden .eye_trash on external storage so moving files to Trash is O(1) renameTo
        // rather than a slow cross-mount copy+delete into app-private /data/data.
        val externalRoot = runCatching { Environment.getExternalStorageDirectory() }.getOrNull()
        if (externalRoot != null && externalRoot.exists() && externalRoot.canWrite()) {
            val externalTrash = File(externalRoot, ".eye_trash")
            if (externalTrash.exists() || externalTrash.mkdirs()) {
                val nomedia = File(externalTrash, ".nomedia")
                if (!nomedia.exists()) {
                    runCatching { nomedia.createNewFile() }
                }
                return externalTrash
            }
        }
        val fallback = File(context.filesDir, TRASH_DIR_NAME)
        if (!fallback.exists()) {
            fallback.mkdirs()
        }
        return fallback
    }

    private fun readTrashManifestLocked(trashDir: File): List<TrashedFileItem> {
        val manifestFile = File(trashDir, TRASH_MANIFEST_NAME)
        if (!manifestFile.exists() || !manifestFile.isFile) return emptyList()
        return runCatching {
            val raw = manifestFile.readText(Charsets.UTF_8)
            if (raw.isBlank()) return emptyList()
            val array = JSONArray(raw)
            buildList(array.length()) {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val id = obj.optString("id")
                    val originalPath = obj.optString("originalPath")
                    val trashedPath = obj.optString("trashedPath")
                    if (id.isBlank() || originalPath.isBlank() || trashedPath.isBlank()) continue
                    add(
                        TrashedFileItem(
                            id = id,
                            originalPath = originalPath,
                            originalName = obj.optString("originalName", File(originalPath).name),
                            trashedPath = trashedPath,
                            deletedAtMillis = obj.optLong("deletedAtMillis", 0L),
                            sizeBytes = obj.optLong("sizeBytes", 0L),
                            isDirectory = obj.optBoolean("isDirectory", false)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun writeTrashManifestLocked(trashDir: File, items: List<TrashedFileItem>) {
        val array = JSONArray()
        for (item in items) {
            val obj = JSONObject().apply {
                put("id", item.id)
                put("originalPath", item.originalPath)
                put("originalName", item.originalName)
                put("trashedPath", item.trashedPath)
                put("deletedAtMillis", item.deletedAtMillis)
                put("sizeBytes", item.sizeBytes)
                put("isDirectory", item.isDirectory)
            }
            array.put(obj)
        }
        val manifestFile = File(trashDir, TRASH_MANIFEST_NAME)
        val tmpFile = File(trashDir, "$TRASH_MANIFEST_NAME.tmp")
        runCatching {
            tmpFile.writeText(array.toString(2), Charsets.UTF_8)
            if (!tmpFile.renameTo(manifestFile)) {
                manifestFile.writeText(array.toString(2), Charsets.UTF_8)
                tmpFile.delete()
            }
        }
    }

    private fun computeRecursiveSize(file: File): Long {
        if (!file.isDirectory) return runCatching { file.length() }.getOrDefault(0L)
        var total = 0L
        val stack = ArrayDeque<File>()
        val visited = HashSet<String>()
        runCatching { file.canonicalPath }.getOrNull()?.let { visited.add(it) }
        stack.addLast(file)
        while (stack.isNotEmpty()) {
            val cur = stack.removeFirst()
            val children = cur.listFiles() ?: continue
            for (child in children) {
                if (child.isDirectory) {
                    val canonical = runCatching { child.canonicalPath }.getOrNull() ?: continue
                    if (visited.add(canonical)) {
                        stack.addLast(child)
                    }
                } else {
                    total += runCatching { child.length() }.getOrDefault(0L)
                }
            }
        }
        return total
    }

    private fun copyRecursivelySafe(source: File, target: File): Boolean {
        return runCatching {
            if (source.isDirectory) {
                if (!source.canRead()) return false
                val children = source.listFiles() ?: return false
                if (!target.exists() && !target.mkdirs()) return false
                for (child in children) {
                    if (!copyRecursivelySafe(child, File(target, child.name))) return false
                }
                true
            } else {
                source.inputStream().use { input ->
                    target.outputStream().use { output ->
                        input.copyTo(output, bufferSize = 32 * 1024)
                    }
                }
                target.setLastModified(source.lastModified())
                true
            }
        }.getOrDefault(false)
    }

    private fun moveRecursivelySafe(source: File, target: File): Boolean {
        if (source.renameTo(target)) return true
        return if (copyRecursivelySafe(source, target)) {
            if (source.isDirectory) source.deleteRecursively() else source.delete()
        } else {
            runCatching {
                if (target.isDirectory) target.deleteRecursively() else target.delete()
            }
            false
        }
    }
}
