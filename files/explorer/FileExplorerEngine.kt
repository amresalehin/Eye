package com.amresalehin.emregallery.files.explorer

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import android.provider.MediaStore
import android.provider.Settings
import android.system.Os
import android.system.OsConstants
import com.amresalehin.emregallery.core.catalog.MediaItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.coroutines.coroutineContext

/**
 * Core filesystem engine backing the Files main screen.
 * Designed around java.io.File operations enabled by MANAGE_EXTERNAL_STORAGE,
 * with atomic writes, interactive conflict resolution, cancellable progress reporting,
 * Zip-Slip protection, indexed wildcard/regex/filtered search, and MediaStore sync.
 */
object FileExplorerEngine {

    private const val PREFS_NAME = "eye_file_explorer_prefs"
    private const val KEY_BOOKMARKS = "custom_bookmarks_paths"
    private const val MAX_SEARCH_RESULTS = Int.MAX_VALUE
    private const val MAX_SCANNER_AFFECTED_PATHS = 5_000
    private const val LARGE_FILE_THRESHOLD_BYTES = 50L * 1024L * 1024L // 50 MB
    private const val RECENT_WINDOW_MILLIS = 7L * 24L * 60L * 60L * 1000L // 7 days
    private const val SEARCH_INDEX_TTL_MS = 90_000L
    private const val SQLITE_INDEX_FRESHNESS_MS = 5L * 60L * 1000L // 5 minutes
    private const val SEARCH_INDEX_MAX_ENTRIES = Int.MAX_VALUE
    const val MAX_TEXT_EDITOR_BYTES = 512L * 1024L // 512 KB safe inline editor cap
    const val LARGE_TEXT_CHUNK_BYTES = 128 * 1024 // 128 KB page size for large text files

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

    private data class CachedSearchIndex(
        val rootPath: String,
        val includeHidden: Boolean,
        val builtAtMillis: Long,
        val entries: List<FileEntry>
    )

    private val searchIndexCache = ConcurrentHashMap<String, CachedSearchIndex>()
    private val sqliteSyncMutex = Mutex()
    private val backgroundSnapshotScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private const val MTP_FORMAT_ASSOCIATION = 0x3001 // 12289 (directories in MediaStore.Files)

    private data class CategoryCacheKey(
        val rootPath: String,
        val category: FileCategory,
        val showHidden: Boolean,
        val sortOrder: FileSortOrder?
    )

    private data class CountsCacheKey(
        val rootPath: String,
        val showHidden: Boolean
    )

    private val categoryMemoryCache = ConcurrentHashMap<CategoryCacheKey, List<FileEntry>>()
    private val countsMemoryCache = ConcurrentHashMap<CountsCacheKey, Map<FileCategory, Int>>()

    private data class DirectoryCacheKey(
        val directoryPath: String,
        val showHidden: Boolean,
        val sortOrder: FileSortOrder
    )

    private val directoryMemoryCache = ConcurrentHashMap<DirectoryCacheKey, List<FileEntry>>()

    fun invalidateSearchIndex(rootPath: String? = null) {
        if (rootPath == null) {
            searchIndexCache.clear()
        } else {
            searchIndexCache.keys.removeAll { it.startsWith(rootPath) || rootPath.startsWith(it.substringBefore("|")) }
        }
    }

    @Volatile
    private var cachedStorageVolumes: List<StorageVolumeInfo>? = null

    fun peekCachedStorageVolumes(): List<StorageVolumeInfo>? = cachedStorageVolumes

    fun buildInitialPrimaryVolume(): List<StorageVolumeInfo> {
        cachedStorageVolumes?.let { if (it.isNotEmpty()) return it }
        return runCatching {
            val primaryRoot = Environment.getExternalStorageDirectory()
            if (primaryRoot != null && primaryRoot.exists()) {
                val path = primaryRoot.absolutePath
                val (total, free) = readStorageStats(path)
                listOf(
                    StorageVolumeInfo(
                        name = "Internal Storage",
                        rootPath = path,
                        totalBytes = total,
                        freeBytes = free,
                        isRemovable = false
                    )
                )
            } else {
                emptyList()
            }
        }.getOrDefault(emptyList())
    }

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

        // API 30+: authoritative StorageManager volume enumeration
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

        // API 26–29 fallback (and secondary mount discovery): derive removable SD / USB roots from getExternalFilesDirs
        runCatching {
            context.getExternalFilesDirs(null)?.forEach { appDir ->
                if (appDir == null) return@forEach
                val abs = appDir.absolutePath
                val androidIdx = abs.indexOf("/Android/data/")
                if (androidIdx > 0) {
                    val volumeRoot = File(abs.substring(0, androidIdx))
                    val path = volumeRoot.absolutePath
                    if (volumeRoot.exists() && volumeRoot.isDirectory && seenPaths.add(path)) {
                        val (total, free) = readStorageStats(path)
                        volumes.add(
                            StorageVolumeInfo(
                                name = volumeRoot.name.ifBlank { "SD Card / USB" },
                                rootPath = path,
                                totalBytes = total,
                                freeBytes = free,
                                isRemovable = true
                            )
                        )
                    }
                }
            }
        }

        // Append user-mounted SAF tree roots (SD cards, USB OTG, or restricted folders)
        runCatching {
            SafStorageBridge.loadMountedVolumes(context).forEach { safVol ->
                if (seenPaths.add(safVol.rootPath)) {
                    volumes.add(safVol)
                }
            }
        }

