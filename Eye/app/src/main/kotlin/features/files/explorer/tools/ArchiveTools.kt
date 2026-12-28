package com.amresalehin.emregallery.files.explorer

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.util.Locale
import java.util.zip.GZIPInputStream
import java.util.zip.ZipFile

/**
 * ZIP inspection & single-entry extraction, plus pure-Java POSIX/ustar TAR & GZIP extraction
 * with Zip-Slip path traversal protection.
 */
internal object FileArchiveTools {

    private const val TAR_BLOCK_SIZE = 512

    // -------------------------------------------------------------------------
    // ZIP Inspection & Single-Entry Extraction
    // -------------------------------------------------------------------------

    fun listZipEntries(zipPath: String): Result<List<ZipEntryInfo>> = runCatching {
        val zipFile = File(zipPath)
        if (!zipFile.exists() || !zipFile.isFile) {
            error("Archive not found")
        }
        val entries = mutableListOf<ZipEntryInfo>()
        ZipFile(zipFile).use { zf ->
            val enumeration = zf.entries()
            while (enumeration.hasMoreElements()) {
                val entry = enumeration.nextElement()
                entries.add(
                    ZipEntryInfo(
                        name = entry.name,
                        isDirectory = entry.isDirectory,
                        compressedSize = entry.compressedSize.coerceAtLeast(0L),
                        uncompressedSize = entry.size.coerceAtLeast(0L),
                        lastModifiedMillis = entry.time.coerceAtLeast(0L)
                    )
                )
            }
        }
        entries.sortedWith(
            compareByDescending<ZipEntryInfo> { it.isDirectory }
                .thenBy { it.name.lowercase(Locale.ROOT) }
        )
    }

    fun extractSingleZipEntry(
        zipPath: String,
        entryName: String,
        destDirPath: String
    ): FileOperationResult {
        val zipFile = File(zipPath)
        if (!zipFile.exists() || !zipFile.isFile) {
            return FileOperationResult(0, 1, "Archive not found")
        }
        val destDir = File(destDirPath)
        if (!destDir.exists() && !destDir.mkdirs()) {
            return FileOperationResult(0, 1, "Destination folder is unavailable")
        }

        return runCatching {
            val canonicalDest = destDir.canonicalPath
            ZipFile(zipFile).use { zf ->
                val entry = zf.getEntry(entryName)
                    ?: return FileOperationResult(0, 1, "Entry \"$entryName\" not found in archive")

                val rawOut = File(destDir, entry.name)
                ensureWithinDirectory(rawOut, canonicalDest, entry.name)

                if (entry.isDirectory) {
                    if (!rawOut.exists() && !rawOut.mkdirs()) {
                        return FileOperationResult(0, 1, "Could not create folder \"${entry.name}\"")
                    }
                    FileOperationResult(
                        successCount = 1,
                        failureCount = 0,
                        message = "Extracted folder \"${rawOut.name}\"",
                        affectedPaths = listOf(rawOut.absolutePath)
                    )
                } else {
                    val parentDir = rawOut.parentFile ?: destDir
                    if (!parentDir.exists() && !parentDir.mkdirs()) {
                        return FileOperationResult(0, 1, "Could not create parent folder")
                    }
                    val targetFile = if (rawOut.exists()) {
                        FileExplorerEngine.resolveNonConflictingTarget(parentDir, rawOut.name)
                    } else {
                        rawOut
                    }
                    ensureWithinDirectory(targetFile, canonicalDest, entry.name)
                    zf.getInputStream(entry).use { input ->
                        BufferedOutputStream(FileOutputStream(targetFile)).use { output ->
                            input.copyTo(output, bufferSize = 16 * 1024)
                        }
                    }
                    if (entry.time > 0L) {
                        runCatching { targetFile.setLastModified(entry.time) }
                    }
                    FileOperationResult(
                        successCount = 1,
                        failureCount = 0,
                        message = "Extracted \"${targetFile.name}\"",
                        affectedPaths = listOf(targetFile.absolutePath)
                    )
                }
            }
        }.getOrElse {
            FileOperationResult(0, 1, "Extraction failed: ${it.message}")
        }
    }

    // -------------------------------------------------------------------------
    // TAR / GZIP Extraction (Pure-Java POSIX/ustar TAR Reader + Zip-Slip Guard)
    // -------------------------------------------------------------------------

