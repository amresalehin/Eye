package com.amresalehin.emregallery.files.explorer

import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.file.Files
import java.util.Locale
import kotlin.coroutines.coroutineContext

/**
 * Executes filesystem mutations (create folder/file, case-safe rename, recursive delete,
 * clipboard copy/move with interactive conflict resolution and atomic overwrite rollback).
 */
object FileMutationEngine {

    fun createFolder(parentPath: String, folderName: String): FileOperationResult {
        val validated = FileExplorerHardening.validateFileName(folderName)
        val cleanName = validated.getOrElse {
            return FileOperationResult(0, 1, it.message ?: "Invalid folder name")
        }
        val target = File(parentPath, cleanName)
        if (!FileExplorerHardening.isWithinRoot(target.absolutePath, parentPath)) {
            return FileOperationResult(0, 1, "Blocked unsafe path outside parent folder")
        }
        if (target.exists()) {
            return FileOperationResult(0, 1, "\"$cleanName\" already exists")
        }
        return if (target.mkdirs()) {
            FileSearchCoordinator.invalidateSearchIndex(parentPath)
            FileOperationResult(1, 0, "Created folder \"$cleanName\"", listOf(target.absolutePath))
        } else {
            FileOperationResult(0, 1, "Could not create folder \"$cleanName\"")
        }
    }

    fun createTextFile(parentPath: String, fileName: String, initialContent: String = ""): FileOperationResult {
        val validated = FileExplorerHardening.validateFileName(fileName)
        val cleanName = validated.getOrElse {
            return FileOperationResult(0, 1, it.message ?: "Invalid file name")
        }
        val target = File(parentPath, cleanName)
        if (!FileExplorerHardening.isWithinRoot(target.absolutePath, parentPath)) {
            return FileOperationResult(0, 1, "Blocked unsafe path outside parent folder")
        }
        if (target.exists()) {
            return FileOperationResult(0, 1, "\"$cleanName\" already exists")
        }
        return runCatching {
            FileInspectionAndTextIo.writeTextAtomically(target, initialContent)
            FileSearchCoordinator.invalidateSearchIndex(parentPath)
            FileOperationResult(1, 0, "Created \"$cleanName\"", listOf(target.absolutePath))
        }.getOrElse {
            FileOperationResult(0, 1, "Could not create \"$cleanName\": ${it.message}")
        }
    }

    fun rename(sourcePath: String, newName: String): FileOperationResult {
        val validated = FileExplorerHardening.validateFileName(newName)
        val cleanName = validated.getOrElse {
            return FileOperationResult(0, 1, it.message ?: "Invalid name")
        }
        val source = File(sourcePath)
        if (!source.exists()) {
            return FileOperationResult(0, 1, "Item no longer exists")
        }
        val parent = source.parentFile ?: return FileOperationResult(0, 1, "Cannot rename root directory")
        val target = File(parent, cleanName)
        if (!FileExplorerHardening.isWithinRoot(target.absolutePath, parent.absolutePath)) {
            return FileOperationResult(0, 1, "Blocked unsafe rename target")
        }
        val isCaseOnlyRename = source.name.equals(cleanName, ignoreCase = true) && source.name != cleanName
        if (!isCaseOnlyRename && target.exists() && target.absolutePath != source.absolutePath) {
            return FileOperationResult(0, 1, "\"$cleanName\" already exists")
        }
        val renamed = if (isCaseOnlyRename) {
            val temp = resolveNonConflictingTarget(parent, ".eye_rename_tmp_${System.nanoTime()}", isDirectory = source.isDirectory)
            if (source.renameTo(temp)) {
                if (temp.renameTo(target)) true else {
                    temp.renameTo(source)
                    false
                }
            } else false
        } else {
            source.renameTo(target)
        }
        return if (renamed) {
            com.amresalehin.emregallery.pkm.vault.TagSpacesSidecarCodec.syncSidecarOnRename(source, target)
            FileSearchCoordinator.invalidateSearchIndex(parent.absolutePath)
            FileOperationResult(1, 0, "Renamed to \"$cleanName\"", listOf(source.absolutePath, target.absolutePath))
        } else {
            FileOperationResult(0, 1, "Failed to rename \"${source.name}\"")
        }
    }

