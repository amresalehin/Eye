package com.amresalehin.emregallery.files.explorer

import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.security.MessageDigest

/**
 * Inspects file/folder properties (recursive size, counts, permissions, SHA-256)
 * and provides UTF-8-safe chunked reading and atomic text writing.
 */
object FileInspectionAndTextIo {

    fun inspectProperties(entry: FileEntry, includeSha256: Boolean = false): FilePropertiesInfo {
        val file = File(entry.path)
        var totalSize = 0L
        var fileCount = 0
        var folderCount = 0

        if (file.isDirectory) {
            val visited = HashSet<String>()
            val stack = ArrayDeque<File>()
            if (FileExplorerHardening.isSafeToTraverse(file, visited)) {
                stack.addLast(file)
            }
            while (stack.isNotEmpty()) {
                val cur = stack.removeFirst()
                val children = cur.listFiles() ?: continue
                for (child in children) {
                    if (child.isDirectory) {
                        folderCount++
                        if (FileExplorerHardening.isSafeToTraverse(child, visited)) {
                            stack.addLast(child)
                        }
                    } else {
                        fileCount++
                        totalSize += runCatching { child.length() }.getOrDefault(0L)
                    }
                }
            }
        } else {
            totalSize = runCatching { file.length() }.getOrDefault(entry.sizeBytes)
            fileCount = 1
        }

        val perms = buildString {
            append(if (file.canRead()) 'r' else '-')
            append(if (file.canWrite()) 'w' else '-')
            append(if (file.canExecute()) 'x' else '-')
        }
        val sha256 = if (includeSha256 && file.isFile) computeSha256(file) else null

        return FilePropertiesInfo(
            entry = entry,
            parentPath = file.parent ?: "/",
            recursiveSizeBytes = totalSize,
            fileCount = fileCount,
            folderCount = folderCount,
            permissionsSummary = perms,
            sha256 = sha256
        )
    }

    fun inspectMultipleProperties(entries: List<FileEntry>): Triple<Long, Int, Int> {
        var totalBytes = 0L
        var fileCount = 0
        var folderCount = 0
        for (entry in entries) {
            if (entry.isDirectory) {
                folderCount++
                val info = inspectProperties(entry, includeSha256 = false)
                totalBytes += info.recursiveSizeBytes
                fileCount += info.fileCount
                folderCount += info.folderCount
            } else {
                fileCount++
                totalBytes += entry.sizeBytes
            }
        }
        return Triple(totalBytes, fileCount, folderCount)
    }

