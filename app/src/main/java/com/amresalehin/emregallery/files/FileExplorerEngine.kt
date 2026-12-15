package com.amresalehin.emregallery.files

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import com.amresalehin.emregallery.data.MediaItem
import kotlinx.coroutines.ensureActive
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.coroutines.coroutineContext

/**
 * Core filesystem engine backing the Files main screen.
 * Designed around standard java.io.File operations enabled by MANAGE_EXTERNAL_STORAGE,
 * with safe conflict resolution, Zip-Slip protection, recursive search, and MediaStore sync.
 */
object FileExplorerEngine {

    private const val PREFS_NAME = "eye_file_explorer_prefs"
    private const val KEY_BOOKMARKS = "custom_bookmarks_paths"
    private const val MAX_SEARCH_RESULTS = 500
    private const val MAX_CATEGORY_RESULTS = 600
    private const val LARGE_FILE_THRESHOLD_BYTES = 50L * 1024L * 1024L // 50 MB
    private const val RECENT_WINDOW_MILLIS = 7L * 24L * 60L * 60L * 1000L // 7 days
    const val MAX_TEXT_EDITOR_BYTES = 512L * 1024L // 512 KB safe inline editor cap

    private val IMAGE_EXTENSIONS = setOf(
        "jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "avif", "dng", "raw", "svg", "tif", "tiff"
    )
    private val VIDEO_EXTENSIONS = setOf(
        "mp4", "mkv", "webm", "mov", "avi", "3gp", "m4v", "ts", "flv", "wmv", "mpeg", "mpg"
    )
    private val AUDIO_EXTENSIONS = setOf(
        "mp3", "m4a", "aac", "flac", "wav", "ogg", "opus", "wma", "amr", "mid", "midi"
    )
    private val DOCUMENT_EXTENSIONS = setOf(
        "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "odt", "ods", "odp",
        "txt", "md", "rtf", "csv", "tsv", "json", "xml", "html", "htm", "epub", "log"
    )
    private val ARCHIVE_EXTENSIONS = setOf(
        "zip", "rar", "7z", "tar", "gz", "tgz", "bz2", "xz", "jar", "iso"
    )
    private val APK_EXTENSIONS = setOf("apk", "apks", "xapk", "aab")

    fun primaryStorageRootPath(): String =
        Environment.getExternalStorageDirectory().absolutePath

    fun discoverStorageVolumes(context: Context): List<StorageVolumeInfo> {
        val volumes = mutableListOf<StorageVolumeInfo>()
        val seenPaths = LinkedHashSet<String>()

        val primaryRoot = Environment.getExternalStorageDirectory()
        if (primaryRoot != null && primaryRoot.exists()) {
            val path = primaryRoot.absolutePath
            seenPaths.add(path)
            val (total, free) = readStorageStats(path)
            volumes.add(
                StorageVolumeInfo(
                    name = "Internal Storage",
                    rootPath = path,
                    totalBytes = total,
                    freeBytes = free,
                    isRemovable = false
                )
            )
        }

        runCatching {
            val storageManager = context.getSystemService(Context.STORAGE_SERVICE) as? StorageManager
            if (storageManager != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                storageManager.storageVolumes.forEach { volume ->
                    val dir = volume.directory ?: return@forEach
                    val path = dir.absolutePath
                    if (dir.exists() && seenPaths.add(path)) {
                        val (total, free) = readStorageStats(path)
                        val desc = volume.getDescription(context)?.takeIf { it.isNotBlank() }
                            ?: if (volume.isRemovable) "SD Card / USB" else "Storage"
                        volumes.add(
                            StorageVolumeInfo(
                                name = desc,
                                rootPath = path,
                                totalBytes = total,
                                freeBytes = free,
                                isRemovable = volume.isRemovable
                            )
                        )
                    }
                }
            }
        }

        return volumes
    }