    fun deletePaths(paths: List<String>): FileOperationResult = runBlocking {
        deletePathsSuspend(paths)
    }

    suspend fun deletePathsSuspend(
        paths: List<String>,
        onProgress: ((currentItem: String, completed: Int, total: Int) -> Unit)? = null
    ): FileOperationResult {
        var success = 0
        var failure = 0
        val affected = mutableListOf<String>()
        val total = paths.size
        for ((idx, path) in paths.withIndex()) {
            coroutineContext.ensureActive()
            val file = File(path)
            onProgress?.invoke(file.name.ifBlank { path }, idx, total)
            if (!file.exists()) {
                failure++
                continue
            }
            val childPaths = collectAffectedFilePaths(file)
            val deleted = runCatching {
                if (file.isDirectory) file.deleteRecursively() else file.delete()
            }.getOrDefault(false)
            if (deleted) {
                com.amresalehin.emregallery.pkm.vault.TagSpacesSidecarCodec.deleteSidecarForFile(file)
                success++
                affected.addAll(childPaths)
                FileSearchCoordinator.invalidateSearchIndex(file.parent)
            } else {
                failure++
            }
        }
        onProgress?.invoke("", total, total)
        val msg = when {
            failure == 0 -> "Deleted $success ${if (success == 1) "item" else "items"}"
            success == 0 -> "Failed to delete selected items"
            else -> "Deleted $success, failed $failure"
        }
        return FileOperationResult(success, failure, msg, affected.take(FileExplorerConstants.MAX_SCANNER_AFFECTED_PATHS))
    }

    fun pasteClipboard(clipboard: FileClipboard, destinationDirPath: String): FileOperationResult = runBlocking {
        pasteClipboardSuspend(
            clipboard = clipboard,
            destinationDirPath = destinationDirPath,
            defaultPolicy = ConflictPolicy.RENAME
        )
    }

