package com.amresalehin.emregallery.files

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.PriorityQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.UUID
import android.content.pm.ApplicationInfo
import android.os.Environment
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.zip.CRC32
import java.util.zip.GZIPInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlin.coroutines.coroutineContext

@Immutable
data class ZipEntryInfo(
    val name: String,
    val isDirectory: Boolean,
    val compressedSize: Long,
    val uncompressedSize: Long,
    val lastModifiedMillis: Long
)

@Immutable
data class DuplicateGroup(
    val sha256: String,
    val sizeBytes: Long,
    val files: List<FileEntry>
) {
    val reclaimableBytes: Long
        get() = if (files.size > 1) sizeBytes * (files.size - 1) else 0L
}

@Immutable
data class CategoryStorageStat(
    val category: FileCategory,
    val fileCount: Int,
    val totalBytes: Long
)

@Immutable
data class StorageAnalysisReport(
    val totalScannedFiles: Int,
    val totalScannedBytes: Long,
    val categories: List<CategoryStorageStat>,
    val largestFiles: List<FileEntry>,
    val largestFolders: List<Pair<String, Long>>
)

enum class BatchRenameCase(val label: String) {
    NONE("Keep case"),
    LOWER("lowercase"),
    UPPER("UPPERCASE"),
    TITLE("Title Case")
}

@Immutable
data class BatchRenameOptions(
    val prefix: String = "",
    val suffix: String = "",
    val findText: String = "",
    val replaceText: String = "",
    val useNumbering: Boolean = false,
    val startNumber: Int = 1,
    val padDigits: Int = 3,
    val useRegex: Boolean = false,
    val caseTransform: BatchRenameCase = BatchRenameCase.NONE,
    val customExtension: String = ""
)

@Immutable
data class InstalledAppItem(
    val appName: String,
    val packageName: String,
    val versionName: String,
    val isSystemApp: Boolean,
    val apkSizeBytes: Long,
    val sourceApkPath: String,
    val splitApkPaths: List<String> = emptyList()
)

@Immutable
data class BatchRenamePreviewItem(
    val originalEntry: FileEntry,
    val newName: String,
    val hasConflict: Boolean
)

@Immutable
data class MultiHashResult(
    val md5: String,
    val sha1: String,
    val sha256: String,
    val sha512: String,
    val crc32: String = ""
) {
    fun matchesChecksum(rawInput: String): String? {
        val clean = rawInput.trim().lowercase(Locale.ROOT)
        if (clean.isEmpty()) return null
        return when (clean) {
            md5.lowercase(Locale.ROOT) -> "MD5"
            sha1.lowercase(Locale.ROOT) -> "SHA-1"
            sha256.lowercase(Locale.ROOT) -> "SHA-256"
            sha512.lowercase(Locale.ROOT) -> "SHA-512"
            crc32.lowercase(Locale.ROOT) -> if (crc32.isNotEmpty()) "CRC32" else null
            else -> null
        }
    }
}

@Immutable
data class ApkInfo(
    val appName: String,
    val packageName: String,
    val versionName: String,
    val versionCode: Long,
    val minSdk: Int,
    val targetSdk: Int,
    val permissions: List<String>,
    val fileSizeBytes: Long
)

@Immutable
data class TrashedFileItem(
    val id: String,
    val originalPath: String,
    val originalName: String,
    val trashedPath: String,
    val deletedAtMillis: Long,
    val sizeBytes: Long,
    val isDirectory: Boolean
)

/**
 * Advanced file-management tools engine: archive inspection/extraction (ZIP, TAR, GZIP),
 * duplicate finder, storage analyzer, batch rename, multi-hash checksums, APK inspection,
 * and a safe local Recycle Bin.
 */
object FileExplorerToolsEngine {

    private const val TRASH_DIR_NAME = "eye_files_trash"
    private const val TRASH_MANIFEST_NAME = "manifest.json"
    private const val TAR_BLOCK_SIZE = 512
    private const val MAX_LARGEST_FILES = 25
    private const val MAX_LARGEST_FOLDERS = 15

