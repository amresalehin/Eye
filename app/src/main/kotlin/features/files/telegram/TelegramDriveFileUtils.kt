package com.amresalehin.emre.files.telegram

import android.content.Context
import android.webkit.MimeTypeMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import kotlin.math.log10
import kotlin.math.pow

/**
 * Scoped storage paths, >2 GB file split/merge utilities, caption tag parsers,
 * and formatting helpers for Emre Telegram Drive.
 *
 * All cache and TDLib directories are strictly scoped under dedicated subdirectories
 * so Telegram Drive cache cleanups never touch Emre's AI models, databases, or caches.
 */
object TelegramDriveFileUtils {
    const val MAX_FILE_SIZE = 2000L * 1024L * 1024L // 2,000 MiB safe limit under Telegram 2 GB cap
    private const val IO_BUFFER_SIZE = 1024 * 1024 // 1 MiB streaming buffer

    data class SplitMetadata(
        val groupId: String,
        val partIndex: Int,
        val totalParts: Int,
        val originalName: String
    )

    const val PREVIEW_CACHE_MAX_BYTES = 150L * 1024L * 1024L // 150 MiB LRU cap for decrypted/merged previews
    const val PREVIEW_CACHE_MAX_AGE_MS = 24L * 60L * 60L * 1000L // 24 hours
    const val ORPHAN_TEMP_MAX_AGE_MS = 30L * 60L * 1000L // 30 minutes

    fun scopedTdlibDir(context: Context): File =
        File(context.applicationContext.filesDir, "tdlib").apply { mkdirs() }

    fun scopedTdlibFilesDir(context: Context): File =
        File(scopedTdlibDir(context), "files").apply { mkdirs() }

    fun scopedCacheDir(context: Context): File =
        File(context.applicationContext.cacheDir, "telegram_drive").apply { mkdirs() }

    fun scopedStagingDir(context: Context): File =
        File(scopedCacheDir(context), "staging").apply { mkdirs() }

    fun scopedUploadPartsDir(context: Context): File =
        File(scopedCacheDir(context), "upload_parts").apply { mkdirs() }

    fun scopedPreviewDir(context: Context): File =
        File(scopedCacheDir(context), "preview").apply { mkdirs() }

    /**
     * Enforces an LRU + TTL cap on a scoped cache directory so decrypted previews and
     * merged split files can never accumulate unboundedly.
     */
    fun pruneDirectoryByLru(
        dir: File,
        maxBytes: Long,
        maxAgeMs: Long,
        protectedPaths: Set<String> = emptySet(),
        nowMs: Long = System.currentTimeMillis()
    ): Long {
        if (!dir.exists() || !dir.isDirectory) return 0L
        val canonicalProtected = protectedPaths.mapNotNull { runCatching { File(it).canonicalPath }.getOrNull() }.toSet()
        val files = dir.walkTopDown()
            .filter { it.isFile }
            .filter { f ->
                val canon = runCatching { f.canonicalPath }.getOrNull()
                canon == null || canon !in canonicalProtected
            }
            .toMutableList()
        var reclaimed = 0L

        // Pass 1: Evict expired files older than maxAgeMs
        if (maxAgeMs > 0L) {
            val iter = files.iterator()
            while (iter.hasNext()) {
                val f = iter.next()
                if (nowMs - f.lastModified() > maxAgeMs) {
                    val len = f.length()
                    if (runCatching { f.delete() }.getOrDefault(false)) {
                        reclaimed += len
                        iter.remove()
                    }
                }
            }
        }

        // Pass 2: Evict oldest files until total size <= maxBytes
        var total = files.sumOf { it.length() }
        if (maxBytes >= 0L && total > maxBytes) {
            files.sortBy { it.lastModified() }
            for (f in files) {
                if (total <= maxBytes) break
                val len = f.length()
                if (runCatching { f.delete() }.getOrDefault(false)) {
                    total -= len
                    reclaimed += len
                }
            }
        }
        return reclaimed
    }