    suspend fun pasteClipboardSuspend(
        clipboard: FileClipboard,
        destinationDirPath: String,
        defaultPolicy: ConflictPolicy = ConflictPolicy.ASK,
        onProgress: ((currentItem: String, completedItems: Int, totalItems: Int, bytesDone: Long, totalBytes: Long) -> Unit)? = null,
        onConflict: (suspend (FileConflictInfo) -> ConflictDecision)? = null
    ): FileOperationResult {
        val destDir = File(destinationDirPath)
        if (!destDir.exists() || !destDir.isDirectory) {
            return FileOperationResult(0, clipboard.sourcePaths.size, "Destination folder is unavailable")
        }
        var success = 0
        var failure = 0
        var skipped = 0
        val affected = mutableListOf<String>()
        val totalItems = clipboard.sourcePaths.size
        val totalBytes = clipboard.sourcePaths.sumOf { computeTotalSizeBytes(File(it)) }
        var bytesDone = 0L

        var stickyPolicy: ConflictPolicy? = if (defaultPolicy != ConflictPolicy.ASK) defaultPolicy else null

        for ((index, srcPath) in clipboard.sourcePaths.withIndex()) {
            coroutineContext.ensureActive()
            val src = File(srcPath)
            if (!src.exists()) {
                failure++
                continue
            }
            onProgress?.invoke(src.name, index, totalItems, bytesDone, totalBytes)

            val canonicalSrc = runCatching { src.canonicalPath }.getOrDefault(src.absolutePath)
            val canonicalDest = runCatching { destDir.canonicalPath }.getOrDefault(destDir.absolutePath)

            // Prevent copying/moving a folder into itself or a descendant.
            if (src.isDirectory && (canonicalDest == canonicalSrc || canonicalDest.startsWith("$canonicalSrc${File.separator}"))) {
                failure++
                continue
            }

            val srcParentCanonical = runCatching { src.parentFile?.canonicalPath }.getOrNull()
            // Moving an item into its own parent directory is a safe no-op.
            if (clipboard.operation == ClipboardOperation.MOVE && srcParentCanonical == canonicalDest) {
                success++
                continue
            }

            val rawTarget = File(destDir, src.name)
            if (!FileExplorerHardening.isWithinRoot(rawTarget.absolutePath, destDir.absolutePath)) {
                failure++
                continue
            }

            var resolvedTarget = rawTarget
            var mergeDirectory = false

            if (rawTarget.exists()) {
                val effectivePolicy = stickyPolicy ?: if (onConflict != null) {
                    val info = FileConflictInfo(
                        sourcePath = src.absolutePath,
                        sourceName = src.name,
                        sourceSizeBytes = if (src.isDirectory) 0L else runCatching { src.length() }.getOrDefault(0L),
                        sourceModifiedMillis = runCatching { src.lastModified() }.getOrDefault(0L),
                        sourceIsDirectory = src.isDirectory,
                        destinationPath = rawTarget.absolutePath,
                        destinationSizeBytes = if (rawTarget.isDirectory) 0L else runCatching { rawTarget.length() }.getOrDefault(0L),
                        destinationModifiedMillis = runCatching { rawTarget.lastModified() }.getOrDefault(0L),
                        destinationIsDirectory = rawTarget.isDirectory
                    )
                    val decision = onConflict(info)
                    if (decision.applyToAll) {
                        stickyPolicy = decision.policy
                    }
                    decision.policy
                } else {
                    ConflictPolicy.RENAME
                }

                when (effectivePolicy) {
                    ConflictPolicy.SKIP -> {
                        skipped++
                        continue
                    }
                    ConflictPolicy.RENAME, ConflictPolicy.ASK -> {
                        resolvedTarget = resolveNonConflictingTarget(destDir, src.name, isDirectory = src.isDirectory)
                    }
                    ConflictPolicy.OVERWRITE -> {
                        if (rawTarget.canonicalPath == canonicalSrc) {
                            resolvedTarget = resolveNonConflictingTarget(destDir, src.name, isDirectory = src.isDirectory)
                        } else {
                            resolvedTarget = rawTarget
                        }
                    }
                    ConflictPolicy.MERGE -> {
                        if (src.isDirectory && rawTarget.isDirectory) {
                            mergeDirectory = true
                            resolvedTarget = rawTarget
                        } else if (rawTarget.canonicalPath == canonicalSrc) {
                            resolvedTarget = resolveNonConflictingTarget(destDir, src.name, isDirectory = src.isDirectory)
                        } else {
                            resolvedTarget = rawTarget
                        }
                    }
                }
            }

            val onBytesChunk: (Long) -> Unit = { delta ->
                bytesDone += delta
                onProgress?.invoke(src.name, index, totalItems, bytesDone, totalBytes)
            }

            // Stage existing destination aside before overwriting so a failed copy/move restores it.
            var overwriteBackup: File? = null
            if (!mergeDirectory && resolvedTarget.exists() && resolvedTarget.canonicalPath != canonicalSrc) {
                val bak = File(destDir, ".eye_overwrite_bak_${System.nanoTime()}_${resolvedTarget.name}")
                if (resolvedTarget.renameTo(bak)) {
                    overwriteBackup = bak
                } else {
                    failure++
                    continue
                }
            }

            val ok = try {
                when (clipboard.operation) {
                    ClipboardOperation.COPY -> copyRecursivelySafeSuspend(
                        source = src,
                        target = resolvedTarget,
                        mergeExistingDir = mergeDirectory,
                        onBytesCopied = onBytesChunk
                    )
                    ClipboardOperation.MOVE -> moveRecursivelySafeSuspend(
                        source = src,
                        target = resolvedTarget,
                        mergeExistingDir = mergeDirectory,
                        onBytesCopied = onBytesChunk
                    )
                }
            } catch (t: Throwable) {
                if (overwriteBackup != null) {
                    if (resolvedTarget.exists()) {
                        if (resolvedTarget.isDirectory) resolvedTarget.deleteRecursively() else resolvedTarget.delete()
                    }
                    overwriteBackup.renameTo(resolvedTarget)
                }
                throw t
            }
            if (ok) {
                overwriteBackup?.let { bak ->
                    if (bak.isDirectory) bak.deleteRecursively() else bak.delete()
                }
                success++
                affected.addAll(collectAffectedFilePaths(resolvedTarget))
                if (clipboard.operation == ClipboardOperation.MOVE) {
                    affected.add(src.absolutePath)
                    FileSearchCoordinator.invalidateSearchIndex(src.parent)
                }
                FileSearchCoordinator.invalidateSearchIndex(destDir.absolutePath)
            } else {
                if (overwriteBackup != null) {
                    if (resolvedTarget.exists()) {
                        if (resolvedTarget.isDirectory) resolvedTarget.deleteRecursively() else resolvedTarget.delete()
                    }
                    overwriteBackup.renameTo(resolvedTarget)
                }
                failure++
            }
        }
        onProgress?.invoke("", totalItems, totalItems, totalBytes, totalBytes)

        val verb = if (clipboard.operation == ClipboardOperation.COPY) "Copied" else "Moved"
        val msg = when {
            failure == 0 && skipped == 0 -> "$verb $success ${if (success == 1) "item" else "items"}"
            failure == 0 && skipped > 0 -> "$verb $success, skipped $skipped"
            success == 0 && skipped > 0 && failure == 0 -> "Skipped $skipped ${if (skipped == 1) "item" else "items"}"
            success == 0 -> "Could not ${verb.lowercase(Locale.ROOT)} items"
            else -> "$verb $success, failed $failure" + if (skipped > 0) ", skipped $skipped" else ""
        }
        return FileOperationResult(success, failure, msg, affected.take(FileExplorerConstants.MAX_SCANNER_AFFECTED_PATHS))
    }