    private val trashLock = Any()

    private data class StorageToolSnapshot(
        val report: StorageAnalysisReport,
        val filesBySize: Map<Long, List<File>>,
        val emptyFolders: List<FileEntry>,
        val duplicateGroupsByMinimumSize: MutableMap<Long, List<DuplicateGroup>> = HashMap()
    )

    // Analyzer, Duplicate Finder, and Empty Folder Cleaner share one root traversal.
    // Keep snapshots for the process lifetime and invalidate them after mutations or resume.
    private val storageToolSnapshots = ConcurrentHashMap<String, StorageToolSnapshot>()
    private val storageToolScanMutex = Mutex()
    private val duplicateHashMutex = Mutex()
    private val installedAppsCache = ConcurrentHashMap<Boolean, List<InstalledAppItem>>()

    fun invalidateToolScanCache(rootPath: String? = null) {
        if (rootPath.isNullOrBlank()) {
            storageToolSnapshots.clear()
        } else {
            val canonicalRoot = runCatching { File(rootPath).canonicalPath }
                .getOrDefault(File(rootPath).absolutePath)
            storageToolSnapshots.keys.removeAll { key ->
                val cachedRoot = key.substringBefore('|')
                cachedRoot == canonicalRoot || cachedRoot.startsWith(canonicalRoot + File.separator)
            }
        }
        installedAppsCache.clear()
    }

    suspend fun prewarmStorageTools(rootPath: String, showHidden: Boolean = false) {
        val snapshot = storageToolSnapshot(rootPath, showHidden)
        duplicateGroupsFor(snapshot, minSizeBytes = 1024L)
    }

    private fun emptyStorageToolSnapshot(): StorageToolSnapshot = StorageToolSnapshot(
        report = StorageAnalysisReport(
            totalScannedFiles = 0,
            totalScannedBytes = 0L,
            categories = emptyList(),
            largestFiles = emptyList(),
            largestFolders = emptyList()
        ),
        filesBySize = emptyMap(),
        emptyFolders = emptyList()
    )

    private suspend fun storageToolSnapshot(
        rootPath: String,
        showHidden: Boolean
    ): StorageToolSnapshot {
        val root = File(rootPath)
        if (!root.exists() || !root.isDirectory) return emptyStorageToolSnapshot()
        val canonicalRoot = runCatching { root.canonicalPath }.getOrNull()
            ?: return emptyStorageToolSnapshot()
        val key = "$canonicalRoot|$showHidden"
        storageToolSnapshots[key]?.let { return it }

        return storageToolScanMutex.withLock {
            storageToolSnapshots[key]?.let { return@withLock it }
            val built = buildStorageToolSnapshot(root, canonicalRoot, showHidden)
            storageToolSnapshots[key] = built
            built
        }
    }