    /**
     * Sweeps orphaned upload staging files (`stage_*`, `share_*`), temporary encrypted
     * upload files (`enc_*`), and abandoned `.tdpart` chunks that are not part of any
     * currently active transfer.
     */
    fun sweepOrphanTempFiles(
        context: Context,
        activePaths: Set<String> = emptySet(),
        maxAgeMs: Long = ORPHAN_TEMP_MAX_AGE_MS,
        nowMs: Long = System.currentTimeMillis()
    ): Long {
        val canonicalActive = activePaths.mapNotNull { runCatching { File(it).canonicalPath }.getOrNull() }.toSet()
        var reclaimed = 0L

        fun cleanDir(dir: File, onlyTempPrefixes: Boolean) {
            if (!dir.exists() || !dir.isDirectory) return
            dir.listFiles()?.forEach { f ->
                if (!f.isFile) return@forEach
                if (onlyTempPrefixes &&
                    !f.name.startsWith("stage_") &&
                    !f.name.startsWith("share_") &&
                    !f.name.startsWith("enc_") &&
                    !f.name.endsWith(".tdpart")
                ) return@forEach
                val canon = runCatching { f.canonicalPath }.getOrNull()
                if (canon != null && canon in canonicalActive) return@forEach
                if (maxAgeMs <= 0L || nowMs - f.lastModified() >= maxAgeMs) {
                    val len = f.length()
                    if (runCatching { f.delete() }.getOrDefault(false)) {
                        reclaimed += len
                    }
                }
            }
        }

        cleanDir(scopedStagingDir(context), onlyTempPrefixes = false)
        cleanDir(scopedUploadPartsDir(context), onlyTempPrefixes = false)
        cleanDir(scopedCacheDir(context), onlyTempPrefixes = true)
        return reclaimed
    }

    /**
     * Clears scoped temporary caches cleanly, including root `stage_*`/`share_*`/`enc_*`
     * files that previous cache-clear passes could leave behind.
     */
    fun clearScopedTempCache(
        context: Context,
        clearPreview: Boolean,
        clearStagingAndParts: Boolean,
        activePaths: Set<String> = emptySet()
    ): Long {
        val canonicalActive = activePaths.mapNotNull { runCatching { File(it).canonicalPath }.getOrNull() }.toSet()
        var reclaimed = 0L
        if (clearPreview) {
            reclaimed += pruneDirectoryByLru(
                dir = scopedPreviewDir(context),
                maxBytes = 0L,
                maxAgeMs = 0L,
                protectedPaths = canonicalActive
            )
        }
        if (clearStagingAndParts) {
            reclaimed += sweepOrphanTempFiles(
                context = context,
                activePaths = canonicalActive,
                maxAgeMs = 0L
            )
        }
        return reclaimed
    }

    fun isPreviewCachePath(context: Context, path: String): Boolean {
        if (path.isBlank()) return false
        val previewRoot = runCatching { scopedPreviewDir(context).canonicalPath }.getOrNull()
        val tdlibRoot = runCatching { scopedTdlibDir(context).canonicalPath }.getOrNull()
        val target = runCatching { File(path).canonicalPath }.getOrNull() ?: return false
        return (previewRoot != null && target.startsWith(previewRoot)) ||
            (tdlibRoot != null && target.startsWith(tdlibRoot))
    }

    suspend fun splitFile(
        outputDir: File,
        sourceFile: File,
        chunkSize: Long = MAX_FILE_SIZE,
        onProgress: (Float) -> Unit = {}
    ): List<File> = withContext(Dispatchers.IO) {
        require(chunkSize > 0L) { "chunkSize must be positive" }
        outputDir.mkdirs()

        val parts = mutableListOf<File>()
        val buffer = ByteArray(IO_BUFFER_SIZE)
        val totalSize = sourceFile.length()
        var totalRead = 0L
        var lastReported = -1f
        var fos: FileOutputStream? = null

        try {
            FileInputStream(sourceFile).use { fis ->
                var partIndex = 1
                var bytesInPart = 0L
                var currentPart = createTempPartFile(outputDir, sourceFile.name, partIndex)
                fos = FileOutputStream(currentPart)
                parts.add(currentPart)

                var read = fis.read(buffer)
                while (read != -1) {
                    var offset = 0
                    var remaining = read
                    while (remaining > 0) {
                        val spaceLeft = chunkSize - bytesInPart
                        if (spaceLeft <= 0L) {
                            fos?.close()
                            partIndex++
                            bytesInPart = 0L
                            currentPart = createTempPartFile(outputDir, sourceFile.name, partIndex)
                            fos = FileOutputStream(currentPart)
                            parts.add(currentPart)
                        }
                        val toWrite = minOf(remaining.toLong(), chunkSize - bytesInPart).toInt()
                        fos?.write(buffer, offset, toWrite)
                        offset += toWrite
                        remaining -= toWrite
                        bytesInPart += toWrite
                    }

                    totalRead += read
                    if (totalSize > 0L) {
                        val progress = (totalRead.toFloat() / totalSize.toFloat()).coerceIn(0f, 1f)
                        if (progress - lastReported >= 0.02f || progress >= 1f) {
                            onProgress(progress)
                            lastReported = progress
                        }
                    }
                    yield()
                    read = fis.read(buffer)
                }
            }
            onProgress(1f)
            parts
        } catch (e: Exception) {
            runCatching { fos?.close() }
            cleanupParts(parts)
            throw e
        } finally {
            runCatching { fos?.close() }
        }
    }