        if (volumes.isNotEmpty()) {
            cachedStorageVolumes = volumes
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
        val db = FileExplorerDatabase.getInstance(context)
        if (!db.hasAnyCustomBookmarks()) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val legacy = prefs.getStringSet(KEY_BOOKMARKS, emptySet()).orEmpty()
            if (legacy.isNotEmpty()) {
                db.seedCustomBookmarks(legacy)
                prefs.edit().remove(KEY_BOOKMARKS).apply()
            }
        }
        return db.loadCustomBookmarks()
    }

    fun toggleCustomBookmark(context: Context, directoryPath: String): Boolean {
        val db = FileExplorerDatabase.getInstance(context)
        return db.toggleCustomBookmark(directoryPath)
    }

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

    fun matchesSearchQuery(name: String, rawQuery: String, useRegex: Boolean = false): Boolean {
        val compiled = FileExplorerSearchEngine.compile(rawQuery, FileSearchFilter(useRegex = useRegex))
        return FileExplorerSearchEngine.matchesNameOnly(name, compiled)
    }

    fun matchesSearchFilter(entry: FileEntry, filter: FileSearchFilter): Boolean {
        val compiled = FileExplorerSearchEngine.compile("", filter)
        return FileExplorerSearchEngine.matchesStructuredFilter(entry, compiled)
    }

    /**
     * Indexed + live-fallback search supporting fuzzy/diacritic matching, parent-path matching,
     * inline operators (`ext:`, `type:`, `is:`, `size:`, `in:`, `date:`, `after:`, `before:`),
     * Solid Explorer operators (`*`, `?`, `|`, `!`), regex mode, and relevance ranking.
     */
    suspend fun searchAdvanced(
        rootPath: String,
        query: String,
        filter: FileSearchFilter,
        maxResults: Int = MAX_SEARCH_RESULTS
    ): List<FileEntry> {
        val now = System.currentTimeMillis()
        val compiled = FileExplorerSearchEngine.compile(query, filter, now)
        val effFilter = compiled.effectiveFilter
        if (!compiled.hasTextQuery && !effFilter.hasActiveConstraints &&
            compiled.extensions.isEmpty() && !compiled.filesOnly &&
            compiled.pathIncludes.isEmpty() && compiled.pathExcludes.isEmpty()
        ) {
            return emptyList()
        }
        val root = File(rootPath)
        if (!root.exists() || !root.isDirectory) return emptyList()

        if (!effFilter.includeSubfolders) {
            val children = root.listFiles().orEmpty()
            val entries = ArrayList<FileEntry>(children.size)
            for (child in children) {
                if (!effFilter.showHidden && child.name.startsWith(".")) continue
                entries.add(toFileEntry(child, computeChildCount = false))
            }
            return FileExplorerSearchEngine.filterAndRank(
                candidates = entries,
                compiled = compiled,
                scopeRootPath = rootPath,
                maxResults = maxResults,
                nowMillis = now
            )
        }

        // Fast-path: query warm in-memory index if fresh
        val cacheKey = "$rootPath|${effFilter.showHidden}"
        val cached = searchIndexCache[cacheKey]
        if (cached != null && (now - cached.builtAtMillis) <= SEARCH_INDEX_TTL_MS) {
            coroutineContext.ensureActive()
            return FileExplorerSearchEngine.filterAndRank(
                candidates = cached.entries,
                compiled = compiled,
                scopeRootPath = rootPath,
                maxResults = maxResults,
                nowMillis = now
            )
        }

        // Live walk + populate warm index for instant follow-up filter tweaks
        val matchedCandidates = ArrayList<FileEntry>(256)
        val indexedAll = ArrayList<FileEntry>(1024)
        var indexTruncated = false
        val visited = HashSet<String>()
        val stack = ArrayDeque<File>()
        if (FileExplorerHardening.isSafeToTraverse(root, visited)) {
            stack.addLast(root)
        }

        var visitedEntries = 0
        while (stack.isNotEmpty()) {
            coroutineContext.ensureActive()
            val current = stack.removeFirst()
            val children = current.listFiles() ?: continue
            for (child in children) {
                if ((visitedEntries++ and 31) == 0) coroutineContext.ensureActive()
                if (!effFilter.showHidden && child.name.startsWith(".")) continue
                val entry = toFileEntry(child, computeChildCount = false)
                if (indexedAll.size < SEARCH_INDEX_MAX_ENTRIES) {
                    indexedAll.add(entry)
                } else {
                    indexTruncated = true
                }
                if (FileExplorerSearchEngine.scoreEntry(entry, compiled, rootPath, now) > 0) {
                    matchedCandidates.add(entry)
                }
                if (child.isDirectory && !shouldSkipSystemDir(child) && FileExplorerHardening.isSafeToTraverse(child, visited)) {
                    stack.addLast(child)
                }
            }
        }

        if (!indexTruncated) {
            searchIndexCache[cacheKey] = CachedSearchIndex(
                rootPath = rootPath,
                includeHidden = effFilter.showHidden,
                builtAtMillis = System.currentTimeMillis(),
                entries = indexedAll
            )
        }

        return FileExplorerSearchEngine.filterAndRank(
            candidates = matchedCandidates,
            compiled = compiled,
            scopeRootPath = rootPath,
            maxResults = maxResults,
            nowMillis = now
        )
    }

    suspend fun searchRecursive(
        rootPath: String,
        query: String,
        showHidden: Boolean,
        maxResults: Int = MAX_SEARCH_RESULTS
    ): List<FileEntry> {
        return searchAdvanced(
            rootPath = rootPath,
            query = query,
            filter = FileSearchFilter(includeSubfolders = true, showHidden = showHidden),
            maxResults = maxResults
        )
    }

    /**
     * Instant synchronous memory-cache peek for Quick Tiles (0 ms, zero disk/SQLite I/O).
     */
    fun peekCachedCategory(
        rootPath: String,
        category: FileCategory,
        showHidden: Boolean,
        sortOrder: FileSortOrder? = null
    ): List<FileEntry>? {
        return categoryMemoryCache[CategoryCacheKey(rootPath, category, showHidden, sortOrder)]
    }

    /**
     * Instant synchronous memory-cache peek for Quick Tile counts.
     */
    fun peekCachedCategoryCounts(
        rootPath: String,
        showHidden: Boolean
    ): Map<FileCategory, Int>? {
        return countsMemoryCache[CountsCacheKey(rootPath, showHidden)]
    }

    fun peekCachedDirectory(
        directoryPath: String,
        showHidden: Boolean,
        sortOrder: FileSortOrder
    ): List<FileEntry>? {
        val clean = directoryPath.trimEnd('/').ifEmpty { "/" }
        return directoryMemoryCache[DirectoryCacheKey(clean, showHidden, sortOrder)]
    }

    fun trimMemoryCache() {
        categoryMemoryCache.clear()
        countsMemoryCache.clear()
        directoryMemoryCache.clear()
    }

    private fun invalidateCategoryMemoryCaches() {
        categoryMemoryCache.clear()
        countsMemoryCache.clear()
        directoryMemoryCache.clear()
    }

    /**
     * Called once during app startup on Dispatchers.IO so the persistent SQLite index and
     * top Quick Tile snapshots are already warm before the user even opens the Files tab.
     */
    suspend fun prewarmPersistentIndex(context: Context) {
        runCatching { discoverStorageVolumes(context) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) return
        val rootPath = primaryStorageRootPath()
        runCatching {
            syncRootIndex(context, rootPath, force = false)
            val counts = queryCategoryCounts(context, rootPath, showHidden = false)
            if (counts.isNotEmpty()) {
                countsMemoryCache[CountsCacheKey(rootPath, false)] = counts
            }
            val defaultSort = FileSortOrder(FileSortField.DATE_MODIFIED, ascending = false, foldersFirst = true)
            loadCategoryFilesFast(context, rootPath, FileCategory.IMAGES, showHidden = false, sortOrder = defaultSort)
            loadCategoryFilesFast(context, rootPath, FileCategory.RECENT, showHidden = false, sortOrder = defaultSort)
            val rootSort = FileSortOrder(FileSortField.NAME, ascending = true, foldersFirst = true)
            loadDirectoryFast(context, rootPath, rootPath, showHidden = false, sortOrder = rootSort)
        }
    }

    private fun currentMediaStoreVersion(context: Context): String {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.getVersion(context, MediaStore.VOLUME_EXTERNAL)
            } else {
                @Suppress("DEPRECATION")
                MediaStore.getVersion(context)
            }
        }.getOrNull().orEmpty()
    }

    private fun currentMediaStoreGeneration(context: Context): Long {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return -1L
        return runCatching {
            MediaStore.getGeneration(context, MediaStore.VOLUME_EXTERNAL)
        }.getOrDefault(-1L)
    }

    /**
     * Synchronizes a storage root into persistent SQLite (`eye_file_explorer.db`) across launches:
     * - If MediaStore version + generation match the persisted SQLite checkpoint, returns 0 in <1 ms
     *   with zero filesystem walk and zero DB writes.
     * - If only MediaStore generation advanced (API 30+), runs an incremental delta query
     *   (`GENERATION_MODIFIED > lastGeneration`) and updates only changed/deleted rows.
     * - On first-ever launch (or version reset / force), runs a single zero-FUSE bulk MediaStore.Files
     *   query and persists all categories in one SQLite transaction (~200-400 ms), falling back to a
     *   filesystem walk only if MediaStore is unavailable or empty for the requested root.
     *
     * Returns the number of rows written/changed (> 0 when the index changed).
     */
    suspend fun syncRootIndex(
        context: Context,
        rootPath: String,
        force: Boolean = false
    ): Int {
        val root = File(rootPath)
        if (!root.exists() || !root.isDirectory) return 0
        val db = FileExplorerDatabase.getInstance(context)
        val msVersion = currentMediaStoreVersion(context)
        val msGeneration = currentMediaStoreGeneration(context)
        val checkpoint = db.loadSyncCheckpoint(rootPath)

        // Fast-path across launches: if MediaStore version + generation are unchanged, SQLite is 100% up to date.
        if (!force && checkpoint != null && isCheckpointUpToDate(checkpoint, msVersion, msGeneration)) {
            return 0
        }

        return sqliteSyncMutex.withLock {
            val rechecked = db.loadSyncCheckpoint(rootPath)
            if (!force && rechecked != null && isCheckpointUpToDate(rechecked, msVersion, msGeneration)) {
                return@withLock 0
            }

            // Tier 1: Incremental MediaStore delta sync on API 30+ (typically <15 ms)
            if (!force &&
                rechecked != null &&
                rechecked.syncSource == "mediastore" &&
                msVersion.isNotEmpty() &&
                rechecked.mediaStoreVersion == msVersion &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                rechecked.mediaStoreGeneration >= 0L &&
                msGeneration > rechecked.mediaStoreGeneration
            ) {
                val delta = queryMediaStoreDelta(
                    context = context,
                    rootPath = rootPath,
                    sinceGeneration = rechecked.mediaStoreGeneration
                )
                if (delta != null) {
                    val livePaths = queryAllMediaStorePaths(context, rootPath)
                    val deletedPaths = if (livePaths != null) {
                        val existing = db.loadIndexedFilePaths(rootPath)
                        existing.filterTo(ArrayList()) { it !in livePaths }
                    } else {
                        emptyList()
                    }
                    db.applyIncrementalSync(
                        rootPath = rootPath,
                        upserts = delta,
                        deletedPaths = deletedPaths,
                        syncedAtMillis = System.currentTimeMillis(),
                        mediaStoreVersion = msVersion,
                        mediaStoreGeneration = msGeneration,
                        syncSource = "mediastore"
                    )
                    if (delta.isNotEmpty() || deletedPaths.isNotEmpty()) {
                        invalidateCategoryMemoryCaches()
                    }
                    return@withLock delta.size + deletedPaths.size
                }
            }

            // Tier 2: Single zero-FUSE bulk MediaStore.Files seed into persistent SQLite (~200-400 ms)
            val bulkMediaStore = queryAllFilesFromMediaStore(context, rootPath)
            if (bulkMediaStore != null && bulkMediaStore.isNotEmpty()) {
                db.replaceRootIndex(
                    rootPath = rootPath,
                    entries = bulkMediaStore,
                    syncedAtMillis = System.currentTimeMillis(),
                    mediaStoreVersion = msVersion,
                    mediaStoreGeneration = msGeneration,
                    syncSource = "mediastore"
                )
                invalidateCategoryMemoryCaches()
                return@withLock bulkMediaStore.size
            }

            // Tier 3: Filesystem walk fallback (e.g., secondary volume or MediaStore unavailable)
            val collected = ArrayList<FileEntry>(4096)
            val visited = HashSet<String>()
            val stack = ArrayDeque<File>()
            if (FileExplorerHardening.isSafeToTraverse(root, visited)) {
                stack.addLast(root)
            }
            var visitedCount = 0
            while (stack.isNotEmpty()) {
                coroutineContext.ensureActive()
                val current = stack.removeFirst()
                val children = current.listFiles() ?: continue
                for (child in children) {
                    if ((visitedCount++ and 63) == 0) coroutineContext.ensureActive()
                    val entry = toFileEntry(child, computeChildCount = false)
                    collected.add(entry)
                    if (child.isDirectory && !shouldSkipSystemDir(child) && FileExplorerHardening.isSafeToTraverse(child, visited)) {
                        stack.addLast(child)
                    }
                }
            }
            db.replaceRootIndex(
                rootPath = rootPath,
                entries = collected,
                syncedAtMillis = System.currentTimeMillis(),
                mediaStoreVersion = msVersion,
                mediaStoreGeneration = msGeneration,
                syncSource = "filesystem"
            )
            invalidateCategoryMemoryCaches()
            collected.size
        }
    }

    private fun isCheckpointUpToDate(
        checkpoint: IndexSyncCheckpoint,
        msVersion: String,
        msGeneration: Long
    ): Boolean {
        if (checkpoint.syncSource == "mediastore" && msVersion.isNotEmpty() && checkpoint.mediaStoreVersion == msVersion) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && msGeneration >= 0L) {
                return checkpoint.mediaStoreGeneration == msGeneration
            }
            return (System.currentTimeMillis() - checkpoint.lastSyncedMillis) <= SQLITE_INDEX_FRESHNESS_MS
        }
        return (System.currentTimeMillis() - checkpoint.lastSyncedMillis) <= SQLITE_INDEX_FRESHNESS_MS
    }

    fun isRootIndexStale(context: Context, rootPath: String): Boolean {
        val checkpoint = FileExplorerDatabase.getInstance(context).loadSyncCheckpoint(rootPath) ?: return true
        return !isCheckpointUpToDate(
            checkpoint = checkpoint,
            msVersion = currentMediaStoreVersion(context),
            msGeneration = currentMediaStoreGeneration(context)
        )
    }

    fun invalidatePersistentPaths(context: Context, affectedPaths: List<String>) {
        if (affectedPaths.isEmpty()) return
        invalidateCategoryMemoryCaches()
        runCatching {
            val db = FileExplorerDatabase.getInstance(context)
            val toDelete = ArrayList<String>()
            val toUpsertByRoot = LinkedHashMap<String, MutableList<FileEntry>>()
            val primaryRoot = primaryStorageRootPath()
            for (path in affectedPaths) {
                val file = File(path)
                if (!file.exists()) {
                    toDelete.add(path)
                } else {
                    val root = if (FileExplorerHardening.isWithinRoot(file.absolutePath, primaryRoot)) primaryRoot else (file.parent ?: primaryRoot)
                    toUpsertByRoot.getOrPut(root) { ArrayList() }.add(toFileEntry(file, computeChildCount = false))
                }
            }
            if (toDelete.isNotEmpty()) {
                db.deletePathsAndDescendants(toDelete)
            }
            toUpsertByRoot.forEach { (root, entries) ->
                db.upsertEntries(root, entries)
                entries.forEach { entry ->
                    File(entry.path).parent?.let { parent -> db.invalidateDirectorySnapshot(parent) }
                    if (entry.isDirectory) db.invalidateDirectorySnapshot(entry.path)
                }
            }
        }
    }

    fun queryCategoryCounts(
        context: Context,
        rootPath: String,
        showHidden: Boolean
    ): Map<FileCategory, Int> {
        val cacheKey = CountsCacheKey(rootPath, showHidden)
        countsMemoryCache[cacheKey]?.let { return it }
        val db = FileExplorerDatabase.getInstance(context)
        if (!db.hasSyncedRoot(rootPath)) return emptyMap()
        val counts = db.queryCategoryCounts(
            rootPath = rootPath,
            showHidden = showHidden,
            largeFileThresholdBytes = LARGE_FILE_THRESHOLD_BYTES,
            recentCutoffMillis = System.currentTimeMillis() - RECENT_WINDOW_MILLIS
        )
        if (counts.isNotEmpty()) {
            countsMemoryCache[cacheKey] = counts
        }
        return counts
    }

    /**
     * Ultra-fast, persistent, uncapped Quick Tile loader:
     * 0) Instant 0 ms in-memory cache hit when already loaded/prewarmed.
     * 1) Instant persistent SQLite query with SQL-pushed ORDER BY (no Kotlin re-sort).
     * 2) On first-ever launch before startup prewarm finishes, bulk-seeds SQLite from MediaStore
     *    in one zero-FUSE pass so all subsequent taps and app launches hit SQLite immediately.
     */
    suspend fun loadCategoryFilesFast(
        context: Context,
        rootPath: String,
        category: FileCategory,
        showHidden: Boolean,
        sortOrder: FileSortOrder? = null
    ): List<FileEntry> {
        val cacheKey = CategoryCacheKey(rootPath, category, showHidden, sortOrder)
        categoryMemoryCache[cacheKey]?.let { return it }

        val db = FileExplorerDatabase.getInstance(context)
        if (!db.hasSyncedRoot(rootPath)) {
            syncRootIndex(context, rootPath, force = false)
        }
        val now = System.currentTimeMillis()
        if (db.hasSyncedRoot(rootPath)) {
            val rows = db.queryCategory(
                rootPath = rootPath,
                category = category,
                showHidden = showHidden,
                largeFileThresholdBytes = LARGE_FILE_THRESHOLD_BYTES,
                recentCutoffMillis = now - RECENT_WINDOW_MILLIS,
                sortOrder = sortOrder,
                limit = null
            )
            categoryMemoryCache[cacheKey] = rows
            return rows
        }
        val fallback = scanCategoryFiles(rootPath, category, showHidden, maxResults = Int.MAX_VALUE)
        val sorted = if (sortOrder != null) sortEntries(fallback, sortOrder) else fallback
        categoryMemoryCache[cacheKey] = sorted
        return sorted
    }

    /**
     * Ultra-fast, persistent directory loader for all folders:
     * 0) Instant 0 ms in-memory cache hit.
     * 1) Instant persistent SQLite query (`queryDirectory` with SQL-pushed ORDER BY + foldersFirst)
     *    whenever this folder has a persisted snapshot or the root has been indexed.
     * 2) On first visit to an unindexed folder, reads via `listDirectory`, persists all children +
     *    the folder's `lastModified()` into SQLite, and caches the sorted result in memory.
     */
    fun loadDirectoryFast(
        context: Context,
        rootPath: String,
        directoryPath: String,
        showHidden: Boolean,
        sortOrder: FileSortOrder
    ): List<FileEntry> {
        val cleanDir = directoryPath.trimEnd('/').ifEmpty { "/" }
        val cacheKey = DirectoryCacheKey(cleanDir, showHidden, sortOrder)
        directoryMemoryCache[cacheKey]?.let { return it }

        val db = FileExplorerDatabase.getInstance(context)
        val hasSnapshot = db.loadDirectorySnapshot(cleanDir) != null
        if (hasSnapshot) {
            val rows = db.queryDirectory(cleanDir, showHidden, sortOrder)
            directoryMemoryCache[cacheKey] = rows
            return rows
        }
        if (db.hasSyncedRoot(rootPath)) {
            val indexedRows = db.queryDirectory(cleanDir, showHidden, sortOrder)
            if (indexedRows.isNotEmpty()) {
                directoryMemoryCache[cacheKey] = indexedRows
                return indexedRows
            }
        }
        // First visit to a folder with no snapshot yet: read live and return immediately,
        // persisting the SQLite snapshot asynchronously so large folders never wait on DB writes.
        val dirFile = File(cleanDir)
        val dirMtime = runCatching { dirFile.lastModified() }.getOrDefault(0L)
        val allChildren = listDirectory(cleanDir, showHidden = true, sortOrder = sortOrder)
        val filtered = if (showHidden) allChildren else allChildren.filter { !it.isHidden }
        directoryMemoryCache[cacheKey] = filtered
        backgroundSnapshotScope.launch {
            runCatching {
                db.replaceDirectoryChildren(
                    rootPath = rootPath,
                    directoryPath = cleanDir,
                    children = allChildren,
                    dirLastModifiedMillis = dirMtime
                )
            }
        }
        return filtered
    }

    /**
     * Cheap POSIX mtime check (`File(directoryPath).lastModified()`) against the persisted
     * SQLite `directory_snapshots` table:
     * - If `dir.lastModified()` matches the persisted snapshot, returns `null` in <0.1 ms
     *   (zero `File.listFiles()` calls, even across app launches).
     * - If the folder was modified externally (or never snapshotted), refreshes from disk,
     *   persists the new snapshot to SQLite, updates the memory cache, and returns the fresh list.
     */
    fun refreshDirectoryIfChanged(
        context: Context,
        rootPath: String,
        directoryPath: String,
        showHidden: Boolean,
        sortOrder: FileSortOrder,
        force: Boolean = false
    ): List<FileEntry>? {
        val cleanDir = directoryPath.trimEnd('/').ifEmpty { "/" }
        val dirFile = File(cleanDir)
        if (!dirFile.exists() || !dirFile.isDirectory) return null
        val dirMtime = runCatching { dirFile.lastModified() }.getOrDefault(0L)
        val db = FileExplorerDatabase.getInstance(context)
        if (!force) {
            val snapshot = db.loadDirectorySnapshot(cleanDir)
            if (snapshot != null && dirMtime > 0L && snapshot.dirLastModifiedMillis == dirMtime) {
                return null
            }
        }
        val allChildren = listDirectory(cleanDir, showHidden = true, sortOrder = sortOrder)
        // Clear any stale cached sort/hidden variants for this directory
        directoryMemoryCache.keys.removeIf { it.directoryPath == cleanDir }
        val filtered = if (showHidden) allChildren else allChildren.filter { !it.isHidden }
        directoryMemoryCache[DirectoryCacheKey(cleanDir, showHidden, sortOrder)] = filtered
        backgroundSnapshotScope.launch {
            runCatching {
                db.replaceDirectoryChildren(
                    rootPath = rootPath,
                    directoryPath = cleanDir,
                    children = allChildren,
                    dirLastModifiedMillis = dirMtime
                )
            }
        }
        return filtered
    }

    /**
     * Single zero-FUSE MediaStore.Files query returning all non-directory files under `rootPath`.
     * Excludes directories in SQL via `format != 12289` (MtpConstants.FORMAT_ASSOCIATION) so it
     * never touches `File.isDirectory` or FUSE.
     */
    private suspend fun queryAllFilesFromMediaStore(
        context: Context,
        rootPath: String
    ): List<FileEntry>? {
        val files = queryMediaStoreRows(
            context = context,
            rootPath = rootPath,
            extraSelection = null,
            extraArgs = emptyArray()
        ) ?: return null
        if (files.isEmpty()) return files

        // Synthesize unique ancestor directory rows from file paths (pure string parsing, zero FUSE calls)
        // so browsing any folder immediately has its subfolders ready in SQLite on first launch.
        val cleanRoot = rootPath.trimEnd('/')
        val dirLatestMod = HashMap<String, Long>(512)
        for (entry in files) {
            var cur = entry.path
            while (true) {
                val slash = cur.lastIndexOf('/')
                if (slash <= cleanRoot.length) break
                val parent = cur.substring(0, slash)
                val prev = dirLatestMod[parent]
                if (prev == null || entry.lastModifiedMillis > prev) {
                    dirLatestMod[parent] = entry.lastModifiedMillis
                }
                cur = parent
            }
        }
        if (dirLatestMod.isEmpty()) return files
        val combined = ArrayList<FileEntry>(files.size + dirLatestMod.size)
        combined.addAll(files)
        for ((dirPath, modMillis) in dirLatestMod) {
            val name = dirPath.substringAfterLast('/')
            if (name.isBlank()) continue
            val isHidden = name.startsWith(".") || dirPath.contains("/.")
            combined.add(
                FileEntry(
                    path = dirPath,
                    name = name,
                    isDirectory = true,
                    sizeBytes = 0L,
                    lastModifiedMillis = modMillis,
                    extension = "",
                    mimeType = "inode/directory",
                    childCount = -1,
                    isHidden = isHidden,
                    canRead = true,
                    canWrite = true,
                    category = FileCategory.ALL
                )
            )
        }
        return combined
    }

    private suspend fun queryMediaStoreDelta(
        context: Context,
        rootPath: String,
        sinceGeneration: Long
    ): List<FileEntry>? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return queryMediaStoreRows(
            context = context,
            rootPath = rootPath,
            extraSelection = "${MediaStore.MediaColumns.GENERATION_MODIFIED} > ?",
            extraArgs = arrayOf(sinceGeneration.toString())
        )
    }

    private suspend fun queryAllMediaStorePaths(
        context: Context,
        rootPath: String
    ): HashSet<String>? {
        return runCatching {
            val cleanRoot = rootPath.trimEnd('/')
            val uri = MediaStore.Files.getContentUri("external")
            val projection = arrayOf(MediaStore.Files.FileColumns.DATA)
            val selection = "${MediaStore.Files.FileColumns.DATA} LIKE ? AND format != $MTP_FORMAT_ASSOCIATION"
            val args = arrayOf("$cleanRoot/%")
            context.contentResolver.query(uri, projection, selection, args, null)?.use { cursor ->
                val dataIdx = cursor.getColumnIndex(MediaStore.Files.FileColumns.DATA)
                if (dataIdx < 0) return null
                val paths = HashSet<String>((cursor.count.coerceAtLeast(16) * 4) / 3 + 1)
                var row = 0
                while (cursor.moveToNext()) {
                    if ((row++ and 511) == 0) coroutineContext.ensureActive()
                    val p = cursor.getString(dataIdx) ?: continue
                    if (p.contains("/Android/data/") || p.contains("/Android/obb/")) continue
                    paths.add(p)
                }
                paths
            }
        }.getOrNull()
    }

    private suspend fun queryMediaStoreRows(
        context: Context,
        rootPath: String,
        extraSelection: String?,
        extraArgs: Array<String>
    ): List<FileEntry>? {
        return runCatching {
            val cleanRoot = rootPath.trimEnd('/')
            val uri = MediaStore.Files.getContentUri("external")
            val projection = arrayOf(
                MediaStore.Files.FileColumns.DATA,
                MediaStore.Files.FileColumns.DISPLAY_NAME,
                MediaStore.Files.FileColumns.SIZE,
                MediaStore.Files.FileColumns.DATE_MODIFIED,
                MediaStore.Files.FileColumns.MIME_TYPE
            )
            val selection = StringBuilder(
                "${MediaStore.Files.FileColumns.DATA} LIKE ? AND format != $MTP_FORMAT_ASSOCIATION AND ${MediaStore.Files.FileColumns.SIZE} >= 0"
            )
            val args = ArrayList<String>(1 + extraArgs.size).apply {
                add("$cleanRoot/%")
                addAll(extraArgs)
            }
            if (!extraSelection.isNullOrBlank()) {
                selection.append(" AND (").append(extraSelection).append(")")
            }
            context.contentResolver.query(uri, projection, selection.toString(), args.toTypedArray(), null)?.use { cursor ->
                val dataIdx = cursor.getColumnIndex(MediaStore.Files.FileColumns.DATA)
                val nameIdx = cursor.getColumnIndex(MediaStore.Files.FileColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(MediaStore.Files.FileColumns.SIZE)
                val modIdx = cursor.getColumnIndex(MediaStore.Files.FileColumns.DATE_MODIFIED)
                val mimeIdx = cursor.getColumnIndex(MediaStore.Files.FileColumns.MIME_TYPE)
                if (dataIdx < 0) return null
                val results = ArrayList<FileEntry>(cursor.count.coerceAtLeast(64))
                var rowCount = 0
                while (cursor.moveToNext()) {
                    if ((rowCount++ and 255) == 0) coroutineContext.ensureActive()
                    val filePath = cursor.getString(dataIdx) ?: continue
                    if (filePath.contains("/Android/data/") || filePath.contains("/Android/obb/")) continue
                    val slashIdx = filePath.lastIndexOf('/')
                    val fallbackName = if (slashIdx >= 0 && slashIdx + 1 < filePath.length) {
                        filePath.substring(slashIdx + 1)
                    } else {
                        filePath
                    }
                    val name = (if (nameIdx >= 0) cursor.getString(nameIdx) else null)
                        ?.takeIf { it.isNotBlank() }
                        ?: fallbackName
                    if (name.isBlank()) continue
                    val isHidden = name.startsWith(".") || filePath.contains("/.")
                    val dotIdx = name.lastIndexOf('.')
                    val ext = if (dotIdx > 0 && dotIdx + 1 < name.length) {
                        name.substring(dotIdx + 1).lowercase(Locale.ROOT)
                    } else {
                        ""
                    }
                    val size = if (sizeIdx >= 0) cursor.getLong(sizeIdx).coerceAtLeast(0L) else 0L
                    val modMillis = if (modIdx >= 0) cursor.getLong(modIdx) * 1000L else 0L
                    val mime = (if (mimeIdx >= 0) cursor.getString(mimeIdx) else null)
                        ?.takeIf { it.isNotBlank() }
                        ?: resolveMimeType(ext)
                    val classified = classifyCategory(ext)
                    results.add(
                        FileEntry(
                            path = filePath,
                            name = name,
                            isDirectory = false,
                            sizeBytes = size,
                            lastModifiedMillis = modMillis,
                            extension = ext,
                            mimeType = mime,
                            childCount = -1,
                            isHidden = isHidden,
                            canRead = true,
                            canWrite = true,
                            category = classified
                        )
                    )
                }
                results
            }
        }.getOrNull()
    }

    suspend fun searchAdvancedWithIndex(
        context: Context,
        rootPath: String,
        scopePath: String,
        query: String,
        filter: FileSearchFilter,
        maxResults: Int = MAX_SEARCH_RESULTS
    ): List<FileEntry> {
        val now = System.currentTimeMillis()
        val compiled = FileExplorerSearchEngine.compile(query, filter, now)
        val effFilter = compiled.effectiveFilter
        if (!compiled.hasTextQuery && !effFilter.hasActiveConstraints &&
            compiled.extensions.isEmpty() && !compiled.filesOnly &&
            compiled.pathIncludes.isEmpty() && compiled.pathExcludes.isEmpty()
        ) {
            return emptyList()
        }

        val db = FileExplorerDatabase.getInstance(context)
        if (!db.hasSyncedRoot(rootPath)) {
            // Seed SQLite in one zero-FUSE MediaStore pass (~200-400 ms) instead of falling back
            // to a slow FUSE File.listFiles() walk over full storage.
            runCatching { syncRootIndex(context, rootPath, force = false) }
        }

        if (db.hasSyncedRoot(rootPath)) {
            val hints = compiled.sqlHints
            val recentCutoff = now - RECENT_WINDOW_MILLIS
            val includeSubfolders = effFilter.includeSubfolders
            val skipSqlSort = compiled.hasTextQuery && (maxResults <= 0 || maxResults == Int.MAX_VALUE)
            val coroCtx = coroutineContext

            coroCtx.ensureActive()

            // Pure regex / negation-only / complex multi-branch queries without FTS or LIKE:
            // stream directly in SQLite with zero FileEntry allocation for non-matches (uncapped).
            if (compiled.hasTextQuery && !hints.canUseFtsFastPath && hints.likeTokens.isEmpty()) {
                return db.streamFuzzySearchIndexedFiles(
                    rootPath = rootPath,
                    scopePath = scopePath,
                    includeSubfolders = includeSubfolders,
                    compiled = compiled,
                    largeFileThresholdBytes = LARGE_FILE_THRESHOLD_BYTES,
                    recentCutoffMillis = recentCutoff,
                    maxResults = maxResults,
                    isCancelled = { !coroCtx.isActive }
                )
            }

            // Tier 1: O(log N) SQLite FTS4 (or direct SQL filter when no text query), 100% uncapped.
            val stage1 = when {
                hints.canUseFtsFastPath -> db.searchIndexedFiles(
                    rootPath = rootPath,
                    scopePath = scopePath,
                    includeSubfolders = includeSubfolders,
                    hints = hints,
                    largeFileThresholdBytes = LARGE_FILE_THRESHOLD_BYTES,
                    recentCutoffMillis = recentCutoff,
                    useFts = true,
                    useLikePreFilter = false,
                    limit = maxResults,
                    skipSqlSort = skipSqlSort
                )
                hints.likeTokens.isNotEmpty() -> db.searchIndexedFiles(
                    rootPath = rootPath,
                    scopePath = scopePath,
                    includeSubfolders = includeSubfolders,
                    hints = hints,
                    largeFileThresholdBytes = LARGE_FILE_THRESHOLD_BYTES,
                    recentCutoffMillis = recentCutoff,
                    useFts = false,
                    useLikePreFilter = true,
                    limit = maxResults,
                    skipSqlSort = skipSqlSort
                )
                else -> db.searchIndexedFiles(
                    rootPath = rootPath,
                    scopePath = scopePath,
                    includeSubfolders = includeSubfolders,
                    hints = hints,
                    largeFileThresholdBytes = LARGE_FILE_THRESHOLD_BYTES,
                    recentCutoffMillis = recentCutoff,
                    useFts = false,
                    useLikePreFilter = false,
                    limit = maxResults,
                    skipSqlSort = false
                )
            }

            coroCtx.ensureActive()
            val stage1Ranked = FileExplorerSearchEngine.filterAndRank(
                candidates = stage1,
                compiled = compiled,
                scopeRootPath = scopePath,
                maxResults = maxResults,
                nowMillis = now
            )
            if (stage1Ranked.isNotEmpty() || !compiled.hasTextQuery) {
                return stage1Ranked
            }

            // Tier 2: Uncapped SQLite native-C LIKE substring pass (catches mid-word substrings
            // like "voice" in "invoice.pdf" when FTS4 prefix index returned 0 hits).
            if (hints.canUseFtsFastPath && hints.likeTokens.isNotEmpty()) {
                coroCtx.ensureActive()
                val likeHits = db.searchIndexedFiles(
                    rootPath = rootPath,
                    scopePath = scopePath,
                    includeSubfolders = includeSubfolders,
                    hints = hints,
                    largeFileThresholdBytes = LARGE_FILE_THRESHOLD_BYTES,
                    recentCutoffMillis = recentCutoff,
                    useFts = false,
                    useLikePreFilter = true,
                    limit = maxResults,
                    skipSqlSort = skipSqlSort
                )
                coroCtx.ensureActive()
                val stage2Ranked = FileExplorerSearchEngine.filterAndRank(
                    candidates = likeHits,
                    compiled = compiled,
                    scopeRootPath = scopePath,
                    maxResults = maxResults,
                    nowMillis = now
                )
                if (stage2Ranked.isNotEmpty()) {
                    return stage2Ranked
                }
            }

            // Tier 3: Uncapped, zero-allocation streaming fuzzy/diacritic fallback across 100% of
            // storage ONLY when exact/FTS/LIKE returned 0 hits (e.g. typos like "invocie" or accents).
            if (hints.supportsFuzzyFallback) {
                coroCtx.ensureActive()
                return db.streamFuzzySearchIndexedFiles(
                    rootPath = rootPath,
                    scopePath = scopePath,
                    includeSubfolders = includeSubfolders,
                    compiled = compiled,
                    largeFileThresholdBytes = LARGE_FILE_THRESHOLD_BYTES,
                    recentCutoffMillis = recentCutoff,
                    maxResults = maxResults,
                    isCancelled = { !coroCtx.isActive }
                )
            }

            return emptyList()
        }
        return searchAdvanced(scopePath, query, filter, maxResults)
    }

    /**
     * Full-storage Everything-speed content search backed by the persistent SQLite FTS4
     * content index (`file_content_fts`), with zero global file-count cap.
     *
     * - Normal queries run in O(log N) via SQLite FTS4 `MATCH` + native `snippet(...)`.
     * - Regex/wildcard queries stream directly over `file_content_fts` in SQLite without disk/ZIP/PDF re-parsing.
     * - Automatically kicks off incremental full-storage background indexing if any files are still unindexed.
     */
    suspend fun searchFileContents(
        context: Context,
        rootPath: String,
        scopePath: String,
        query: String,
        filter: FileSearchFilter,
        excludePaths: Set<String> = emptySet(),
        maxResults: Int = Int.MAX_VALUE
    ): List<FileContentMatch> {
        val now = System.currentTimeMillis()
        val compiled = FileExplorerSearchEngine.compile(query, filter, now)
        val effFilter = compiled.effectiveFilter
        if (!compiled.hasTextQuery || effFilter.foldersOnly) return emptyList()
        if (!FileContentSearchEngine.isCategoryCompatibleWithContentSearch(effFilter.category)) {
            return emptyList()
        }

        val db = FileExplorerDatabase.getInstance(context)
        if (!db.hasSyncedRoot(rootPath)) {
            runCatching { syncRootIndex(context, rootPath, force = false) }
        }
        if (db.hasSyncedRoot(rootPath)) {
            // Ensure background full-storage indexer is running for any new/modified/unindexed files
            FileContentSearchEngine.startBackgroundIndexing(context, rootPath)

            val coroCtx = coroutineContext
            coroCtx.ensureActive()
            val contentFtsExpr = FileExplorerSearchEngine.buildContentFtsExpression(compiled)
            val recentCutoff = now - RECENT_WINDOW_MILLIS

            val rawMatches = if (!contentFtsExpr.isNullOrBlank()) {
                db.searchIndexedContentsFts(
                    rootPath = rootPath,
                    scopePath = scopePath,
                    includeSubfolders = effFilter.includeSubfolders,
                    hints = compiled.sqlHints,
                    ftsExpression = contentFtsExpr,
                    largeFileThresholdBytes = LARGE_FILE_THRESHOLD_BYTES,
                    recentCutoffMillis = recentCutoff,
                    limit = maxResults
                )
            } else {
                db.scanIndexedContentsInDb(
                    rootPath = rootPath,
                    scopePath = scopePath,
                    includeSubfolders = effFilter.includeSubfolders,
                    hints = compiled.sqlHints,
                    compiled = compiled,
                    largeFileThresholdBytes = LARGE_FILE_THRESHOLD_BYTES,
                    recentCutoffMillis = recentCutoff,
                    limit = maxResults,
                    isCancelled = { !coroCtx.isActive }
                )
            }

            // Apply pathExcludes and excludePaths cleanly
            return rawMatches.filter { match ->
                if (match.entry.path in excludePaths) return@filter false
                FileExplorerSearchEngine.matchesStructuredFilter(match.entry, compiled, now)
            }
        }

        // Fallback if MediaStore & filesystem sync could not populate SQLite: uncapped live scan
        val candidates = collectLiveContentCandidates(scopePath, compiled, maxCandidates = Int.MAX_VALUE, nowMillis = now)
        val filteredCandidates = if (excludePaths.isEmpty()) {
            candidates
        } else {
            candidates.filter { it.path !in excludePaths }
        }
        if (filteredCandidates.isEmpty()) return emptyList()

        return FileContentSearchEngine.searchCandidates(
            candidates = filteredCandidates,
            compiled = compiled,
            maxResults = maxResults,
            nowMillis = now
        )
    }

    private suspend fun collectLiveContentCandidates(
        scopePath: String,
        compiled: FileExplorerSearchEngine.CompiledFileSearch,
        maxCandidates: Int,
        nowMillis: Long
    ): List<FileEntry> {
        val root = File(scopePath)
        if (!root.exists() || !root.isDirectory) return emptyList()
        val effFilter = compiled.effectiveFilter
        if (!effFilter.includeSubfolders) {
            return root.listFiles().orEmpty()
                .asSequence()
                .filter { !it.isDirectory && (effFilter.showHidden || !it.name.startsWith(".")) }
                .map { toFileEntry(it, computeChildCount = false) }
                .filter {
                    FileContentSearchEngine.isContentSearchable(it) &&
                        FileExplorerSearchEngine.matchesStructuredFilter(it, compiled, nowMillis)
                }
                .sortedByDescending { it.lastModifiedMillis }
                .take(maxCandidates)
                .toList()
        }

        val out = ArrayList<FileEntry>(minOf(maxCandidates, 256))
        val visited = HashSet<String>()
        val stack = ArrayDeque<File>()
        if (FileExplorerHardening.isSafeToTraverse(root, visited)) {
            stack.addLast(root)
        }
        var seen = 0
        while (stack.isNotEmpty() && out.size < maxCandidates) {
            coroutineContext.ensureActive()
            val dir = stack.removeFirst()
            val children = dir.listFiles() ?: continue
            for (child in children) {
                if ((seen++ and 31) == 0) coroutineContext.ensureActive()
                if (!effFilter.showHidden && child.name.startsWith(".")) continue
                if (child.isDirectory) {
                    if (!shouldSkipSystemDir(child) && FileExplorerHardening.isSafeToTraverse(child, visited)) {
                        stack.addLast(child)
                    }
                } else {
                    val entry = toFileEntry(child, computeChildCount = false)
                    if (FileContentSearchEngine.isContentSearchable(entry) &&
                        FileExplorerSearchEngine.matchesStructuredFilter(entry, compiled, nowMillis)
                    ) {
                        out.add(entry)
                        if (out.size >= maxCandidates) break
                    }
                }
            }
        }
        out.sortByDescending { it.lastModifiedMillis }
        return out
    }

    suspend fun scanCategoryFiles(
        rootPath: String,
        category: FileCategory,
        showHidden: Boolean,
        maxResults: Int = Int.MAX_VALUE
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
        if (!FileExplorerHardening.isWithinRoot(target.absolutePath, parentPath)) {
            return FileOperationResult(0, 1, "Blocked unsafe path outside parent folder")
        }
        if (target.exists()) {
            return FileOperationResult(0, 1, "\"$cleanName\" already exists")
        }
        return if (target.mkdirs()) {
            invalidateSearchIndex(parentPath)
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
            writeTextAtomically(target, initialContent)
            invalidateSearchIndex(parentPath)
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
            invalidateSearchIndex(parent.absolutePath)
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
                invalidateSearchIndex(file.parent)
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
        return FileOperationResult(success, failure, msg, affected.take(MAX_SCANNER_AFFECTED_PATHS))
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
                    invalidateSearchIndex(src.parent)
                }
                invalidateSearchIndex(destDir.absolutePath)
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
        return FileOperationResult(success, failure, msg, affected.take(MAX_SCANNER_AFFECTED_PATHS))
    }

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
            resolveNonConflictingTarget(parentDir, rawTarget.name, isDirectory = false)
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
            invalidateSearchIndex(parentDir.absolutePath)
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
        val targetDir = resolveNonConflictingTarget(File(destinationParentPath), baseName, isDirectory = true)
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
                        if (affected.size < MAX_SCANNER_AFFECTED_PATHS) {
                            affected.add(outFile.absolutePath)
                        }
                        onProgress?.invoke(outFile.name, extractedCount)
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
            invalidateSearchIndex(destinationParentPath)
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
        if (file.length() > MAX_TEXT_EDITOR_BYTES) {
            error("File is larger than 512 KB; open with an external editor")
        }
        file.readText(Charsets.UTF_8)
    }

    /**
     * Reads a text file either in full (when <= [MAX_TEXT_EDITOR_BYTES] at offset 0 with default
     * page size) or as a UTF-8-safe, newline-aligned chunk for arbitrarily large files.
     */
    fun readTextChunk(
        path: String,
        offset: Long = 0L,
        maxBytes: Int = LARGE_TEXT_CHUNK_BYTES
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
        if (safeOffset == 0L && totalBytes <= MAX_TEXT_EDITOR_BYTES && maxBytes >= LARGE_TEXT_CHUNK_BYTES) {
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

    private fun writeTextAtomically(target: File, content: String) {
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
            if (!file.exists() || !file.isFile) return false
            val contentUri = FileExplorerHardening.safeGetShareableUri(context, file) ?: return false
            val isApk = entry.extension.equals("apk", ignoreCase = true) ||
                entry.mimeType.equals("application/vnd.android.package-archive", ignoreCase = true)
            if (isApk) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                    !context.packageManager.canRequestPackageInstalls()
                ) {
                    val settingsIntent = Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:${context.packageName}")
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(settingsIntent)
                    return true
                }
                val installIntent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(contentUri, "application/vnd.android.package-archive")
                    clipData = ClipData.newRawUri(entry.name, contentUri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(installIntent)
                return true
            }
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, entry.mimeType.ifBlank { "*/*" })
                clipData = ClipData.newRawUri(entry.name, contentUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(Intent.createChooser(intent, "Open ${entry.name}").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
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
        while (stack.isNotEmpty() && out.size < MAX_SCANNER_AFFECTED_PATHS) {
            val cur = stack.removeFirst()
            cur.listFiles()?.forEach { child ->
                if (out.size >= MAX_SCANNER_AFFECTED_PATHS) return@forEach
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