    private suspend fun buildStorageToolSnapshot(
        root: File,
        canonicalRoot: String,
        showHidden: Boolean
    ): StorageToolSnapshot {
        var totalFiles = 0
        var totalBytes = 0L
        val categoryCounts = HashMap<FileCategory, Int>()
        val categoryBytes = HashMap<FileCategory, Long>()
        val directFolderBytes = HashMap<String, Long>()
        val topFilesHeap = PriorityQueue<FileEntry>(
            MAX_LARGEST_FILES + 1,
            compareBy { it.sizeBytes }
        )
        val filesBySize = HashMap<Long, MutableList<File>>()
        val emptyFolders = ArrayList<FileEntry>()
        val visitedDirs = HashSet<String>().apply { add(canonicalRoot) }
        val stack = ArrayDeque<Pair<File, String?>>()
        stack.addLast(root to null)

        while (stack.isNotEmpty()) {
            coroutineContext.ensureActive()
            val (currentDir, topLevelFolder) = stack.removeFirst()
            val isRoot = currentDir.absolutePath == root.absolutePath
            val children = currentDir.listFiles() ?: continue

            if (!isRoot && children.isEmpty()) {
                emptyFolders += FileExplorerEngine.toFileEntry(
                    currentDir,
                    computeChildCount = false
                )
            }

            for (child in children) {
                coroutineContext.ensureActive()
                if (!showHidden && child.name.startsWith(".")) continue
                if (child.isDirectory) {
                    if (shouldSkipSystemDir(child)) continue
                    val canonical = runCatching { child.canonicalPath }.getOrNull() ?: continue
                    if (visitedDirs.add(canonical)) {
                        val folderTag = if (isRoot) child.absolutePath else topLevelFolder
                        if (isRoot) directFolderBytes.putIfAbsent(child.absolutePath, 0L)
                        stack.addLast(child to folderTag)
                    }
                    continue
                }
                if (!child.isFile) continue

                val entry = FileExplorerEngine.toFileEntry(child, computeChildCount = false)
                val size = entry.sizeBytes.coerceAtLeast(0L)
                totalFiles++
                totalBytes += size
                categoryCounts[entry.category] = (categoryCounts[entry.category] ?: 0) + 1
                categoryBytes[entry.category] = (categoryBytes[entry.category] ?: 0L) + size
                filesBySize.getOrPut(size) { ArrayList() }.add(child)

                if (topLevelFolder != null) {
                    directFolderBytes[topLevelFolder] =
                        (directFolderBytes[topLevelFolder] ?: 0L) + size
                }
                if (topFilesHeap.size < MAX_LARGEST_FILES) {
                    topFilesHeap.offer(entry)
                } else if (size > (topFilesHeap.peek()?.sizeBytes ?: Long.MAX_VALUE)) {
                    topFilesHeap.poll()
                    topFilesHeap.offer(entry)
                }
            }
        }

        val categoryStats = categoryCounts.keys.map { category ->
            CategoryStorageStat(
                category = category,
                fileCount = categoryCounts[category] ?: 0,
                totalBytes = categoryBytes[category] ?: 0L
            )
        }.sortedByDescending { it.totalBytes }

        val report = StorageAnalysisReport(
            totalScannedFiles = totalFiles,
            totalScannedBytes = totalBytes,
            categories = categoryStats,
            largestFiles = topFilesHeap.toList().sortedByDescending { it.sizeBytes },
            largestFolders = directFolderBytes.entries
                .sortedByDescending { it.value }
                .take(MAX_LARGEST_FOLDERS)
                .map { it.key to it.value }
        )
        return StorageToolSnapshot(
            report = report,
            filesBySize = filesBySize.mapValues { (_, files) -> files.toList() },
            emptyFolders = emptyFolders.sortedBy { it.path.lowercase(Locale.ROOT) }
        )
    }