    fun computeSha256(file: File): String? {
        return runCatching {
            val digest = MessageDigest.getInstance("SHA-256")
            BufferedInputStream(FileInputStream(file)).use { bis ->
                val buf = ByteArray(16 * 1024)
                var read = bis.read(buf)
                while (read > 0) {
                    digest.update(buf, 0, read)
                    read = bis.read(buf)
                }
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        }.getOrNull()
    }

    fun readTextFile(path: String): Result<String> = runCatching {
        val file = File(path)
        if (!file.exists() || !file.isFile) error("File not found")
        if (file.length() > FileExplorerConstants.MAX_TEXT_EDITOR_BYTES) {
            error("File is larger than 512 KB; open with an external editor")
        }
        file.readText(Charsets.UTF_8)
    }

    /**
     * Reads a text file either in full (when <= [FileExplorerConstants.MAX_TEXT_EDITOR_BYTES] at offset 0 with default
     * page size) or as a UTF-8-safe, newline-aligned chunk for arbitrarily large files.
     */
    fun readTextChunk(
        path: String,
        offset: Long = 0L,
        maxBytes: Int = FileExplorerConstants.LARGE_TEXT_CHUNK_BYTES
    ): Result<TextFileChunk> = runCatching {
        val file = File(path)
        if (!file.exists() || !file.isFile) error("File not found")
        val totalBytes = file.length()
        if (totalBytes <= 0L) {
            return@runCatching TextFileChunk(
                text = "",
                startOffset = 0L,
                endOffset = 0L,
                totalBytes = 0L,
                hasMore = false,
                isFullFile = true
            )
        }

        val safeOffset = offset.coerceIn(0L, totalBytes)
        val requestedBytes = maxBytes.coerceAtLeast(16)
        if (safeOffset == 0L && totalBytes <= FileExplorerConstants.MAX_TEXT_EDITOR_BYTES && maxBytes >= FileExplorerConstants.LARGE_TEXT_CHUNK_BYTES) {
            return@runCatching TextFileChunk(
                text = file.readText(Charsets.UTF_8),
                startOffset = 0L,
                endOffset = totalBytes,
                totalBytes = totalBytes,
                hasMore = false,
                isFullFile = true
            )
        }

        if (safeOffset >= totalBytes) {
            return@runCatching TextFileChunk(
                text = "",
                startOffset = totalBytes,
                endOffset = totalBytes,
                totalBytes = totalBytes,
                hasMore = false,
                isFullFile = false
            )
        }

        val toRead = minOf(totalBytes - safeOffset, requestedBytes.toLong()).toInt()
        val buffer = ByteArray(toRead)
        var bytesRead = 0
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(safeOffset)
            while (bytesRead < toRead) {
                val read = raf.read(buffer, bytesRead, toRead - bytesRead)
                if (read <= 0) break
                bytesRead += read
            }
        }

        if (bytesRead <= 0) {
            return@runCatching TextFileChunk(
                text = "",
                startOffset = safeOffset,
                endOffset = safeOffset,
                totalBytes = totalBytes,
                hasMore = safeOffset < totalBytes,
                isFullFile = false
            )
        }

        val reachedEof = safeOffset + bytesRead >= totalBytes
        var leadingSkip = 0
        if (safeOffset > 0L) {
            while (leadingSkip < bytesRead && leadingSkip < 3 && (buffer[leadingSkip].toInt() and 0xC0) == 0x80) {
                leadingSkip++
            }
        }

        var validEnd = if (reachedEof) {
            bytesRead
        } else {
            trimIncompleteTrailingUtf8(buffer, leadingSkip, bytesRead)
        }

        if (!reachedEof) {
            val minLineSnap = leadingSkip + (validEnd - leadingSkip) / 2
            var idx = validEnd - 1
            while (idx >= minLineSnap) {
                if (buffer[idx] == '\n'.code.toByte()) {
                    validEnd = idx + 1
                    break
                }
                idx--
            }
        }

        if (validEnd <= leadingSkip) {
            leadingSkip = 0
            validEnd = bytesRead
        }

        val actualStart = safeOffset + leadingSkip
        val actualEnd = safeOffset + validEnd
        TextFileChunk(
            text = String(buffer, leadingSkip, validEnd - leadingSkip, Charsets.UTF_8),
            startOffset = actualStart,
            endOffset = actualEnd,
            totalBytes = totalBytes,
            hasMore = actualEnd < totalBytes,
            isFullFile = false
        )
    }

    private fun trimIncompleteTrailingUtf8(buffer: ByteArray, start: Int, end: Int): Int {
        if (end <= start) return end
        val scanFloor = maxOf(start, end - 4)
        var i = end - 1
        while (i >= scanFloor) {
            val b = buffer[i].toInt() and 0xFF
            if ((b and 0xC0) != 0x80) {
                val expectedLength = when {
                    (b and 0x80) == 0x00 -> 1
                    (b and 0xE0) == 0xC0 -> 2
                    (b and 0xF0) == 0xE0 -> 3
                    (b and 0xF8) == 0xF0 -> 4
                    else -> 1
                }
                val available = end - i
                return if (available < expectedLength && i > start) i else end
            }
            i--
        }
        return end
    }

    fun writeTextFile(path: String, content: String): Result<Unit> = runCatching {
        val file = File(path)
        writeTextAtomically(file, content)
    }

    internal fun writeTextAtomically(target: File, content: String) {
        val parent = target.parentFile ?: error("Invalid parent directory")
        if (!parent.exists()) parent.mkdirs()
        val temp = File(parent, ".eye_tmp_${System.nanoTime()}_${target.name}")
        try {
            FileOutputStream(temp).use { fos ->
                fos.write(content.toByteArray(Charsets.UTF_8))
                fos.flush()
                runCatching { fos.fd.sync() }
            }
            if (!temp.renameTo(target)) {
                // Fallback if target cannot be atomically replaced on some FUSE mounts
                if (target.exists() && !target.delete()) {
                    error("Could not replace existing file \"${target.name}\"")
                }
                if (!temp.renameTo(target)) {
                    error("Could not commit write for \"${target.name}\"")
                }
            }
        } catch (t: Throwable) {
            runCatching { temp.delete() }
            throw t
        }
    }
}
