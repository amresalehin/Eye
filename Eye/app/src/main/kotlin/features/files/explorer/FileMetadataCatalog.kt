package com.amresalehin.emregallery.files.explorer

import android.os.Build
import android.system.Os
import android.system.OsConstants
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Pure file metadata, classification, MIME resolution, POSIX stat() entry mapping,
 * directory listing, sorting, and grouping.
 */
object FileMetadataCatalog {

    // Aligned with FileExplorerHardening.RICH_MIME_TYPES (includes all camera RAW & modern image formats)
    private val IMAGE_EXTENSIONS = setOf(
        "jpg", "jpeg", "jpe", "jfif", "png", "webp", "gif", "bmp", "dib",
        "heic", "heif", "avif", "jxl", "svg", "svgz", "ico", "cur", "tif", "tiff",
        "psd", "tga", "exr", "hdr", "jp2", "j2k",
        "dng", "raw", "cr2", "cr3", "nef", "nrw", "arw", "srf", "sr2", "raf", "orf", "rw2", "pef", "iiq"
    )
    private val VIDEO_EXTENSIONS = setOf(
        "mp4", "mkv", "webm", "mov", "qt", "avi", "3gp", "3g2", "m4v", "ts", "m2ts", "mts",
        "flv", "f4v", "wmv", "asf", "mpeg", "mpg", "mpe", "vob", "ogv", "rm", "rmvb"
    )
    private val AUDIO_EXTENSIONS = setOf(
        "mp3", "m4a", "m4b", "aac", "flac", "wav", "wave", "ogg", "oga", "opus",
        "wma", "amr", "awb", "aiff", "aif", "aifc", "mid", "midi", "alac", "ape", "wv", "dsf", "ac3", "dts", "mka", "caf"
    )
    private val DOCUMENT_EXTENSIONS = setOf(
        "pdf", "doc", "docx", "dotx", "xls", "xlsx", "xlsm", "ppt", "pptx", "pptm",
        "odt", "ods", "odp", "odg", "txt", "md", "markdown", "rtf", "csv", "tsv",
        "json", "xml", "html", "htm", "epub", "mobi", "azw", "azw3", "djvu", "log"
    )
    private val ARCHIVE_EXTENSIONS = setOf(
        "zip", "rar", "7z", "tar", "gz", "tgz", "bz2", "xz", "jar", "iso", "cbz", "zst"
    )
    private val APK_EXTENSIONS = setOf("apk", "apks", "xapk", "aab")

    fun listDirectory(
        directoryPath: String,
        showHidden: Boolean,
        sortOrder: FileSortOrder,
        computeFolderSizes: Boolean = false
    ): List<FileEntry> {
        val dir = File(directoryPath)
        if (!dir.exists() || !dir.isDirectory) return emptyList()
        val children = dir.listFiles() ?: return emptyList()
        val entries = children.asSequence()
            .filter { showHidden || !it.name.startsWith(".") }
            .map { toFileEntry(it, computeChildCount = false, computeFolderSize = computeFolderSizes) }
            .toList()
        return sortEntries(entries, sortOrder)
    }

    fun toFileEntry(
        file: File,
        computeChildCount: Boolean = false,
        computeFolderSize: Boolean = false
    ): FileEntry {
        val absPath = file.absolutePath
        val name = file.name.ifBlank { absPath }

        // Single POSIX stat() syscall collapses isDirectory + length + lastModified + canRead + canWrite
        // from 5 separate FUSE IPC round-trips down to 1 on Android 11+ shared storage.
        val stat = try {
            Os.stat(absPath)
        } catch (_: Throwable) {
            null
        }

        val isDir: Boolean
        val rawSizeBytes: Long
        val lastModifiedMillis: Long
        val canRead: Boolean
        val canWrite: Boolean
        if (stat != null) {
            val mode = stat.st_mode
            isDir = OsConstants.S_ISDIR(mode)
            rawSizeBytes = if (isDir) 0L else stat.st_size.coerceAtLeast(0L)
            lastModifiedMillis = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                stat.st_mtim.tv_sec * 1000L + stat.st_mtim.tv_nsec / 1_000_000L
            } else {
                stat.st_mtime * 1000L
            }
            canRead = (mode and (OsConstants.S_IRUSR or OsConstants.S_IRGRP or OsConstants.S_IROTH)) != 0
            canWrite = (mode and (OsConstants.S_IWUSR or OsConstants.S_IWGRP or OsConstants.S_IWOTH)) != 0
        } else {
            isDir = file.isDirectory
            rawSizeBytes = if (isDir) 0L else runCatching { file.length() }.getOrDefault(0L)
            lastModifiedMillis = runCatching { file.lastModified() }.getOrDefault(0L)
            canRead = runCatching { file.canRead() }.getOrDefault(false)
            canWrite = runCatching { file.canWrite() }.getOrDefault(false)
        }