    fun extractTarOrGzip(archivePath: String, destParentPath: String): FileOperationResult {
        val archiveFile = File(archivePath)
        if (!archiveFile.exists() || !archiveFile.isFile) {
            return FileOperationResult(0, 1, "Archive not found")
        }
        val destParent = File(destParentPath)
        if (!destParent.exists() && !destParent.mkdirs()) {
            return FileOperationResult(0, 1, "Destination folder is unavailable")
        }

        val lowerName = archiveFile.name.lowercase(Locale.ROOT)
        val isTarGz = lowerName.endsWith(".tar.gz") || lowerName.endsWith(".tgz")
        val isTar = lowerName.endsWith(".tar")
        val isPlainGzip = lowerName.endsWith(".gz") && !isTarGz

        if (!isTarGz && !isTar && !isPlainGzip) {
            return FileOperationResult(0, 1, "Unsupported archive format: ${archiveFile.name}")
        }

        if (isPlainGzip) {
            return extractPlainGzip(archiveFile, destParent)
        }

        val folderBaseName = when {
            lowerName.endsWith(".tar.gz") -> archiveFile.name.dropLast(7)
            lowerName.endsWith(".tgz") -> archiveFile.name.dropLast(4)
            lowerName.endsWith(".tar") -> archiveFile.name.dropLast(4)
            else -> archiveFile.nameWithoutExtension
        }.ifBlank { "extracted" }

        val targetDir = FileExplorerEngine.resolveNonConflictingTarget(destParent, folderBaseName)
        if (!targetDir.mkdirs()) {
            return FileOperationResult(0, 1, "Could not create extraction folder")
        }

        return runCatching {
            val canonicalTarget = targetDir.canonicalPath
            var extractedCount = 0
            BufferedInputStream(FileInputStream(archiveFile)).use { rawStream ->
                val tarStream: InputStream = if (isTarGz) GZIPInputStream(rawStream) else rawStream
                tarStream.use { stream ->
                    extractedCount = extractTarStream(stream, targetDir, canonicalTarget)
                }
            }
            FileOperationResult(
                successCount = extractedCount.coerceAtLeast(1),
                failureCount = 0,
                message = "Extracted to \"${targetDir.name}\" ($extractedCount files)",
                affectedPaths = listOf(targetDir.absolutePath)
            )
        }.getOrElse {
            FileOperationResult(0, 1, "Extraction failed: ${it.message}")
        }
    }

    private fun extractPlainGzip(archiveFile: File, destParent: File): FileOperationResult {
        return runCatching {
            val canonicalDest = destParent.canonicalPath
            val strippedName = archiveFile.name.dropLast(3).ifBlank { "${archiveFile.nameWithoutExtension}.out" }
            val cleanName = FileBatchRenameTools.sanitizeName(strippedName).ifBlank { "extracted_file" }
            val targetFile = FileExplorerEngine.resolveNonConflictingTarget(destParent, cleanName)
            ensureWithinDirectory(targetFile, canonicalDest, cleanName)

            GZIPInputStream(BufferedInputStream(FileInputStream(archiveFile))).use { gzis ->
                BufferedOutputStream(FileOutputStream(targetFile)).use { bos ->
                    gzis.copyTo(bos, bufferSize = 16 * 1024)
                }
            }
            FileOperationResult(
                successCount = 1,
                failureCount = 0,
                message = "Extracted \"${targetFile.name}\"",
                affectedPaths = listOf(targetFile.absolutePath)
            )
        }.getOrElse {
            FileOperationResult(0, 1, "GZIP extraction failed: ${it.message}")
        }
    }

    private fun extractTarStream(
        input: InputStream,
        targetDir: File,
        canonicalTarget: String
    ): Int {
        val header = ByteArray(TAR_BLOCK_SIZE)
        val copyBuffer = ByteArray(16 * 1024)
        var extractedFiles = 0
        var pendingLongName: String? = null
        var pendingPaxPath: String? = null

        while (true) {
            val bytesRead = readFully(input, header, 0, TAR_BLOCK_SIZE)
            if (bytesRead < TAR_BLOCK_SIZE || isZeroBlock(header)) {
                break
            }

            val rawName = readTarString(header, 0, 100)
            val size = parseTarSize(header, 124, 12)
            val mtimeSeconds = parseTarOctal(header, 136, 12)
            val typeFlag = header[156].toInt().toChar()
            val magic = readTarString(header, 257, 6)
            val prefix = if (magic.startsWith("ustar")) readTarString(header, 345, 155) else ""

            val combinedName = when {
                !pendingPaxPath.isNullOrEmpty() -> pendingPaxPath
                !pendingLongName.isNullOrEmpty() -> pendingLongName
                prefix.isNotEmpty() -> "$prefix/$rawName"
                else -> rawName
            }

            // Reset overrides unless this header itself is a metadata header
            if (typeFlag != 'L' && typeFlag != 'x' && typeFlag != 'g') {
                pendingLongName = null
                pendingPaxPath = null
            }

            val padding = ((TAR_BLOCK_SIZE - (size % TAR_BLOCK_SIZE)) % TAR_BLOCK_SIZE)

            when (typeFlag) {
                'L' -> {
                    // GNU LongName entry: payload holds the next entry's path
                    val nameBytes = readExactBytes(input, size.coerceAtMost(64 * 1024L).toInt())
                    val remaining = size - nameBytes.size
                    if (remaining > 0L) skipExactly(input, remaining)
                    pendingLongName = String(nameBytes, Charsets.UTF_8).trimEnd('\u0000')
                }
                'x' -> {
                    // PAX extended header for the next entry
                    val paxBytes = readExactBytes(input, size.coerceAtMost(64 * 1024L).toInt())
                    val remaining = size - paxBytes.size
                    if (remaining > 0L) skipExactly(input, remaining)
                    pendingPaxPath = parsePaxPath(String(paxBytes, Charsets.UTF_8))
                }
                '5' -> {
                    // Directory
                    if (combinedName.isNotBlank()) {
                        val outDir = File(targetDir, combinedName)
                        ensureWithinDirectory(outDir, canonicalTarget, combinedName)
                        outDir.mkdirs()
                    }
                    if (size > 0L) skipExactly(input, size)
                }
                '0', '\u0000' -> {
                    // Regular file
                    if (combinedName.isBlank() || combinedName.endsWith("/")) {
                        if (combinedName.isNotBlank()) {
                            val outDir = File(targetDir, combinedName)
                            ensureWithinDirectory(outDir, canonicalTarget, combinedName)
                            outDir.mkdirs()
                        }
                        if (size > 0L) skipExactly(input, size)
                    } else {
                        val outFile = File(targetDir, combinedName)
                        ensureWithinDirectory(outFile, canonicalTarget, combinedName)
                        outFile.parentFile?.mkdirs()
                        var remaining = size
                        BufferedOutputStream(FileOutputStream(outFile)).use { bos ->
                            while (remaining > 0L) {
                                val toRead = minOf(copyBuffer.size.toLong(), remaining).toInt()
                                val n = input.read(copyBuffer, 0, toRead)
                                if (n <= 0) break
                                bos.write(copyBuffer, 0, n)
                                remaining -= n
                            }
                        }
                        if (remaining > 0L) {
                            runCatching { outFile.delete() }
                            throw java.io.IOException("Truncated TAR entry: $combinedName ($remaining bytes missing)")
                        }
                        if (mtimeSeconds > 0L) {
                            runCatching { outFile.setLastModified(mtimeSeconds * 1000L) }
                        }
                        extractedFiles++
                    }
                }
                else -> {
                    // Skip symlinks, hardlinks, FIFOs, global PAX headers, and device nodes safely
                    if (size > 0L) skipExactly(input, size)
                }
            }

            if (padding > 0L) {
                skipExactly(input, padding)
            }
        }
        return extractedFiles
    }