    private suspend fun duplicateGroupsFor(
        snapshot: StorageToolSnapshot,
        minSizeBytes: Long
    ): List<DuplicateGroup> {
        val threshold = minSizeBytes.coerceAtLeast(0L)
        synchronized(snapshot.duplicateGroupsByMinimumSize) {
            snapshot.duplicateGroupsByMinimumSize[threshold]?.let { return it }
        }
        return duplicateHashMutex.withLock {
            synchronized(snapshot.duplicateGroupsByMinimumSize) {
                snapshot.duplicateGroupsByMinimumSize[threshold]?.let { return@withLock it }
            }
            val duplicateGroups = ArrayList<DuplicateGroup>()
            for ((size, candidates) in snapshot.filesBySize) {
                if (size < threshold || candidates.size < 2) continue
                val byHash = HashMap<String, MutableList<File>>()
                for (file in candidates) {
                    coroutineContext.ensureActive()
                    val hash = FileExplorerEngine.computeSha256(file) ?: continue
                    byHash.getOrPut(hash) { ArrayList() }.add(file)
                }
                for ((hash, groupFiles) in byHash) {
                    if (groupFiles.size < 2) continue
                    val entries = groupFiles.map {
                        FileExplorerEngine.toFileEntry(it, computeChildCount = false)
                    }.sortedBy { it.path.lowercase(Locale.ROOT) }
                    duplicateGroups += DuplicateGroup(
                        sha256 = hash,
                        sizeBytes = size,
                        files = entries
                    )
                }
            }
            val result = duplicateGroups.sortedWith(
                compareByDescending<DuplicateGroup> { it.reclaimableBytes }
                    .thenByDescending { it.sizeBytes }
            )
            synchronized(snapshot.duplicateGroupsByMinimumSize) {
                snapshot.duplicateGroupsByMinimumSize[threshold] = result
            }
            result
        }
    }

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
            val cleanName = sanitizeName(strippedName).ifBlank { "extracted_file" }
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
                        BufferedOutputStream(FileOutputStream(outFile)).use { bos ->
                            var remaining = size
                            while (remaining > 0L) {
                                val toRead = minOf(copyBuffer.size.toLong(), remaining).toInt()
                                val n = input.read(copyBuffer, 0, toRead)
                                if (n <= 0) break
                                bos.write(copyBuffer, 0, n)
                                remaining -= n
                            }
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

    // -------------------------------------------------------------------------
    // Duplicate Finder (2-Phase: Size Grouping -> SHA-256 Collision Check)
    // -------------------------------------------------------------------------

    suspend fun findDuplicates(
        rootPath: String,
        showHidden: Boolean,
        minSizeBytes: Long = 1024L
    ): List<DuplicateGroup> {
        val snapshot = storageToolSnapshot(rootPath, showHidden)
        return duplicateGroupsFor(snapshot, minSizeBytes)
    }

    suspend fun analyzeStorage(
        rootPath: String,
        showHidden: Boolean
    ): StorageAnalysisReport = storageToolSnapshot(rootPath, showHidden).report

    // -------------------------------------------------------------------------
    // Batch Rename
    // -------------------------------------------------------------------------

    fun previewBatchRename(
        entries: List<FileEntry>,
        options: BatchRenameOptions
    ): List<BatchRenamePreviewItem> {
        if (entries.isEmpty()) return emptyList()

        val digits = options.padDigits.coerceIn(1, 10)
        val sourcePathsLower = entries.map { it.path.lowercase(Locale.ROOT) }.toSet()

        val dateFmt = SimpleDateFormat("yyyyMMdd", Locale.US)
        val compiledRegex = if (options.useRegex && options.findText.isNotEmpty()) {
            runCatching { Regex(options.findText) }.getOrNull()
        } else {
            null
        }
        val cleanExtOverride = options.customExtension.trim().trimStart('.')

        val rawCandidates = entries.mapIndexed { index, entry ->
            val (baseName, originalExtWithDot) = splitNameAndExtension(entry.name, entry.isDirectory)
            val dateToken = dateFmt.format(Date(entry.lastModifiedMillis.takeIf { it > 0L } ?: System.currentTimeMillis()))
            val resolvedPrefix = options.prefix.replace("{date}", dateToken)
            val resolvedSuffix = options.suffix.replace("{date}", dateToken)
            val resolvedReplace = options.replaceText.replace("{date}", dateToken)

            val replaced = when {
                options.findText.isEmpty() -> baseName
                options.useRegex -> if (compiledRegex != null) {
                    runCatching { baseName.replace(compiledRegex, resolvedReplace) }.getOrDefault(baseName)
                } else {
                    baseName
                }
                else -> baseName.replace(options.findText, resolvedReplace)
            }
            val withAffixes = "$resolvedPrefix$replaced$resolvedSuffix"
            val withNumbering = if (options.useNumbering) {
                val num = (options.startNumber + index).toString().padStart(digits, '0')
                if (withAffixes.isEmpty()) num else "${withAffixes}_$num"
            } else {
                withAffixes
            }
            val caseAdjusted = when (options.caseTransform) {
                BatchRenameCase.NONE -> withNumbering
                BatchRenameCase.LOWER -> withNumbering.lowercase(Locale.ROOT)
                BatchRenameCase.UPPER -> withNumbering.uppercase(Locale.ROOT)
                BatchRenameCase.TITLE -> withNumbering.split(Regex("(?<=[\\s_\\-.])")).joinToString("") { part ->
                    part.replaceFirstChar { ch -> if (ch.isLowerCase()) ch.titlecase(Locale.ROOT) else ch.toString() }
                }
            }
            val finalExtWithDot = if (!entry.isDirectory && cleanExtOverride.isNotEmpty()) {
                ".$cleanExtOverride"
            } else {
                originalExtWithDot
            }
            val sanitizedBase = sanitizeName(caseAdjusted)
            val candidateName = "$sanitizedBase$finalExtWithDot".trim()
            val parentPath = File(entry.path).parent ?: ""
            Triple(entry, candidateName, parentPath)
        }

        val targetKeyCounts = HashMap<String, Int>()
        for ((_, newName, parentPath) in rawCandidates) {
            val key = "${parentPath.lowercase(Locale.ROOT)}/${newName.lowercase(Locale.ROOT)}"
            targetKeyCounts[key] = (targetKeyCounts[key] ?: 0) + 1
        }

        return rawCandidates.map { (entry, newName, parentPath) ->
            val key = "${parentPath.lowercase(Locale.ROOT)}/${newName.lowercase(Locale.ROOT)}"
            val isInvalid = newName.isBlank() || newName == "." || newName == ".."
            val duplicateInBatch = (targetKeyCounts[key] ?: 0) > 1
            val targetFile = File(parentPath, newName)
            val targetPathLower = targetFile.absolutePath.lowercase(Locale.ROOT)
            val collidesOnDisk = !isInvalid &&
                targetFile.exists() &&
                targetPathLower !in sourcePathsLower

            BatchRenamePreviewItem(
                originalEntry = entry,
                newName = newName,
                hasConflict = isInvalid || duplicateInBatch || collidesOnDisk
            )
        }
    }

    fun executeBatchRename(previews: List<BatchRenamePreviewItem>): FileOperationResult {
        if (previews.isEmpty()) {
            return FileOperationResult(0, 0, "No items to rename")
        }

        var failureCount = 0
        var successCount = 0
        val affectedPaths = mutableListOf<String>()

        data class PendingRename(
            val source: File,
            val temp: File,
            val target: File
        )

        val staged = mutableListOf<PendingRename>()
        val batchToken = UUID.randomUUID().toString().take(8)

        // Phase 1: Stage valid renames to temporary names to support swap/chain renames safely
        for ((index, item) in previews.withIndex()) {
            if (item.hasConflict || item.newName.isBlank()) {
                failureCount++
                continue
            }
            val source = File(item.originalEntry.path)
            if (!source.exists()) {
                failureCount++
                continue
            }
            if (source.name == item.newName) {
                successCount++
                continue
            }
            val parent = source.parentFile
            if (parent == null) {
                failureCount++
                continue
            }
            val target = File(parent, sanitizeName(item.newName))
            val temp = File(parent, ".eye_rename_${batchToken}_$index")
            if (source.renameTo(temp)) {
                staged.add(PendingRename(source = source, temp = temp, target = target))
            } else {
                failureCount++
            }
        }

        // Phase 2: Move staged temp files to their final destinations
        for (pending in staged) {
            if (pending.temp.renameTo(pending.target)) {
                successCount++
                affectedPaths.add(pending.source.absolutePath)
                affectedPaths.add(pending.target.absolutePath)
            } else {
                // Roll back to original name if final rename fails
                runCatching { pending.temp.renameTo(pending.source) }
                failureCount++
            }
        }

        val message = when {
            failureCount == 0 -> "Renamed $successCount ${if (successCount == 1) "item" else "items"}"
            successCount == 0 -> "Batch rename failed ($failureCount ${if (failureCount == 1) "conflict" else "conflicts"})"
            else -> "Renamed $successCount, skipped/failed $failureCount"
        }
        return FileOperationResult(successCount, failureCount, message, affectedPaths)
    }

    // -------------------------------------------------------------------------
    // Multi-Hash Checksums (Single Streaming Pass)
    // -------------------------------------------------------------------------

    fun computeAllHashes(file: File): MultiHashResult? {
        if (!file.exists() || !file.isFile) return null
        return runCatching {
            val md5 = MessageDigest.getInstance("MD5")
            val sha1 = MessageDigest.getInstance("SHA-1")
            val sha256 = MessageDigest.getInstance("SHA-256")
            val sha512 = MessageDigest.getInstance("SHA-512")
            val crc32 = CRC32()

            BufferedInputStream(FileInputStream(file)).use { bis ->
                val buf = ByteArray(32 * 1024)
                var read = bis.read(buf)
                while (read > 0) {
                    md5.update(buf, 0, read)
                    sha1.update(buf, 0, read)
                    sha256.update(buf, 0, read)
                    sha512.update(buf, 0, read)
                    crc32.update(buf, 0, read)
                    read = bis.read(buf)
                }
            }

            MultiHashResult(
                md5 = md5.digest().toHexString(),
                sha1 = sha1.digest().toHexString(),
                sha256 = sha256.digest().toHexString(),
                sha512 = sha512.digest().toHexString(),
                crc32 = String.format(Locale.US, "%08x", crc32.value)
            )
        }.getOrNull()
    }

    // -------------------------------------------------------------------------
    // APK Inspection (API 26–36 Safe)
    // -------------------------------------------------------------------------

    fun inspectApk(context: Context, apkPath: String): ApkInfo? {
        val apkFile = File(apkPath)
        if (!apkFile.exists() || !apkFile.isFile) return null
        return runCatching {
            val pm = context.packageManager
            val packageInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(
                    apkPath,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(apkPath, PackageManager.GET_PERMISSIONS)
            } ?: return null

            val appInfo = packageInfo.applicationInfo
            val appName = if (appInfo != null) {
                appInfo.sourceDir = apkPath
                appInfo.publicSourceDir = apkPath
                runCatching { appInfo.loadLabel(pm).toString() }
                    .getOrNull()
                    ?.takeIf { it.isNotBlank() }
                    ?: apkFile.nameWithoutExtension
            } else {
                apkFile.nameWithoutExtension
            }

            val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                packageInfo.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                packageInfo.versionCode.toLong()
            }

            val permissions = packageInfo.requestedPermissions?.toList().orEmpty()

            ApkInfo(
                appName = appName,
                packageName = packageInfo.packageName ?: "",
                versionName = packageInfo.versionName ?: "",
                versionCode = versionCode,
                minSdk = appInfo?.minSdkVersion ?: 0,
                targetSdk = appInfo?.targetSdkVersion ?: 0,
                permissions = permissions,
                fileSizeBytes = apkFile.length()
            )
        }.getOrNull()
    }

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