    fun resolveNonConflictingTarget(
        destDir: File,
        originalName: String,
        isDirectory: Boolean = false
    ): File {
        var candidate = File(destDir, originalName)
        if (!candidate.exists()) return candidate
        val dotIndex = if (isDirectory) -1 else originalName.lastIndexOf('.')
        val hasExtension = dotIndex > 0
        val base = if (hasExtension) originalName.substring(0, dotIndex) else originalName
        val ext = if (hasExtension) originalName.substring(dotIndex) else ""
        var counter = 1
        while (candidate.exists()) {
            candidate = File(destDir, "$base ($counter)$ext")
            counter++
        }
        return candidate
    }

    private fun computeTotalSizeBytes(file: File): Long {
        if (!file.exists()) return 0L
        if (!file.isDirectory) return runCatching { file.length() }.getOrDefault(0L)
        var total = 0L
        val visited = HashSet<String>()
        val stack = ArrayDeque<File>()
        if (FileExplorerHardening.isSafeToTraverse(file, visited)) {
            stack.addLast(file)
        }
        while (stack.isNotEmpty()) {
            val cur = stack.removeFirst()
            cur.listFiles()?.forEach { child ->
                if (child.isDirectory) {
                    if (FileExplorerHardening.isSafeToTraverse(child, visited)) stack.addLast(child)
                } else {
                    total += runCatching { child.length() }.getOrDefault(0L)
                }
            }
        }
        return total
    }