    private fun ensureWithinDirectory(candidate: File, canonicalRoot: String, displayName: String) {
        val canonicalOut = candidate.canonicalPath
        if (!canonicalOut.startsWith("$canonicalRoot${File.separator}") && canonicalOut != canonicalRoot) {
            throw SecurityException("Blocked unsafe archive path: $displayName")
        }
    }

    private fun readFully(input: InputStream, buffer: ByteArray, offset: Int, length: Int): Int {
        var total = 0
        while (total < length) {
            val n = input.read(buffer, offset + total, length - total)
            if (n < 0) break
            total += n
        }
        return total
    }

    private fun readExactBytes(input: InputStream, length: Int): ByteArray {
        val buf = ByteArray(length)
        val read = readFully(input, buf, 0, length)
        return if (read == length) buf else buf.copyOf(read)
    }

    private fun skipExactly(input: InputStream, bytesToSkip: Long) {
        var remaining = bytesToSkip
        val discard = ByteArray(4096)
        while (remaining > 0L) {
            val skipped = input.skip(remaining)
            if (skipped > 0L) {
                remaining -= skipped
            } else {
                val n = input.read(discard, 0, minOf(discard.size.toLong(), remaining).toInt())
                if (n < 0) break
                remaining -= n
            }
        }
    }

    private fun isZeroBlock(block: ByteArray): Boolean {
        for (b in block) {
            if (b != 0.toByte()) return false
        }
        return true
    }

    private fun readTarString(header: ByteArray, offset: Int, length: Int): String {
        var end = offset
        val limit = (offset + length).coerceAtMost(header.size)
        while (end < limit && header[end] != 0.toByte()) {
            end++
        }
        return String(header, offset, end - offset, Charsets.UTF_8).trim()
    }

    private fun parseTarSize(header: ByteArray, offset: Int, length: Int): Long {
        // GNU base-256 encoding uses high bit 0x80 on first byte
        if ((header[offset].toInt() and 0x80) != 0) {
            var value = (header[offset].toInt() and 0x7F).toLong()
            for (i in 1 until length) {
                value = (value shl 8) or (header[offset + i].toInt() and 0xFF).toLong()
            }
            return value.coerceAtLeast(0L)
        }
        return parseTarOctal(header, offset, length)
    }

    private fun parseTarOctal(header: ByteArray, offset: Int, length: Int): Long {
        var result = 0L
        val limit = (offset + length).coerceAtMost(header.size)
        var i = offset
        while (i < limit && (header[i] == ' '.code.toByte() || header[i] == 0.toByte())) {
            i++
        }
        while (i < limit) {
            val c = header[i].toInt().toChar()
            if (c < '0' || c > '7') break
            result = (result shl 3) + (c - '0')
            i++
        }
        return result.coerceAtLeast(0L)
    }

    private fun parsePaxPath(paxData: String): String? {
        for (line in paxData.lineSequence()) {
            val spaceIdx = line.indexOf(' ')
            if (spaceIdx <= 0) continue
            val kv = line.substring(spaceIdx + 1)
            if (kv.startsWith("path=")) {
                return kv.removePrefix("path=")
            }
        }
        return null
    }
}
