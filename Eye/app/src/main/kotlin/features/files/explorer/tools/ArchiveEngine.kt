package com.amresalehin.emregallery.files.explorer

import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runBlocking
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.coroutines.coroutineContext

/**
 * Handles atomic ZIP compression and Zip-Slip-protected archive extraction
 * with cooperative cancellation and progress callbacks.
 */
object FileArchiveEngine {

    fun compressToZip(sourcePaths: List<String>, destinationZipPath: String): FileOperationResult = runBlocking {
        compressToZipSuspend(sourcePaths, destinationZipPath)
    }

    suspend fun compressToZipSuspend(
        sourcePaths: List<String>,
        destinationZipPath: String,
        onProgress: ((currentItem: String, completedItems: Int, totalItems: Int) -> Unit)? = null
    ): FileOperationResult {
        if (sourcePaths.isEmpty()) {
            return FileOperationResult(0, 1, "No items selected to compress")
        }
        val rawTarget = File(destinationZipPath)
        val parentDir = rawTarget.parentFile ?: return FileOperationResult(0, 1, "Invalid target")
        val zipFile = if (rawTarget.exists()) {
            FileMutationEngine.resolveNonConflictingTarget(parentDir, rawTarget.name, isDirectory = false)
        } else {
            rawTarget
        }
        val tempZip = File(parentDir, ".eye_zip_tmp_${System.nanoTime()}.zip")
        val excludedCanonical = setOf(
            runCatching { zipFile.canonicalPath }.getOrDefault(zipFile.absolutePath),
            runCatching { tempZip.canonicalPath }.getOrDefault(tempZip.absolutePath)
        )
        val visited = HashSet<String>()
        return runCatching {
            ZipOutputStream(BufferedOutputStream(FileOutputStream(tempZip))).use { zos ->
                for ((idx, srcPath) in sourcePaths.withIndex()) {
                    coroutineContext.ensureActive()
                    val src = File(srcPath)
                    if (!src.exists()) continue
                    onProgress?.invoke(src.name, idx, sourcePaths.size)
                    addFileToZipSuspend(zos, src, src.name, excludedCanonical, visited)
                }
            }
            if (!tempZip.renameTo(zipFile)) {
                error("Could not finalize archive file")
            }
            FileSearchCoordinator.invalidateSearchIndex(parentDir.absolutePath)
            onProgress?.invoke(zipFile.name, sourcePaths.size, sourcePaths.size)
            FileOperationResult(1, 0, "Created ${zipFile.name}", listOf(zipFile.absolutePath))
        }.getOrElse {
            runCatching { tempZip.delete() }
            FileOperationResult(0, 1, "Compression failed: ${it.message}")
        }
    }

    private suspend fun addFileToZipSuspend(
        zos: ZipOutputStream,
        file: File,
        entryName: String,
        excludedCanonical: Set<String>,
        visited: MutableSet<String>
    ) {
        coroutineContext.ensureActive()
        val canonical = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)
        if (canonical in excludedCanonical) return
        if (file.isDirectory) {
            if (!FileExplorerHardening.isSafeToTraverse(file, visited)) return
            val dirEntryName = if (entryName.endsWith("/")) entryName else "$entryName/"
            zos.putNextEntry(ZipEntry(dirEntryName))
            zos.closeEntry()
            val children = file.listFiles().orEmpty()
            for (child in children) {
                addFileToZipSuspend(zos, child, "$dirEntryName${child.name}", excludedCanonical, visited)
            }
        } else {
            zos.putNextEntry(ZipEntry(entryName))
            BufferedInputStream(FileInputStream(file)).use { bis ->
                val buf = ByteArray(16 * 1024)
                var read = bis.read(buf)
                while (read > 0) {
                    coroutineContext.ensureActive()
                    zos.write(buf, 0, read)
                    read = bis.read(buf)
                }
            }
            zos.closeEntry()
        }
    }

    fun extractZip(zipPath: String, destinationParentPath: String): FileOperationResult = runBlocking {
        extractZipSuspend(zipPath, destinationParentPath)
    }

    suspend fun extractZipSuspend(
        zipPath: String,
        destinationParentPath: String,
        onProgress: ((currentItem: String, extractedCount: Int) -> Unit)? = null
    ): FileOperationResult {
        val zipFile = File(zipPath)
        if (!zipFile.exists() || !zipFile.isFile) {
            return FileOperationResult(0, 1, "Archive not found")
        }
        val baseName = zipFile.nameWithoutExtension.ifBlank { "extracted" }
        val targetDir = FileMutationEngine.resolveNonConflictingTarget(File(destinationParentPath), baseName, isDirectory = true)
        if (!targetDir.mkdirs()) {
            return FileOperationResult(0, 1, "Could not create extraction folder")
        }
        val canonicalTarget = targetDir.canonicalPath
        var extractedCount = 0
        val affected = mutableListOf(targetDir.absolutePath)

        return runCatching {
            ZipInputStream(BufferedInputStream(FileInputStream(zipFile))).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    coroutineContext.ensureActive()
                    val outFile = File(targetDir, entry.name)
                    val canonicalOut = outFile.canonicalPath
                    // Guard against Zip-Slip path traversal
                    if (!canonicalOut.startsWith("$canonicalTarget${File.separator}") && canonicalOut != canonicalTarget) {
                        throw SecurityException("Blocked unsafe archive path: ${entry.name}")
                    }
                    if (entry.isDirectory) {
                        outFile.mkdirs()
                    } else {
                        outFile.parentFile?.mkdirs()
                        BufferedOutputStream(FileOutputStream(outFile)).use { bos ->
                            val buf = ByteArray(16 * 1024)
                            var read = zis.read(buf)
                            while (read > 0) {
                                coroutineContext.ensureActive()
                                bos.write(buf, 0, read)
                                read = zis.read(buf)
                            }
                        }
                        extractedCount++
                        if (affected.size < FileExplorerConstants.MAX_SCANNER_AFFECTED_PATHS) {
                            affected.add(outFile.absolutePath)
                        }
                        onProgress?.invoke(outFile.name, extractedCount)
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
            FileSearchCoordinator.invalidateSearchIndex(destinationParentPath)
            FileOperationResult(
                successCount = extractedCount.coerceAtLeast(1),
                failureCount = 0,
                message = "Extracted to \"${targetDir.name}\" ($extractedCount files)",
                affectedPaths = affected
            )
        }.getOrElse {
            // Clean up partially extracted targetDir on failure/Zip-Slip/cancellation
            runCatching { targetDir.deleteRecursively() }
            FileOperationResult(0, 1, "Extraction failed: ${it.message}")
        }
    }
}