    private fun collectAffectedFilePaths(root: File): List<String> {
        if (!root.exists()) return listOf(root.absolutePath)
        if (!root.isDirectory) return listOf(root.absolutePath)
        val out = mutableListOf(root.absolutePath)
        val visited = HashSet<String>()
        val stack = ArrayDeque<File>()
        if (FileExplorerHardening.isSafeToTraverse(root, visited)) {
            stack.addLast(root)
        }
        while (stack.isNotEmpty() && out.size < FileExplorerConstants.MAX_SCANNER_AFFECTED_PATHS) {
            val cur = stack.removeFirst()
            cur.listFiles()?.forEach { child ->
                if (out.size >= FileExplorerConstants.MAX_SCANNER_AFFECTED_PATHS) return@forEach
                if (child.isDirectory) {
                    if (FileExplorerHardening.isSafeToTraverse(child, visited)) stack.addLast(child)
                } else {
                    out.add(child.absolutePath)
                }
            }
        }
        return out
    }

    private suspend fun copyRecursivelySafeSuspend(
        source: File,
        target: File,
        visited: MutableSet<String> = HashSet(),
        mergeExistingDir: Boolean = false,
        onBytesCopied: ((Long) -> Unit)? = null
    ): Boolean {
        coroutineContext.ensureActive()
        val isSymlink = runCatching { Files.isSymbolicLink(source.toPath()) }.getOrDefault(false)
        if (isSymlink) {
            // Skip symbolic links safely without deleting source or looping
            return true
        }
        return runCatching {
            if (source.isDirectory) {
                // Fail explicitly on unreadable directories so moveRecursivelySafe NEVER deletes uncopied data
                if (!source.canRead()) return false
                val children = source.listFiles() ?: return false
                if (!FileExplorerHardening.isSafeToTraverse(source, visited)) {
                    // Already visited cycle/duplicate canonical path -> fail to prevent silent data loss on move
                    return false
                }
                if (!target.exists() && !target.mkdirs()) return false
                for (child in children) {
                    coroutineContext.ensureActive()
                    val childTarget = File(target, child.name)
                    if (!copyRecursivelySafeSuspend(child, childTarget, visited, mergeExistingDir, onBytesCopied)) {
                        return false
                    }
                }
                true
            } else {
                val parent = target.parentFile ?: return false
                if (!parent.exists() && !parent.mkdirs()) return false
                val tempTarget = File(parent, ".eye_copy_tmp_${System.nanoTime()}_${target.name}")
                try {
                    FileInputStream(source).use { input ->
                        FileOutputStream(tempTarget).use { output ->
                            val buf = ByteArray(32 * 1024)
                            var read = input.read(buf)
                            while (read > 0) {
                                coroutineContext.ensureActive()
                                output.write(buf, 0, read)
                                onBytesCopied?.invoke(read.toLong())
                                read = input.read(buf)
                            }
                            output.flush()
                            runCatching { output.fd.sync() }
                        }
                    }
                    runCatching { tempTarget.setLastModified(source.lastModified()) }
                    if (target.exists() && !target.delete()) {
                        runCatching { tempTarget.delete() }
                        return false
                    }
                    if (!tempTarget.renameTo(target)) {
                        runCatching { tempTarget.delete() }
                        return false
                    }
                    true
                } catch (t: Throwable) {
                    runCatching { tempTarget.delete() }
                    throw t
                }
            }
        }.getOrDefault(false)
    }

    private suspend fun moveRecursivelySafeSuspend(
        source: File,
        target: File,
        mergeExistingDir: Boolean = false,
        onBytesCopied: ((Long) -> Unit)? = null
    ): Boolean {
        coroutineContext.ensureActive()
        if (!mergeExistingDir && source.renameTo(target)) {
            com.amresalehin.emregallery.pkm.vault.TagSpacesSidecarCodec.syncSidecarOnMove(source, target)
            onBytesCopied?.invoke(computeTotalSizeBytes(target))
            return true
        }
        return if (copyRecursivelySafeSuspend(source, target, mergeExistingDir = mergeExistingDir, onBytesCopied = onBytesCopied)) {
            com.amresalehin.emregallery.pkm.vault.TagSpacesSidecarCodec.syncSidecarOnMove(source, target)
            if (source.isDirectory) source.deleteRecursively() else source.delete()
        } else {
            false
        }
    }
}
