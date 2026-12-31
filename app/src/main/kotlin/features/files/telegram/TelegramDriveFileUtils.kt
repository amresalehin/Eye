package com.amresalehin.emre.files.telegram

import android.content.Context
import android.os.Environment
import android.webkit.MimeTypeMap
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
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

    private fun sanitizeAccountDirKey(accountId: String): String =
        accountId.replace(Regex("[^A-Za-z0-9_-]"), "_").ifBlank { TelegramAccountProfile.DEFAULT_ACCOUNT_ID }

    private fun isDefaultAccount(accountId: String): Boolean =
        accountId.isBlank() || accountId == TelegramAccountProfile.DEFAULT_ACCOUNT_ID

    fun scopedTdlibDir(context: Context, accountId: String = TelegramAccountProfile.DEFAULT_ACCOUNT_ID): File =
        if (isDefaultAccount(accountId)) {
            File(context.applicationContext.filesDir, "tdlib").apply { mkdirs() }
        } else {
            File(File(context.applicationContext.filesDir, "tdlib_accounts"), sanitizeAccountDirKey(accountId)).apply { mkdirs() }
        }

    fun scopedTdlibFilesDir(context: Context, accountId: String = TelegramAccountProfile.DEFAULT_ACCOUNT_ID): File =
        File(scopedTdlibDir(context, accountId), "files").apply { mkdirs() }

    fun scopedCacheDir(context: Context, accountId: String = TelegramAccountProfile.DEFAULT_ACCOUNT_ID): File =
        if (isDefaultAccount(accountId)) {
            File(context.applicationContext.cacheDir, "telegram_drive").apply { mkdirs() }
        } else {
            File(File(context.applicationContext.cacheDir, "telegram_drive_accounts"), sanitizeAccountDirKey(accountId)).apply { mkdirs() }
        }

    fun scopedStagingDir(context: Context, accountId: String = TelegramAccountProfile.DEFAULT_ACCOUNT_ID): File =
        File(scopedCacheDir(context, accountId), "staging").apply { mkdirs() }

    fun scopedUploadPartsDir(context: Context, accountId: String = TelegramAccountProfile.DEFAULT_ACCOUNT_ID): File =
        File(scopedCacheDir(context, accountId), "upload_parts").apply { mkdirs() }

    fun scopedPreviewDir(context: Context, accountId: String = TelegramAccountProfile.DEFAULT_ACCOUNT_ID): File =
        File(scopedCacheDir(context, accountId), "preview").apply { mkdirs() }

    fun deleteAccountStorage(context: Context, accountId: String) {
        runCatching { scopedTdlibDir(context, accountId).deleteRecursively() }
        runCatching { scopedCacheDir(context, accountId).deleteRecursively() }
    }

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
        nowMs: Long = System.currentTimeMillis(),
        accountId: String = TelegramAccountProfile.DEFAULT_ACCOUNT_ID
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

        cleanDir(scopedStagingDir(context, accountId), onlyTempPrefixes = false)
        cleanDir(scopedUploadPartsDir(context, accountId), onlyTempPrefixes = false)
        cleanDir(scopedCacheDir(context, accountId), onlyTempPrefixes = true)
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
        activePaths: Set<String> = emptySet(),
        accountId: String = TelegramAccountProfile.DEFAULT_ACCOUNT_ID
    ): Long {
        val canonicalActive = activePaths.mapNotNull { runCatching { File(it).canonicalPath }.getOrNull() }.toSet()
        var reclaimed = 0L
        if (clearPreview) {
            reclaimed += pruneDirectoryByLru(
                dir = scopedPreviewDir(context, accountId),
                maxBytes = 0L,
                maxAgeMs = 0L,
                protectedPaths = canonicalActive
            )
        }
        if (clearStagingAndParts) {
            reclaimed += sweepOrphanTempFiles(
                context = context,
                activePaths = canonicalActive,
                maxAgeMs = 0L,
                accountId = accountId
            )
        }
        return reclaimed
    }

    fun isPreviewCachePath(
        context: Context,
        path: String,
        accountId: String = TelegramAccountProfile.DEFAULT_ACCOUNT_ID
    ): Boolean {
        if (path.isBlank()) return false
        val previewRoot = runCatching { scopedPreviewDir(context, accountId).canonicalPath }.getOrNull()
        val tdlibRoot = runCatching { scopedTdlibDir(context, accountId).canonicalPath }.getOrNull()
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

    // ---- All-Type Storage Manager Helpers (Classification, Archives, Duplicates, Presets) ----

    private val APK_EXTENSIONS = setOf("apk", "xapk", "apks", "apkm", "aab")
    private val ARCHIVE_EXTENSIONS = setOf("zip", "tar", "gz", "tgz", "bz2", "xz", "7z", "rar", "zst", "lz4", "iso")
    private val PHOTO_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif", "heic", "heif", "avif", "bmp", "svg", "dng", "raw", "tiff", "tif")
    private val VIDEO_EXTENSIONS = setOf("mp4", "m4v", "mkv", "webm", "mov", "avi", "flv", "wmv", "3gp", "ts", "mts")
    private val AUDIO_EXTENSIONS = setOf("mp3", "m4a", "aac", "flac", "wav", "ogg", "opus", "wma", "aiff", "alac")
    private val DOC_EXTENSIONS = setOf(
        "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "odt", "ods", "odp",
        "txt", "md", "rtf", "csv", "tsv", "json", "xml", "yaml", "yml", "html", "htm",
        "epub", "mobi", "djvu", "log", "ini", "conf", "kt", "java", "py", "js", "ts", "c", "cpp", "rs", "go", "sh"
    )

    fun classifyFileCategory(fileName: String, mimeType: String): TelegramFileCategory {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
        val mime = mimeType.lowercase(Locale.US)
        return when {
            ext in APK_EXTENSIONS || mime == "application/vnd.android.package-archive" ->
                TelegramFileCategory.APKS
            ext in ARCHIVE_EXTENSIONS ||
                mime.contains("zip") ||
                mime.contains("tar") ||
                mime.contains("7z") ||
                mime.contains("rar") ||
                mime.contains("gzip") ||
                mime.contains("compressed") ->
                TelegramFileCategory.ARCHIVES
            mime.startsWith("image/") || ext in PHOTO_EXTENSIONS ->
                TelegramFileCategory.PHOTOS
            mime.startsWith("video/") || ext in VIDEO_EXTENSIONS ->
                TelegramFileCategory.VIDEOS
            mime.startsWith("audio/") || ext in AUDIO_EXTENSIONS ->
                TelegramFileCategory.AUDIO
            mime == "application/pdf" ||
                mime.startsWith("text/") ||
                mime.contains("document") ||
                mime.contains("sheet") ||
                mime.contains("presentation") ||
                mime.contains("msword") ||
                mime.contains("epub") ||
                ext in DOC_EXTENSIONS ->
                TelegramFileCategory.DOCUMENTS
            else -> TelegramFileCategory.OTHER
        }
    }

    fun isZipArchive(fileName: String, mimeType: String): Boolean {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
        return ext == "zip" || mimeType.equals("application/zip", ignoreCase = true)
    }

    fun listZipEntries(zipFile: File, maxEntries: Int = Int.MAX_VALUE): List<TelegramZipEntryInfo> {
        if (!zipFile.exists() || !zipFile.isFile) return emptyList()
        val entries = mutableListOf<TelegramZipEntryInfo>()
        runCatching {
            ZipInputStream(BufferedInputStream(FileInputStream(zipFile))).use { zis ->
                var entry = zis.nextEntry
                while (entry != null && entries.size < maxEntries) {
                    entries.add(
                        TelegramZipEntryInfo(
                            name = entry.name,
                            size = entry.size.coerceAtLeast(0L),
                            compressedSize = entry.compressedSize.coerceAtLeast(0L),
                            isDirectory = entry.isDirectory
                        )
                    )
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
        }
        return entries
    }

    fun extractZipArchive(zipFile: File, destDir: File): List<File> {
        if (!zipFile.exists() || !zipFile.isFile) return emptyList()
        destDir.mkdirs()
        val canonicalDest = destDir.canonicalPath
        val extracted = mutableListOf<File>()
        val buffer = ByteArray(64 * 1024)
        ZipInputStream(BufferedInputStream(FileInputStream(zipFile))).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val outFile = File(destDir, entry.name)
                val canonicalOut = outFile.canonicalPath
                if (!canonicalOut.startsWith(canonicalDest + File.separator) && canonicalOut != canonicalDest) {
                    zis.closeEntry()
                    entry = zis.nextEntry
                    continue
                }
                if (entry.isDirectory) {
                    outFile.mkdirs()
                } else {
                    outFile.parentFile?.mkdirs()
                    BufferedOutputStream(FileOutputStream(outFile)).use { bos ->
                        var read = zis.read(buffer)
                        while (read != -1) {
                            bos.write(buffer, 0, read)
                            read = zis.read(buffer)
                        }
                    }
                    extracted.add(outFile)
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return extracted
    }

    fun createZipArchive(sourceFiles: List<Pair<File, String>>, outputZip: File): File {
        outputZip.parentFile?.mkdirs()
        val buffer = ByteArray(64 * 1024)
        val usedNames = hashSetOf<String>()
        ZipOutputStream(BufferedOutputStream(FileOutputStream(outputZip))).use { zos ->
            sourceFiles.forEach { (file, rawEntryName) ->
                if (!file.exists() || !file.isFile) return@forEach
                var entryName = rawEntryName.trimStart('/', '\\').ifBlank { file.name }
                var suffix = 1
                while (!usedNames.add(entryName)) {
                    val dot = rawEntryName.lastIndexOf('.')
                    entryName = if (dot > 0) {
                        "${rawEntryName.substring(0, dot)}_$suffix${rawEntryName.substring(dot)}"
                    } else {
                        "${rawEntryName}_$suffix"
                    }
                    suffix++
                }
                zos.putNextEntry(ZipEntry(entryName))
                BufferedInputStream(FileInputStream(file)).use { bis ->
                    var read = bis.read(buffer)
                    while (read != -1) {
                        zos.write(buffer, 0, read)
                        read = bis.read(buffer)
                    }
                }
                zos.closeEntry()
            }
        }
        return outputZip
    }

    fun findCloudDuplicates(files: List<TelegramDriveItem.File>): List<TelegramDuplicateGroup> {
        val grouped = linkedMapOf<String, MutableList<TelegramDriveItem.File>>()
        files.forEach { file ->
            val key = if (file.remoteUniqueId.isNotBlank()) {
                "uid:${file.remoteUniqueId}"
            } else {
                "sig:${file.name.lowercase(Locale.US)}:${file.size}"
            }
            grouped.getOrPut(key) { mutableListOf() }.add(file)
        }
        return grouped.entries
            .filter { it.value.size >= 2 }
            .map { (key, list) ->
                val sorted = list.sortedBy { it.createdAt }
                TelegramDuplicateGroup(
                    key = key,
                    displayName = sorted.first().name,
                    fileSize = sorted.first().size,
                    items = sorted
                )
            }
            .sortedByDescending { it.reclaimableBytes }
    }

    fun defaultPhoneBackupFolders(): List<Pair<String, String>> {
        val ext = runCatching { Environment.getExternalStorageDirectory() }.getOrNull() ?: return emptyList()
        val candidates = listOf(
            "Camera" to File(ext, "DCIM/Camera"),
            "Screenshots" to File(ext, "Pictures/Screenshots"),
            "Downloads" to File(ext, "Download"),
            "Documents" to File(ext, "Documents"),
            "Pictures" to File(ext, "Pictures"),
            "Movies" to File(ext, "Movies"),
            "Music" to File(ext, "Music"),
            "WhatsApp Media" to File(ext, "Android/media/com.whatsapp/WhatsApp/Media")
        )
        return candidates
            .filter { (_, dir) -> dir.exists() && dir.isDirectory }
            .map { (label, dir) -> label to dir.absolutePath }
    }

    private val INTERNAL_TAG_REGEX = Regex("\\[(?:TD_SPLIT\\|[^\\]]+|VF:[^\\]]+|ENC)\\]")
    private val HASHTAG_REGEX = Regex("(?<![\\p{L}\\p{N}_])#([\\p{L}\\p{N}_]{1,64})")
    private val SIZE_LITERAL_REGEX = Regex("^(\\d+(?:\\.\\d+)?)\\s*(b|kb|k|mb|m|gb|g|tb|t)?$", RegexOption.IGNORE_CASE)

    fun extractCleanCaption(rawCaption: String): String {
        if (rawCaption.isBlank()) return ""
        return INTERNAL_TAG_REGEX.replace(rawCaption, " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    fun extractHashtags(text: String): List<String> {
        if (text.isBlank()) return emptyList()
        val seen = LinkedHashSet<String>()
        HASHTAG_REGEX.findAll(text).forEach { match ->
            val tag = match.groupValues[1].lowercase(Locale.US)
            if (tag.isNotBlank() && !tag.startsWith("teledrive_")) {
                seen.add("#$tag")
            }
        }
        return seen.toList()
    }

    fun formatTagsForIndex(tags: List<String>): String =
        tags.map { it.trim().lowercase(Locale.US) }
            .filter { it.isNotEmpty() }
            .distinct()
            .joinToString(" ")

    fun extractExtension(fileName: String): String {
        val clean = fileName.trim().substringAfterLast('/')
        val dot = clean.lastIndexOf('.')
        if (dot <= 0 || dot >= clean.lastIndex) return ""
        val ext = clean.substring(dot + 1).lowercase(Locale.US)
        return if (ext.length <= 12 && ext.all { it.isLetterOrDigit() }) ext else ""
    }

    fun parseSizeLiteral(raw: String): Long? {
        val m = SIZE_LITERAL_REGEX.matchEntire(raw.trim()) ?: return null
        val value = m.groupValues[1].toDoubleOrNull() ?: return null
        val unit = m.groupValues[2].lowercase(Locale.US)
        val multiplier = when (unit) {
            "", "b" -> 1.0
            "k", "kb" -> 1024.0
            "m", "mb" -> 1024.0 * 1024.0
            "g", "gb" -> 1024.0 * 1024.0 * 1024.0
            "t", "tb" -> 1024.0 * 1024.0 * 1024.0 * 1024.0
            else -> return null
        }
        return (value * multiplier).toLong().coerceAtLeast(0L)
    }

    /**
     * Parses Telegram Drive search syntax supporting `#tags`, `ext:pdf` / `type:mp4`,
     * and size range filters (`size:>10mb`, `size:<500kb`, `size:1mb..50mb`, `min:5mb`, `max:100mb`)
     * alongside free-text filename/caption terms.
     */
    fun parseSearchQuery(rawQuery: String): TelegramSearchQuerySpec {
        val trimmed = rawQuery.trim()
        if (trimmed.isEmpty()) return TelegramSearchQuerySpec(rawQuery = "")
        val textTerms = mutableListOf<String>()
        val tags = LinkedHashSet<String>()
        var ext: String? = null
        var minSize: Long? = null
        var maxSize: Long? = null

        trimmed.split(Regex("\\s+")).forEach { token ->
            if (token.isBlank()) return@forEach
            val lower = token.lowercase(Locale.US)
            when {
                lower.startsWith("#") && lower.length > 1 -> {
                    val cleaned = lower.removePrefix("#").trim { !it.isLetterOrDigit() && it != '_' }
                    if (cleaned.isNotEmpty()) tags.add(cleaned)
                }
                lower.startsWith("ext:") || lower.startsWith("type:") -> {
                    val rawExt = lower.substringAfter(':').removePrefix(".").trim()
                    if (rawExt.isNotEmpty()) ext = rawExt
                }
                lower.startsWith("size:") -> {
                    val expr = lower.removePrefix("size:").trim()
                    when {
                        expr.contains("..") -> {
                            val parts = expr.split("..", limit = 2)
                            parseSizeLiteral(parts[0])?.let { v -> minSize = maxOf(minSize ?: 0L, v) }
                            parseSizeLiteral(parts[1])?.let { v -> maxSize = if (maxSize == null) v else minOf(maxSize!!, v) }
                        }
                        expr.startsWith(">=") -> parseSizeLiteral(expr.removePrefix(">="))?.let { v -> minSize = maxOf(minSize ?: 0L, v) }
                        expr.startsWith(">") -> parseSizeLiteral(expr.removePrefix(">"))?.let { v -> minSize = maxOf(minSize ?: 0L, v + 1L) }
                        expr.startsWith("<=") -> parseSizeLiteral(expr.removePrefix("<="))?.let { v -> maxSize = if (maxSize == null) v else minOf(maxSize!!, v) }
                        expr.startsWith("<") -> parseSizeLiteral(expr.removePrefix("<"))?.let { v -> maxSize = if (maxSize == null) (v - 1L).coerceAtLeast(0L) else minOf(maxSize!!, (v - 1L).coerceAtLeast(0L)) }
                        else -> parseSizeLiteral(expr)?.let { v -> minSize = maxOf(minSize ?: 0L, v) }
                    }
                }
                lower.startsWith("min:") -> parseSizeLiteral(lower.removePrefix("min:"))?.let { v -> minSize = maxOf(minSize ?: 0L, v) }
                lower.startsWith("max:") -> parseSizeLiteral(lower.removePrefix("max:"))?.let { v -> maxSize = if (maxSize == null) v else minOf(maxSize!!, v) }
                else -> textTerms.add(token)
            }
        }
        return TelegramSearchQuerySpec(
            rawQuery = trimmed,
            textTerms = textTerms,
            tags = tags.toList(),
            extension = ext,
            minSizeBytes = minSize,
            maxSizeBytes = maxSize
        )
    }

    fun formatDurationCompact(ms: Long): String {
        val totalSeconds = (ms / 1000L).coerceAtLeast(0L)
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%d:%02d", minutes, seconds)
        }
    }

    /**
     * Computes virtual folder path segments for one-tap Saved Messages auto-organization.
     * - `BY_YEAR_MONTH` -> `[Year, Month]` (e.g. `["2026", "December"]`)
     * - `BY_CATEGORY` -> `["Photos"]`, `["Videos"]`, `["PDFs"]`, `["Audio"]`, `["Documents"]`, `["Archives"]`, `["APKs"]`, `["Other"]`
     */
    fun computeAutoOrganizePath(
        name: String,
        mimeType: String,
        createdAtMs: Long,
        mode: TelegramAutoOrganizeMode
    ): List<String> = when (mode) {
        TelegramAutoOrganizeMode.BY_YEAR_MONTH -> {
            if (createdAtMs <= 0L) {
                listOf("Unknown Date")
            } else {
                val cal = java.util.Calendar.getInstance().apply { timeInMillis = createdAtMs }
                val year = cal.get(java.util.Calendar.YEAR).toString()
                val month = java.text.SimpleDateFormat("MMMM", Locale.US).format(java.util.Date(createdAtMs))
                listOf(year, month)
            }
        }
        TelegramAutoOrganizeMode.BY_CATEGORY -> {
            val isPdf = mimeType.equals("application/pdf", ignoreCase = true) ||
                name.endsWith(".pdf", ignoreCase = true)
            if (isPdf) {
                listOf("PDFs")
            } else {
                when (classifyFileCategory(name, mimeType)) {
                    TelegramFileCategory.PHOTOS -> listOf("Photos")
                    TelegramFileCategory.VIDEOS -> listOf("Videos")
                    TelegramFileCategory.AUDIO -> listOf("Audio")
                    TelegramFileCategory.DOCUMENTS -> listOf("Documents")
                    TelegramFileCategory.ARCHIVES -> listOf("Archives")
                    TelegramFileCategory.APKS -> listOf("APKs")
                    TelegramFileCategory.OTHER -> listOf("Other")
                }
            }
        }
    }
}