    private fun splitNameAndExtension(name: String, isDirectory: Boolean): Pair<String, String> {
        if (isDirectory) return name to ""
        val dotIndex = name.lastIndexOf('.')
        return if (dotIndex > 0) {
            name.substring(0, dotIndex) to name.substring(dotIndex)
        } else {
            name to ""
        }
    }

    private fun shouldSkipSystemDir(dir: File): Boolean {
        val abs = dir.absolutePath
        return abs.endsWith("/Android/data") || abs.endsWith("/Android/obb")
    }

    private fun sanitizeName(raw: String): String =
        raw.trim().replace("/", "").replace("\\", "")

    private fun ByteArray.toHexString(): String =
        joinToString("") { "%02x".format(Locale.US, it) }

    // -------------------------------------------------------------------------
    // Empty Folder Cleaner
    // -------------------------------------------------------------------------

    suspend fun findEmptyFolders(rootPath: String, includeHidden: Boolean = false): List<FileEntry> =
        storageToolSnapshot(rootPath, includeHidden).emptyFolders

    // -------------------------------------------------------------------------
    // Installed Apps Browser & APK / Split-Bundle Backup
    // -------------------------------------------------------------------------

    fun listInstalledApps(
        context: Context,
        includeSystemApps: Boolean = false,
        forceRefresh: Boolean = false
    ): List<InstalledAppItem> {
        if (!forceRefresh) installedAppsCache[includeSystemApps]?.let { return it }
        val pm = context.packageManager
        val apps = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.getInstalledApplications(0)
            }
        }.getOrDefault(emptyList())

        val result = apps.mapNotNull { appInfo ->
            val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            if (!includeSystemApps && isSystem) return@mapNotNull null
            val sourcePath = appInfo.publicSourceDir ?: appInfo.sourceDir ?: return@mapNotNull null
            val sourceFile = File(sourcePath)
            if (!sourceFile.exists()) return@mapNotNull null
            val splitPaths = appInfo.splitPublicSourceDirs?.toList()
                ?: appInfo.splitSourceDirs?.toList()
                ?: emptyList()
            val totalSize = runCatching { sourceFile.length() }.getOrDefault(0L) +
                splitPaths.sumOf { runCatching { File(it).length() }.getOrDefault(0L) }
            val label = runCatching { appInfo.loadLabel(pm).toString() }.getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: appInfo.packageName
            val versionName = runCatching {
                val pInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getPackageInfo(appInfo.packageName, PackageManager.PackageInfoFlags.of(0L))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getPackageInfo(appInfo.packageName, 0)
                }
                pInfo.versionName ?: ""
            }.getOrDefault("")

            InstalledAppItem(
                appName = label,
                packageName = appInfo.packageName,
                versionName = versionName,
                isSystemApp = isSystem,
                apkSizeBytes = totalSize,
                sourceApkPath = sourcePath,
                splitApkPaths = splitPaths
            )
        }.sortedBy { it.appName.lowercase(Locale.ROOT) }
        installedAppsCache[includeSystemApps] = result
        return result
    }

    fun backupInstalledAppApk(app: InstalledAppItem, destinationDirPath: String): FileOperationResult {
        val destDir = File(destinationDirPath)
        if (!destDir.exists() && !destDir.mkdirs()) {
            return FileOperationResult(0, 1, "Backup folder is unavailable")
        }
        val safeBase = sanitizeName("${app.appName}_${app.versionName.ifBlank { "apk" }}")
            .replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val sourceFile = File(app.sourceApkPath)
        if (!sourceFile.exists()) {
            return FileOperationResult(0, 1, "Source APK is inaccessible")
        }

        return runCatching {
            if (app.splitApkPaths.isEmpty()) {
                val target = FileExplorerEngine.resolveNonConflictingTarget(destDir, "$safeBase.apk", isDirectory = false)
                sourceFile.inputStream().use { input ->
                    target.outputStream().use { output ->
                        input.copyTo(output, bufferSize = 32 * 1024)
                    }
                }
                FileOperationResult(1, 0, "Backed up ${target.name}", listOf(target.absolutePath))
            } else {
                val target = FileExplorerEngine.resolveNonConflictingTarget(destDir, "$safeBase.apks", isDirectory = false)
                ZipOutputStream(BufferedOutputStream(FileOutputStream(target))).use { zos ->
                    val allApks = listOf(sourceFile) + app.splitApkPaths.map { File(it) }.filter { it.exists() }
                    for (apk in allApks) {
                        zos.putNextEntry(ZipEntry(apk.name))
                        BufferedInputStream(FileInputStream(apk)).use { bis ->
                            bis.copyTo(zos, bufferSize = 32 * 1024)
                        }
                        zos.closeEntry()
                    }
                }
                FileOperationResult(1, 0, "Backed up split bundle ${target.name}", listOf(target.absolutePath))
            }
        }.getOrElse {
            FileOperationResult(0, 1, "APK backup failed: ${it.message}")
        }
    }

    // -------------------------------------------------------------------------
    // Portable AES-256-GCM File Encryption / Decryption (.emreenc)
    const val ENCRYPTED_EXTENSION = ".emreenc"
    // -------------------------------------------------------------------------

    private val ENC_MAGIC = byteArrayOf('E'.code.toByte(), 'M'.code.toByte(), 'R'.code.toByte(), 'E'.code.toByte(), 'E'.code.toByte(), '1'.code.toByte())
    private const val ENC_SALT_BYTES = 16
    private const val ENC_IV_BYTES = 12
    private const val ENC_PBKDF2_ITERATIONS = 100_000

    fun encryptFileWithPassphrase(sourcePath: String, passphrase: String): FileOperationResult {
        if (passphrase.length < 4) {
            return FileOperationResult(0, 1, "Passphrase must be at least 4 characters")
        }
        val source = File(sourcePath)
        if (!source.exists() || !source.isFile) {
            return FileOperationResult(0, 1, "Source file not found")
        }
        val parent = source.parentFile ?: return FileOperationResult(0, 1, "Invalid parent folder")
        val target = FileExplorerEngine.resolveNonConflictingTarget(parent, "${source.name}.emreenc", isDirectory = false)
        return runCatching {
            val rng = SecureRandom()
            val salt = ByteArray(ENC_SALT_BYTES).also { rng.nextBytes(it) }
            val iv = ByteArray(ENC_IV_BYTES).also { rng.nextBytes(it) }
            val key = deriveAesKey(passphrase, salt)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
            val plaintext = source.readBytes()
            val ciphertext = cipher.doFinal(plaintext)
            FileOutputStream(target).use { fos ->
                fos.write(ENC_MAGIC)
                fos.write(salt)
                fos.write(iv)
                fos.write(ciphertext)
                fos.flush()
            }
            FileOperationResult(1, 0, "Encrypted to ${target.name}", listOf(target.absolutePath))
        }.getOrElse {
            runCatching { target.delete() }
            FileOperationResult(0, 1, "Encryption failed: ${it.message}")
        }
    }

    fun decryptFileWithPassphrase(sourcePath: String, passphrase: String): FileOperationResult {
        if (passphrase.isEmpty()) {
            return FileOperationResult(0, 1, "Passphrase is required")
        }
        val source = File(sourcePath)
        if (!source.exists() || !source.isFile) {
            return FileOperationResult(0, 1, "Encrypted file not found")
        }
        val parent = source.parentFile ?: return FileOperationResult(0, 1, "Invalid parent folder")
        val rawName = if (source.name.endsWith(".emreenc", ignoreCase = true)) {
            source.name.dropLast(".emreenc".length).ifBlank { "decrypted_file" }
        } else {
            "${source.name}.decrypted"
        }
        val target = FileExplorerEngine.resolveNonConflictingTarget(parent, rawName, isDirectory = false)
        return runCatching {
            val allBytes = source.readBytes()
            val headerLen = ENC_MAGIC.size + ENC_SALT_BYTES + ENC_IV_BYTES
            if (allBytes.size <= headerLen) error("File is not a valid encrypted archive")
            for (i in ENC_MAGIC.indices) {
                if (allBytes[i] != ENC_MAGIC[i]) error("Unsupported encrypted file format")
            }
            val salt = allBytes.copyOfRange(ENC_MAGIC.size, ENC_MAGIC.size + ENC_SALT_BYTES)
            val iv = allBytes.copyOfRange(ENC_MAGIC.size + ENC_SALT_BYTES, headerLen)
            val ciphertext = allBytes.copyOfRange(headerLen, allBytes.size)
            val key = deriveAesKey(passphrase, salt)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            val plaintext = cipher.doFinal(ciphertext)
            FileOutputStream(target).use { fos ->
                fos.write(plaintext)
                fos.flush()
            }
            FileOperationResult(1, 0, "Decrypted to ${target.name}", listOf(target.absolutePath))
        }.getOrElse {
            runCatching { target.delete() }
            FileOperationResult(0, 1, "Decryption failed (wrong passphrase or corrupted file)")
        }
    }

    private fun deriveAesKey(passphrase: String, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, ENC_PBKDF2_ITERATIONS, 256)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val keyBytes = factory.generateSecret(spec).encoded
        return SecretKeySpec(keyBytes, "AES")
    }

}