        val ext = if (isDir) "" else name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val mime = if (isDir) "inode/directory" else resolveMimeType(ext)
        val category = if (isDir) FileCategory.ALL else classifyCategory(ext)
        val childCount = if (isDir && computeChildCount) {
            runCatching { file.list()?.size ?: 0 }.getOrDefault(0)
        } else {
            -1
        }
        val sizeBytes = if (isDir) {
            if (computeFolderSize) computeShallowOrRecursiveFolderSize(file) else 0L
        } else {
            rawSizeBytes
        }
        return FileEntry(
            path = absPath,
            name = name,
            isDirectory = isDir,
            sizeBytes = sizeBytes,
            lastModifiedMillis = lastModifiedMillis,
            extension = ext,
            mimeType = mime,
            childCount = childCount,
            isHidden = name.startsWith("."),
            canRead = canRead,
            canWrite = canWrite,
            category = category
        )
    }

    private fun computeShallowOrRecursiveFolderSize(dir: File, maxFilesToWalk: Int = 5_000): Long {
        var total = 0L
        var count = 0
        val visited = HashSet<String>()
        val stack = ArrayDeque<File>()
        if (FileExplorerHardening.isSafeToTraverse(dir, visited)) {
            stack.addLast(dir)
        }
        while (stack.isNotEmpty() && count < maxFilesToWalk) {
            val cur = stack.removeFirst()
            val children = cur.listFiles() ?: continue
            for (child in children) {
                if (child.isDirectory) {
                    if (!shouldSkipSystemDir(child) && FileExplorerHardening.isSafeToTraverse(child, visited)) {
                        stack.addLast(child)
                    }
                } else {
                    total += runCatching { child.length() }.getOrDefault(0L)
                    count++
                    if (count >= maxFilesToWalk) break
                }
            }
        }
        return total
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
        // Compare names without allocating a lowercased copy on every comparator call.
        val byName = Comparator<FileEntry> { left, right ->
            String.CASE_INSENSITIVE_ORDER.compare(left.name, right.name)
        }
        val baseComparator = when (sortOrder.field) {
            FileSortField.NAME -> byName
            FileSortField.DATE_MODIFIED -> compareBy<FileEntry> { it.lastModifiedMillis }.then(byName)
            FileSortField.SIZE -> compareBy<FileEntry> { it.sizeBytes }.then(byName)
            FileSortField.TYPE -> Comparator { left, right ->
                val typeOrder = String.CASE_INSENSITIVE_ORDER.compare(left.extension, right.extension)
                if (typeOrder != 0) typeOrder else byName.compare(left, right)
            }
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

        if (groupBy == FileGroupBy.FOLDER) {
            val byParent = LinkedHashMap<String, MutableList<FileEntry>>()
            for (entry in entries) {
                val parentPath = File(entry.path).parent?.takeIf { it.isNotBlank() } ?: "/"
                byParent.getOrPut(parentPath) { ArrayList() }.add(entry)
            }
            val leafNameCounts = HashMap<String, Int>()
            for (parentPath in byParent.keys) {
                val leaf = File(parentPath).name.ifBlank { parentPath }
                leafNameCounts[leaf] = (leafNameCounts[leaf] ?: 0) + 1
            }
            return byParent.entries.map { (parentPath, list) ->
                val parentFile = File(parentPath)
                val leaf = parentFile.name.ifBlank { parentPath }
                val title = if ((leafNameCounts[leaf] ?: 0) > 1) {
                    val grandParent = parentFile.parentFile?.name.orEmpty()
                    if (grandParent.isNotBlank()) "$grandParent/$leaf" else parentPath
                } else {
                    leaf
                }
                FileEntryGroup(
                    key = "FOLDER_$parentPath",
                    title = title,
                    entries = list
                )
            }
        }

        val grouped = LinkedHashMap<String, MutableList<FileEntry>>()
        for (entry in entries) {
            val label = when (groupBy) {
                FileGroupBy.NONE, FileGroupBy.FOLDER -> ""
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

    internal fun shouldSkipSystemDir(dir: File): Boolean {
        val abs = dir.absolutePath
        return abs.endsWith("/Android/data") || abs.endsWith("/Android/obb")
    }
}