    fun readStorageStats(path: String): Pair<Long, Long> {
        return runCatching {
            val stat = StatFs(path)
            stat.totalBytes to stat.availableBytes
        }.getOrDefault(0L to 0L)
    }

    fun defaultQuickBookmarks(rootPath: String): List<QuickBookmark> {
        val candidates = listOf(
            "Downloads" to File(rootPath, Environment.DIRECTORY_DOWNLOADS),
            "DCIM" to File(rootPath, Environment.DIRECTORY_DCIM),
            "Pictures" to File(rootPath, Environment.DIRECTORY_PICTURES),
            "Documents" to File(rootPath, Environment.DIRECTORY_DOCUMENTS),
            "Movies" to File(rootPath, Environment.DIRECTORY_MOVIES),
            "Music" to File(rootPath, Environment.DIRECTORY_MUSIC)
        )
        return candidates
            .filter { (_, dir) -> dir.exists() && dir.isDirectory }
            .map { (label, dir) -> QuickBookmark(label = label, path = dir.absolutePath, isCustom = false) }
    }

    fun loadCustomBookmarks(context: Context): List<QuickBookmark> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getStringSet(KEY_BOOKMARKS, emptySet()).orEmpty()
        return raw.mapNotNull { path ->
            val file = File(path)
            if (file.exists() && file.isDirectory) {
                QuickBookmark(label = file.name.ifBlank { path }, path = file.absolutePath, isCustom = true)
            } else {
                null
            }
        }.sortedBy { it.label.lowercase(Locale.ROOT) }
    }

    fun toggleCustomBookmark(context: Context, directoryPath: String): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val current = prefs.getStringSet(KEY_BOOKMARKS, emptySet()).orEmpty().toMutableSet()
        val added = if (current.contains(directoryPath)) {
            current.remove(directoryPath)
            false
        } else {
            current.add(directoryPath)
            true
        }
        prefs.edit().putStringSet(KEY_BOOKMARKS, current).apply()
        return added
    }

    fun listDirectory(
        directoryPath: String,
        showHidden: Boolean,
        sortOrder: FileSortOrder
    ): List<FileEntry> {
        val dir = File(directoryPath)
        if (!dir.exists() || !dir.isDirectory) return emptyList()
        val children = dir.listFiles() ?: return emptyList()
        val entries = children.asSequence()
            .filter { showHidden || !it.name.startsWith(".") }
            .map { toFileEntry(it, computeChildCount = true) }
            .toList()
        return sortEntries(entries, sortOrder)
    }

    fun toFileEntry(file: File, computeChildCount: Boolean = false): FileEntry {
        val isDir = file.isDirectory
        val name = file.name.ifBlank { file.absolutePath }
        val ext = if (isDir) "" else name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val mime = if (isDir) "inode/directory" else resolveMimeType(ext)
        val category = if (isDir) FileCategory.ALL else classifyCategory(ext)
        val childCount = if (isDir && computeChildCount) {
            runCatching { file.list()?.size ?: 0 }.getOrDefault(0)
        } else {
            0
        }
        return FileEntry(
            path = file.absolutePath,
            name = name,
            isDirectory = isDir,
            sizeBytes = if (isDir) 0L else runCatching { file.length() }.getOrDefault(0L),
            lastModifiedMillis = runCatching { file.lastModified() }.getOrDefault(0L),
            extension = ext,
            mimeType = mime,
            childCount = childCount,
            isHidden = name.startsWith("."),
            canRead = runCatching { file.canRead() }.getOrDefault(false),
            canWrite = runCatching { file.canWrite() }.getOrDefault(false),
            category = category
        )
    }

    fun classifyCategory(extension: String): FileCategory {
        val ext = extension.lowercase(Locale.ROOT)
        return when {
            ext in IMAGE_EXTENSIONS -> FileCategory.IMAGES
            ext in VIDEO_EXTENSIONS -> FileCategory.VIDEOS
            ext in AUDIO_EXTENSIONS -> FileCategory.AUDIO
            ext in DOCUMENT_EXTENSIONS -> FileCategory.DOCUMENTS
            ext in ARCHIVE_EXTENSIONS -> FileCategory.ARCHIVES
            ext in APK_EXTENSIONS -> FileCategory.APKS
            else -> FileCategory.ALL
        }
    }

    fun resolveMimeType(extension: String): String {
        if (extension.isBlank()) return "application/octet-stream"
        return FileExplorerHardening.resolveRichMimeType(extension)
    }

    fun sortEntries(entries: List<FileEntry>, sortOrder: FileSortOrder): List<FileEntry> {
        val baseComparator = when (sortOrder.field) {
            FileSortField.NAME -> compareBy<FileEntry> { it.name.lowercase(Locale.ROOT) }
            FileSortField.DATE_MODIFIED -> compareBy<FileEntry> { it.lastModifiedMillis }
                .thenBy { it.name.lowercase(Locale.ROOT) }
            FileSortField.SIZE -> compareBy<FileEntry> { it.sizeBytes }
                .thenBy { it.name.lowercase(Locale.ROOT) }
            FileSortField.TYPE -> compareBy<FileEntry> { it.extension.lowercase(Locale.ROOT) }
                .thenBy { it.name.lowercase(Locale.ROOT) }
        }
        val directed = if (sortOrder.ascending) baseComparator else baseComparator.reversed()
        val finalComparator = if (sortOrder.foldersFirst) {
            compareByDescending<FileEntry> { it.isDirectory }.then(directed)
        } else {
            directed
        }
        return entries.sortedWith(finalComparator)
    }

    fun groupEntries(
        entries: List<FileEntry>,
        groupBy: FileGroupBy,
        nowMillis: Long = System.currentTimeMillis()
    ): List<FileEntryGroup> {
        if (entries.isEmpty()) return emptyList()
        if (groupBy == FileGroupBy.NONE) {
            return listOf(FileEntryGroup(key = "all", title = null, entries = entries))
        }

        val monthYearFormat = if (groupBy == FileGroupBy.DATE) {
            SimpleDateFormat("MMMM yyyy", Locale.ENGLISH)
        } else {
            null
        }
        val todayStartMillis: Long
        val yesterdayStartMillis: Long
        val weekStartMillis: Long
        val monthStartMillis: Long
        if (groupBy == FileGroupBy.DATE) {
            val cal = Calendar.getInstance().apply {
                timeInMillis = nowMillis
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            todayStartMillis = cal.timeInMillis
            yesterdayStartMillis = todayStartMillis - 24L * 60L * 60L * 1000L
            weekStartMillis = todayStartMillis - 6L * 24L * 60L * 60L * 1000L
            cal.set(Calendar.DAY_OF_MONTH, 1)
            monthStartMillis = cal.timeInMillis
        } else {
            todayStartMillis = 0L
            yesterdayStartMillis = 0L
            weekStartMillis = 0L
            monthStartMillis = 0L
        }

        val grouped = LinkedHashMap<String, MutableList<FileEntry>>()
        for (entry in entries) {
            val label = when (groupBy) {
                FileGroupBy.NONE -> ""
                FileGroupBy.TYPE -> when {
                    entry.isDirectory -> "Folders"
                    entry.category == FileCategory.IMAGES -> "Images"
                    entry.category == FileCategory.VIDEOS -> "Videos"
                    entry.category == FileCategory.AUDIO -> "Audio"
                    entry.category == FileCategory.DOCUMENTS -> "Documents"
                    entry.category == FileCategory.ARCHIVES -> "Archives"
                    entry.category == FileCategory.APKS -> "APKs"
                    entry.isTextEditable -> "Text & Code"
                    else -> "Other"
                }
                FileGroupBy.DATE -> {
                    val ts = entry.lastModifiedMillis
                    when {
                        ts <= 0L -> "Unknown Date"
                        ts >= todayStartMillis -> "Today"
                        ts >= yesterdayStartMillis -> "Yesterday"
                        ts >= weekStartMillis -> "This Week"
                        ts >= monthStartMillis -> "This Month"
                        else -> monthYearFormat!!.format(Date(ts))
                    }
                }
                FileGroupBy.SIZE -> when {
                    entry.isDirectory -> "Folders"
                    entry.sizeBytes >= 100L * 1024L * 1024L -> "Large (100 MB+)"
                    entry.sizeBytes >= 10L * 1024L * 1024L -> "Medium (10–100 MB)"
                    entry.sizeBytes >= 1L * 1024L * 1024L -> "Small (1–10 MB)"
                    else -> "Tiny (< 1 MB)"
                }
                FileGroupBy.INITIAL -> {
                    val first = entry.name.trim().firstOrNull()
                    if (first != null && first.isLetter()) first.uppercaseChar().toString() else "#"
                }
            }
            grouped.getOrPut(label) { ArrayList() }.add(entry)
        }

        return grouped.entries.map { (title, list) ->
            FileEntryGroup(
                key = "${groupBy.name}_$title",
                title = title,
                entries = list
            )
        }
    }

    suspend fun searchRecursive(
        rootPath: String,
        query: String,
        showHidden: Boolean,
        maxResults: Int = MAX_SEARCH_RESULTS
    ): List<FileEntry> {
        val cleanQuery = query.trim().lowercase(Locale.ROOT)
        if (cleanQuery.isBlank()) return emptyList()
        val root = File(rootPath)
        if (!root.exists() || !root.isDirectory) return emptyList()

        val results = mutableListOf<FileEntry>()
        val visited = HashSet<String>()
        val stack = ArrayDeque<File>()
        if (FileExplorerHardening.isSafeToTraverse(root, visited)) {
            stack.addLast(root)
        }

        while (stack.isNotEmpty() && results.size < maxResults) {
            coroutineContext.ensureActive()
            val current = stack.removeFirst()
            val children = current.listFiles() ?: continue
            for (child in children) {
                if (!showHidden && child.name.startsWith(".")) continue
                if (child.name.lowercase(Locale.ROOT).contains(cleanQuery)) {
                    results.add(toFileEntry(child, computeChildCount = false))
                    if (results.size >= maxResults) break
                }
                if (child.isDirectory && !shouldSkipSystemDir(child) && FileExplorerHardening.isSafeToTraverse(child, visited)) {
                    stack.addLast(child)
                }
            }
        }
        return results.sortedWith(
            compareByDescending<FileEntry> { it.isDirectory }
                .thenByDescending { it.lastModifiedMillis }
        )
    }

    suspend fun scanCategoryFiles(
        rootPath: String,
        category: FileCategory,
        showHidden: Boolean,
        maxResults: Int = MAX_CATEGORY_RESULTS
    ): List<FileEntry> {
        val root = File(rootPath)
        if (!root.exists() || !root.isDirectory) return emptyList()
        val now = System.currentTimeMillis()
        val results = mutableListOf<FileEntry>()
        val visited = HashSet<String>()
        val stack = ArrayDeque<File>()
        if (FileExplorerHardening.isSafeToTraverse(root, visited)) {
            stack.addLast(root)
        }

        while (stack.isNotEmpty() && results.size < maxResults) {
            coroutineContext.ensureActive()
            val current = stack.removeFirst()
            val children = current.listFiles() ?: continue
            for (child in children) {
                if (!showHidden && child.name.startsWith(".")) continue
                if (child.isDirectory) {
                    if (!shouldSkipSystemDir(child) && FileExplorerHardening.isSafeToTraverse(child, visited)) {
                        stack.addLast(child)
                    }
                    continue
                }
                val entry = toFileEntry(child, computeChildCount = false)
                val matches = when (category) {
                    FileCategory.ALL -> true
                    FileCategory.LARGE_FILES -> entry.sizeBytes >= LARGE_FILE_THRESHOLD_BYTES
                    FileCategory.RECENT -> (now - entry.lastModifiedMillis) <= RECENT_WINDOW_MILLIS
                    else -> entry.category == category
                }
                if (matches) {
                    results.add(entry)
                    if (results.size >= maxResults) break
                }
            }
        }
        return when (category) {
            FileCategory.LARGE_FILES -> results.sortedByDescending { it.sizeBytes }
            else -> results.sortedByDescending { it.lastModifiedMillis }
        }
    }

    private fun shouldSkipSystemDir(dir: File): Boolean {
        val abs = dir.absolutePath
        return abs.endsWith("/Android/data") || abs.endsWith("/Android/obb")
    }

    fun createFolder(parentPath: String, folderName: String): FileOperationResult {
        val validated = FileExplorerHardening.validateFileName(folderName)
        val cleanName = validated.getOrElse {
            return FileOperationResult(0, 1, it.message ?: "Invalid folder name")
        }
        val target = File(parentPath, cleanName)
        if (target.exists()) {
            return FileOperationResult(0, 1, "\"$cleanName\" already exists")
        }
        return if (target.mkdirs()) {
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
        if (target.exists()) {
            return FileOperationResult(0, 1, "\"$cleanName\" already exists")
        }
        return runCatching {
            target.writeText(initialContent, Charsets.UTF_8)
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
        val isCaseOnlyRename = source.name.equals(cleanName, ignoreCase = true) && source.name != cleanName
        if (!isCaseOnlyRename && target.exists() && target.absolutePath != source.absolutePath) {
            return FileOperationResult(0, 1, "\"$cleanName\" already exists")
        }
        val renamed = if (isCaseOnlyRename) {
            val temp = resolveNonConflictingTarget(parent, ".eye_rename_tmp_${System.nanoTime()}")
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
            FileOperationResult(1, 0, "Renamed to \"$cleanName\"", listOf(source.absolutePath, target.absolutePath))
        } else {
            FileOperationResult(0, 1, "Failed to rename \"${source.name}\"")
        }
    }

    fun deletePaths(paths: List<String>): FileOperationResult {
        var success = 0
        var failure = 0
        val affected = mutableListOf<String>()
        for (path in paths) {
            val file = File(path)
            if (!file.exists()) {
                failure++
                continue
            }
            val deleted = runCatching {
                if (file.isDirectory) file.deleteRecursively() else file.delete()
            }.getOrDefault(false)
            if (deleted) {
                success++
                affected.add(path)
            } else {
                failure++
            }
        }
        val msg = when {
            failure == 0 -> "Deleted $success ${if (success == 1) "item" else "items"}"
            success == 0 -> "Failed to delete selected items"
            else -> "Deleted $success, failed $failure"
        }
        return FileOperationResult(success, failure, msg, affected)
    }

    fun pasteClipboard(clipboard: FileClipboard, destinationDirPath: String): FileOperationResult {
        val destDir = File(destinationDirPath)
        if (!destDir.exists() || !destDir.isDirectory) {
            return FileOperationResult(0, clipboard.sourcePaths.size, "Destination folder is unavailable")
        }
        var success = 0
        var failure = 0
        val affected = mutableListOf<String>()

        for (srcPath in clipboard.sourcePaths) {
            val src = File(srcPath)
            if (!src.exists()) {
                failure++
                continue
            }
            // Prevent copying/moving a folder into itself or a descendant.
            val canonicalSrc = runCatching { src.canonicalPath }.getOrDefault(src.absolutePath)
            val canonicalDest = runCatching { destDir.canonicalPath }.getOrDefault(destDir.absolutePath)
            if (src.isDirectory && (canonicalDest == canonicalSrc || canonicalDest.startsWith("$canonicalSrc${File.separator}"))) {
                failure++
                continue
            }
            val target = resolveNonConflictingTarget(destDir, src.name)
            val ok = when (clipboard.operation) {
                ClipboardOperation.COPY -> copyRecursivelySafe(src, target)
                ClipboardOperation.MOVE -> moveRecursivelySafe(src, target)
            }
            if (ok) {
                success++
                affected.add(target.absolutePath)
                if (clipboard.operation == ClipboardOperation.MOVE) {
                    affected.add(src.absolutePath)
                }
            } else {
                failure++
            }
        }

        val verb = if (clipboard.operation == ClipboardOperation.COPY) "Copied" else "Moved"
        val msg = when {
            failure == 0 -> "$verb $success ${if (success == 1) "item" else "items"}"
            success == 0 -> "Could not ${verb.lowercase(Locale.ROOT)} items"
            else -> "$verb $success, failed $failure"
        }
        return FileOperationResult(success, failure, msg, affected)
    }

    fun compressToZip(sourcePaths: List<String>, destinationZipPath: String): FileOperationResult {
        if (sourcePaths.isEmpty()) {
            return FileOperationResult(0, 1, "No items selected to compress")
        }
        val rawTarget = File(destinationZipPath)
        val zipFile = if (rawTarget.exists()) {
            resolveNonConflictingTarget(rawTarget.parentFile ?: return FileOperationResult(0, 1, "Invalid target"), rawTarget.name)
        } else {
            rawTarget
        }
        val excludedZipCanonical = runCatching { zipFile.canonicalPath }.getOrDefault(zipFile.absolutePath)
        val visited = HashSet<String>()
        return runCatching {
            ZipOutputStream(BufferedOutputStream(FileOutputStream(zipFile))).use { zos ->
                for (srcPath in sourcePaths) {
                    val src = File(srcPath)
                    if (!src.exists()) continue
                    addFileToZip(zos, src, src.name, excludedZipCanonical, visited)
                }
            }
            FileOperationResult(1, 0, "Created ${zipFile.name}", listOf(zipFile.absolutePath))
        }.getOrElse {
            runCatching { zipFile.delete() }
            FileOperationResult(0, 1, "Compression failed: ${it.message}")
        }
    }

    private fun addFileToZip(
        zos: ZipOutputStream,
        file: File,
        entryName: String,
        excludedZipCanonical: String,
        visited: MutableSet<String>
    ) {
        val canonical = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)
        if (canonical == excludedZipCanonical) return
        if (file.isDirectory) {
            if (!FileExplorerHardening.isSafeToTraverse(file, visited)) return
            val dirEntryName = if (entryName.endsWith("/")) entryName else "$entryName/"
            zos.putNextEntry(ZipEntry(dirEntryName))
            zos.closeEntry()
            val children = file.listFiles().orEmpty()
            for (child in children) {
                addFileToZip(zos, child, "$dirEntryName${child.name}", excludedZipCanonical, visited)
            }
        } else {
            zos.putNextEntry(ZipEntry(entryName))
            BufferedInputStream(FileInputStream(file)).use { bis ->
                bis.copyTo(zos, bufferSize = 16 * 1024)
            }
            zos.closeEntry()
        }
    }

    fun extractZip(zipPath: String, destinationParentPath: String): FileOperationResult {
        val zipFile = File(zipPath)
        if (!zipFile.exists() || !zipFile.isFile) {
            return FileOperationResult(0, 1, "Archive not found")
        }
        val baseName = zipFile.nameWithoutExtension.ifBlank { "extracted" }
        val targetDir = resolveNonConflictingTarget(File(destinationParentPath), baseName)
        if (!targetDir.mkdirs()) {
            return FileOperationResult(0, 1, "Could not create extraction folder")
        }
        val canonicalTarget = targetDir.canonicalPath
        var extractedCount = 0

        return runCatching {
            ZipInputStream(BufferedInputStream(FileInputStream(zipFile))).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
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
                            zis.copyTo(bos, bufferSize = 16 * 1024)
                        }
                        extractedCount++
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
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
        if (file.length() > MAX_TEXT_EDITOR_BYTES) {
            error("File is larger than 512 KB; open with an external editor")
        }
        file.readText(Charsets.UTF_8)
    }

    fun writeTextFile(path: String, content: String): Result<Unit> = runCatching {
        val file = File(path)
        file.writeText(content, Charsets.UTF_8)
    }

    fun toMediaItem(entry: FileEntry): MediaItem {
        val file = File(entry.path)
        val uri = Uri.fromFile(file).toString()
        val modifiedSec = (entry.lastModifiedMillis / 1000L).coerceAtLeast(0L)
        return MediaItem(
            id = entry.path.hashCode().toLong(),
            uri = uri,
            name = entry.name,
            mimeType = entry.mimeType,
            dateAddedSeconds = modifiedSec,
            dateTakenMillis = entry.lastModifiedMillis,
            sizeBytes = entry.sizeBytes,
            width = 0,
            height = 0,
            relativePath = file.parent ?: "",
            isVideo = entry.isVideo,
            dateModifiedSeconds = modifiedSec
        )
    }

    fun openWithSystemApp(context: Context, entry: FileEntry): Boolean {
        return runCatching {
            val file = File(entry.path)
            val contentUri = FileExplorerHardening.safeGetShareableUri(context, file) ?: return false
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, entry.mimeType.ifBlank { "*/*" })
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(Intent.createChooser(intent, "Open ${entry.name}"))
            true
        }.getOrDefault(false)
    }

    fun shareFiles(context: Context, entries: List<FileEntry>): Boolean {
        val files = entries.filter { !it.isDirectory }.map { File(it.path) }.filter { it.exists() }
        if (files.isEmpty()) return false
        return runCatching {
            if (files.size == 1) {
                val uri = FileExplorerHardening.safeGetShareableUri(context, files.first()) ?: return false
                val mime = entries.firstOrNull { !it.isDirectory }?.mimeType ?: "*/*"
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = mime
                    putExtra(Intent.EXTRA_STREAM, uri)
                    clipData = ClipData.newRawUri(files.first().name, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(
                    Intent.createChooser(intent, "Share ${files.first().name}")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } else {
                val uris = ArrayList<Uri>(files.size)
                files.forEach { file ->
                    FileExplorerHardening.safeGetShareableUri(context, file)?.let { uris.add(it) }
                }
                if (uris.isEmpty()) return false
                val clip = ClipData.newRawUri("Shared files", uris.first()).apply {
                    for (i in 1 until uris.size) {
                        addItem(ClipData.Item(uris[i]))
                    }
                }
                val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                    type = "*/*"
                    putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                    clipData = clip
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(
                    Intent.createChooser(intent, "Share ${uris.size} files")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
            true
        }.getOrDefault(false)
    }

    fun notifyMediaScanner(context: Context, paths: List<String>) {
        if (paths.isEmpty()) return
        runCatching {
            MediaScannerConnection.scanFile(context.applicationContext, paths.toTypedArray(), null, null)
        }
    }

    fun resolveNonConflictingTarget(destDir: File, originalName: String): File {
        var candidate = File(destDir, originalName)
        if (!candidate.exists()) return candidate
        val dotIndex = originalName.lastIndexOf('.')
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

    private fun copyRecursivelySafe(
        source: File,
        target: File,
        visited: MutableSet<String> = HashSet()
    ): Boolean {
        return runCatching {
            if (source.isDirectory) {
                if (!FileExplorerHardening.isSafeToTraverse(source, visited)) return true
                if (!target.exists() && !target.mkdirs()) return false
                val children = source.listFiles().orEmpty()
                for (child in children) {
                    if (!copyRecursivelySafe(child, File(target, child.name), visited)) return false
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
            false
        }
    }

    private fun sanitizeName(raw: String): String =
        raw.trim().replace("/", "").replace("\\", "")
}