    suspend fun mergeFiles(
        parts: List<File>,
        targetFile: File,
        onProgress: (Float) -> Unit = {}
    ) = withContext(Dispatchers.IO) {
        targetFile.parentFile?.mkdirs()
        val totalSize = parts.sumOf { it.length() }
        var bytesMerged = 0L
        var lastReported = -1f
        val buffer = ByteArray(IO_BUFFER_SIZE)

        FileOutputStream(targetFile).use { fos ->
            for (part in parts) {
                FileInputStream(part).use { fis ->
                    var read = fis.read(buffer)
                    while (read != -1) {
                        fos.write(buffer, 0, read)
                        bytesMerged += read
                        if (totalSize > 0L) {
                            val progress = (bytesMerged.toFloat() / totalSize.toFloat()).coerceIn(0f, 1f)
                            if (progress - lastReported >= 0.02f || progress >= 1f) {
                                onProgress(progress)
                                lastReported = progress
                            }
                        }
                        yield()
                        read = fis.read(buffer)
                    }
                }
            }
        }
        onProgress(1f)
    }

    /**
     * Reassembles ordered split chunks into [targetFile].
     * When [isEncrypted] is true, each chunk was encrypted independently on upload and is
     * decrypted into [tempDir] before streaming into [targetFile], then all temp decrypted
     * chunks are deleted in a finally block.
     */
    suspend fun assembleSplitParts(
        partFiles: List<File>,
        targetFile: File,
        tempDir: File,
        isEncrypted: Boolean,
        password: String? = null,
        onProgress: (Float) -> Unit = {}
    ): File = withContext(Dispatchers.IO) {
        require(partFiles.isNotEmpty()) { "partFiles must not be empty" }
        tempDir.mkdirs()
        targetFile.parentFile?.mkdirs()

        val decryptedTempParts = mutableListOf<File>()
        try {
            val mergeInputs = if (isEncrypted) {
                require(!password.isNullOrEmpty()) { "Master password required to decrypt split file" }
                partFiles.mapIndexed { index, encPart ->
                    val decPart = File(tempDir, "dec_${System.nanoTime()}_$index.tdpart")
                    decryptedTempParts.add(decPart)
                    TelegramFileEncryptor.decryptFile(encPart, decPart, password) { partProgress ->
                        val overall = ((index + partProgress) / partFiles.size.toFloat()) * 0.5f
                        onProgress(overall.coerceIn(0f, 0.5f))
                    }
                    decPart
                }
            } else {
                partFiles
            }

            mergeFiles(mergeInputs, targetFile) { mergeProgress ->
                val overall = if (isEncrypted) {
                    0.5f + (mergeProgress * 0.5f)
                } else {
                    mergeProgress
                }
                onProgress(overall.coerceIn(0f, 1f))
            }
            targetFile
        } catch (e: Exception) {
            runCatching { if (targetFile.exists()) targetFile.delete() }
            throw e
        } finally {
            cleanupParts(decryptedTempParts)
        }
    }

    private fun createTempPartFile(outputDir: File, originalName: String, index: Int): File {
        val safeName = originalName.replace(Regex("[\\\\/:*?\"<>|]"), "_")
        return File(outputDir, "$safeName.${index.toString().padStart(3, '0')}.tdpart")
    }

    /**
     * Computes a fast O(1) partial SHA-256 fingerprint (file length + first 64 KiB + last 64 KiB)
     * for auto-backup deduplication without reading multi-GB files in full.
     */
    fun computeQuickFileHash(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val length = file.length()
        digest.update(ByteBuffer.allocate(8).putLong(length).array())
        if (length > 0L && file.exists()) {
            val sampleSize = 64 * 1024
            val buffer = ByteArray(sampleSize)
            RandomAccessFile(file, "r").use { raf ->
                val headToRead = minOf(length, sampleSize.toLong()).toInt()
                val headRead = raf.read(buffer, 0, headToRead)
                if (headRead > 0) {
                    digest.update(buffer, 0, headRead)
                }
                if (length > sampleSize.toLong()) {
                    val tailOffset = maxOf(sampleSize.toLong(), length - sampleSize.toLong())
                    val tailToRead = (length - tailOffset).toInt()
                    raf.seek(tailOffset)
                    val tailRead = raf.read(buffer, 0, tailToRead)
                    if (tailRead > 0) {
                        digest.update(buffer, 0, tailRead)
                    }
                }
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun generateSplitGroupId(): String = UUID.randomUUID().toString().substring(0, 8)

    fun cleanupParts(parts: List<File>) {
        parts.forEach { runCatching { if (it.exists()) it.delete() } }
    }

    fun hasEnoughSpace(context: Context, requiredSize: Long): Boolean {
        val usable = scopedCacheDir(context).usableSpace
        return usable > requiredSize + (100L * 1024L * 1024L)
    }

    fun calculateDirectorySize(directory: File?): Long {
        if (directory == null || !directory.exists()) return 0L
        var total = 0L
        val stack = ArrayDeque<File>()
        stack.add(directory)
        while (stack.isNotEmpty()) {
            val current = stack.removeLast()
            val children = current.listFiles() ?: continue
            for (child in children) {
                if (child.isDirectory) stack.add(child) else total += child.length()
            }
        }
        return total
    }

    fun formatSize(size: Long): String {
        if (size <= 0L) return "0 B"
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        val digitGroups = (log10(size.toDouble()) / log10(1024.0)).toInt().coerceIn(0, units.lastIndex)
        val scaled = size / 1024.0.pow(digitGroups.toDouble())
        return if (digitGroups == 0) {
            "$size B"
        } else {
            String.format(Locale.US, "%.1f %s", scaled, units[digitGroups])
        }
    }

    fun getMimeType(fileName: String): String {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
        if (ext.isEmpty()) return "application/octet-stream"
        val fromSystem = runCatching { MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) }.getOrNull()
        if (!fromSystem.isNullOrBlank()) return fromSystem
        return when (ext) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "mp4", "m4v" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "webm" -> "video/webm"
            "mp3" -> "audio/mpeg"
            "ogg", "opus" -> "audio/ogg"
            "wav" -> "audio/wav"
            "flac" -> "audio/flac"
            "pdf" -> "application/pdf"
            "txt", "md", "log" -> "text/plain"
            "json" -> "application/json"
            "zip" -> "application/zip"
            "apk" -> "application/vnd.android.package-archive"
            else -> "application/octet-stream"
        }
    }

    fun parseSplitMetadata(caption: String): SplitMetadata? {
        if (!caption.contains("[TD_SPLIT|")) return null
        val block = caption.substringAfter("[TD_SPLIT|").substringBefore("]")
        val id = block.substringAfter("ID:", "").substringBefore("|")
        val partInfo = block.substringAfter("PART:", "").substringBefore("|")
        val partIndex = partInfo.substringBefore("/").toIntOrNull() ?: 0
        val totalParts = partInfo.substringAfter("/", "1").toIntOrNull() ?: 1
        val originalName = block.substringAfter("NAME:", "")
        if (id.isEmpty() || originalName.isEmpty()) return null
        return SplitMetadata(id, partIndex, totalParts, originalName)
    }

    fun parseVirtualFolderTag(caption: String): String? {
        val start = caption.indexOf("[VF:")
        if (start == -1) return null
        val end = caption.indexOf(']', start)
        if (end == -1) return null
        return caption.substring(start + 4, end).takeIf { it.isNotBlank() }
    }

    fun cleanEncryptedFileName(fileName: String): String =
        fileName.replace(Regex("^enc_\\d+_"), "").replace(Regex("^enc_"), "")

    fun buildRenamedCaption(currentCaption: String, newName: String): String {
        val tagRegex = Regex("\\[(ENC|TD_SPLIT|VF:|ID:|PART:|NAME:).*?\\]")
        val tags = tagRegex.findAll(currentCaption).map { it.value }.toList()
        val updatedTags = tags.map { tag ->
            if (tag.startsWith("[TD_SPLIT|") && tag.contains("NAME:")) {
                tag.replace(Regex("NAME:.*?(?=\\]|\\|)"), "NAME:$newName")
            } else {
                tag
            }
        }
        return if (updatedTags.isNotEmpty()) {
            if (updatedTags.any { it.startsWith("[TD_SPLIT") }) {
                updatedTags.joinToString("")
            } else {
                "$newName ${updatedTags.joinToString("")}"
            }
        } else {
            newName
        }
    }
}
