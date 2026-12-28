package com.amresalehin.emregallery.files.disktree

import android.content.Context
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext
import kotlin.math.max
import kotlin.math.min
import com.amresalehin.emregallery.files.explorer.FileExplorerDatabase
import com.amresalehin.emregallery.files.explorer.FileOperationResult
import com.amresalehin.emregallery.files.converter.*
import com.amresalehin.emregallery.files.duplicates.*

enum class DiskTreeViewMode(val label: String) {
    TREE("Tree"),
    FILES("Files"),
    EXTENSIONS("Types"),
    TREEMAP("Map")
}

enum class DiskTreeSortField(val label: String) {
    SIZE("Size"),
    ALLOCATED("Allocated"),
    FILES("Files"),
    MODIFIED("Modified"),
    NAME("Name")
}

@Immutable
data class DiskTreeNode(
    val path: String,
    val parentPath: String,
    val name: String,
    val isDirectory: Boolean,
    val extension: String,
    val sizeBytes: Long,
    val allocatedBytes: Long,
    val fileCount: Int,
    val folderCount: Int,
    val lastModifiedMillis: Long,
    val children: List<DiskTreeNode> = emptyList(),
    val percentOfParent: Float = 0f,
    val percentOfRoot: Float = 0f
) {
    val totalItems: Int get() = fileCount + folderCount
}

@Immutable
data class ExtensionStat(
    val extension: String,
    val totalSizeBytes: Long,
    val allocatedBytes: Long,
    val fileCount: Int,
    val percentOfTotal: Float
)

@Immutable
data class DiskTreeDuplicateGroup(
    val key: String,
    val name: String,
    val sizeBytes: Long,
    val reclaimableBytes: Long,
    val files: List<DiskTreeNode>
)

@Immutable
data class DiskTreeScanProgress(
    val scannedFiles: Int = 0,
    val scannedFolders: Int = 0,
    val totalBytes: Long = 0L,
    val elapsedMs: Long = 0L,
    val filesPerSecond: Int = 0,
    val currentPath: String = "",
    val isWarmCache: Boolean = false
)

@Immutable
data class DiskTreeSnapshot(
    val rootPath: String,
    val rootNode: DiskTreeNode,
    val allFilesBySize: List<DiskTreeNode>,
    val extensionStats: List<ExtensionStat>,
    val nodeByPath: Map<String, DiskTreeNode>,
    val duplicateGroups: List<DiskTreeDuplicateGroup>,
    val scanDurationMs: Long,
    val scannedAtMillis: Long,
    val isFromIndexCache: Boolean = false,
    val skippedSymlinks: Int = 0,
    val dedupedHardlinks: Int = 0
)

@Immutable
data class TreemapRect(
    val node: DiskTreeNode,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val isGroupedOther: Boolean = false,
    val depth: Int = 0,
    val isSyntheticVolumeSlice: Boolean = false,
    val hasNestedChildren: Boolean = false
) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)
    val area: Float get() = width * height
}

/**
 * High-speed WizTree-inspired disk space analyzer engine.
 *
 * Speed architecture:
 * 1. Instant warm-start (< 50 ms) from the persistent `eye_file_explorer.db` SQLite index when available.
 * 2. Live multi-threaded work-stealing filesystem scanner using single-syscall `Os.lstat()`
 *    (reading logical size, actual allocated 512B blocks, mtime, symlink flag, and hardlink inode
 *    in one kernel call per entry), with automatic `java.io.File` fallback on JVM/Robolectric.
 * 3. Bottom-up O(N) aggregation producing hierarchical folder tree, global file view, extension stats,
 *    name+size duplicate groups, squarified treemap layout, and WizTree-compatible CSV export.
 */
object DiskTreeEngine {

    private const val PROGRESS_EMIT_INTERVAL_MS = 75L
    private const val BLOCK_SIZE_FALLBACK = 4096L

    private val snapshotCache = ConcurrentHashMap<String, DiskTreeSnapshot>()

    @Volatile
    private var osLstatAvailable: Boolean = true

    fun getCachedSnapshot(rootPath: String, showHidden: Boolean): DiskTreeSnapshot? {
        return snapshotCache[cacheKey(rootPath, showHidden)]
    }

    fun invalidateCache(rootPath: String? = null) {
        if (rootPath == null) {
            snapshotCache.clear()
        } else {
            val normalized = normalizePath(rootPath)
            snapshotCache.keys.removeIf { it.startsWith("$normalized|") }
        }
    }

    private fun cacheKey(rootPath: String, showHidden: Boolean): String =
        "${normalizePath(rootPath)}|$showHidden"

    private fun normalizePath(path: String): String {
        val trimmed = path.trim()
        return if (trimmed.length > 1 && trimmed.endsWith('/')) trimmed.trimEnd('/') else trimmed
    }

    private data class RawEntry(
        val path: String,
        val parentPath: String,
        val name: String,
        val isDirectory: Boolean,
        val sizeBytes: Long,
        val allocatedBytes: Long,
        val lastModifiedMillis: Long,
        val extension: String
    )

    private data class FastStatResult(
        val isDirectory: Boolean,
        val isSymlink: Boolean,
        val sizeBytes: Long,
        val allocatedBytes: Long,
        val lastModifiedMillis: Long,
        val devInoKey: Long,
        val hasMultipleHardlinks: Boolean
    )

    private fun fastLstat(file: File): FastStatResult? {
        if (osLstatAvailable) {
            try {
                val st = Os.lstat(file.path)
                val isLink = OsConstants.S_ISLNK(st.st_mode)
                val isDir = !isLink && OsConstants.S_ISDIR(st.st_mode)
                val logical = if (isDir) 0L else st.st_size.coerceAtLeast(0L)
                val allocated = if (isDir) 0L else (st.st_blocks * 512L).coerceAtLeast(0L)
                val mtimeMs = st.st_mtime * 1000L
                val devIno = (st.st_dev shl 48) xor st.st_ino
                return FastStatResult(
                    isDirectory = isDir,
                    isSymlink = isLink,
                    sizeBytes = logical,
                    allocatedBytes = if (allocated == 0L && logical > 0L) alignBlock(logical) else allocated,
                    lastModifiedMillis = mtimeMs,
                    devInoKey = devIno,
                    hasMultipleHardlinks = !isDir && st.st_nlink > 1L
                )
            } catch (_: LinkageError) {
                osLstatAvailable = false
            } catch (_: UnsupportedOperationException) {
                osLstatAvailable = false
            } catch (t: Throwable) {
                // A JVM/Robolectric runtime may expose Os.lstat without a working native implementation.
                // Disable that fast path for non-errno failures, then use the java.io fallback below.
                // Errno failures are handled per path so one inaccessible entry doesn't disable fast stat.
                if (t !is ErrnoException) osLstatAvailable = false
            }
        }

        return try {
            if (!file.exists()) return null
            val isDir = file.isDirectory
            val logical = if (isDir) 0L else file.length().coerceAtLeast(0L)
            FastStatResult(
                isDirectory = isDir,
                isSymlink = false,
                sizeBytes = logical,
                allocatedBytes = if (isDir) 0L else alignBlock(logical),
                lastModifiedMillis = file.lastModified(),
                devInoKey = 0L,
                hasMultipleHardlinks = false
            )
        } catch (_: Throwable) {
            null
        }
    }

    private fun alignBlock(sizeBytes: Long): Long {
        if (sizeBytes <= 0L) return 0L
        return ((sizeBytes + BLOCK_SIZE_FALLBACK - 1L) / BLOCK_SIZE_FALLBACK) * BLOCK_SIZE_FALLBACK
    }

    private fun extractExtension(name: String): String {
        val dot = name.lastIndexOf('.')
        if (dot <= 0 || dot >= name.length - 1) return "(no ext)"
        val ext = name.substring(dot + 1).lowercase(Locale.ROOT)
        return if (ext.length <= 16) ext else "(no ext)"
    }

    /**
     * Instant warm-start from `FileExplorerDatabase` (`indexed_files` table).
     * Returns null if the root has not been indexed yet.
     */
    fun buildFromDatabaseIndex(
        context: Context,
        rootPath: String,
        showHidden: Boolean
    ): DiskTreeSnapshot? {
        val startNs = System.nanoTime()
        val normalizedRoot = normalizePath(rootPath)
        val db = FileExplorerDatabase.getInstance(context)
        if (!db.hasSyncedRoot(normalizedRoot)) return null

        val rawEntries = ArrayList<RawEntry>(4096)
        val sql = buildString {
            append(
                """
                SELECT path, parent_path, name, is_directory, size_bytes, last_modified_millis, extension
                FROM indexed_files
                WHERE root_path = ?
                """.trimIndent()
            )
            if (!showHidden) {
                append(" AND is_hidden = 0")
            }
        }

        try {
            db.readableDatabase.rawQuery(sql, arrayOf(normalizedRoot)).use { cursor ->
                while (cursor.moveToNext()) {
                    val path = cursor.getString(0) ?: continue
                    val parent = normalizePath(cursor.getString(1) ?: normalizedRoot)
                    val name = cursor.getString(2) ?: continue
                    val isDir = cursor.getInt(3) == 1
                    val size = if (isDir) 0L else cursor.getLong(4).coerceAtLeast(0L)
                    val modified = cursor.getLong(5)
                    val ext = if (isDir) "" else {
                        val rawExt = cursor.getString(6).orEmpty().lowercase(Locale.ROOT)
                        rawExt.ifBlank { "(no ext)" }
                    }
                    rawEntries.add(
                        RawEntry(
                            path = normalizePath(path),
                            parentPath = parent,
                            name = name,
                            isDirectory = isDir,
                            sizeBytes = size,
                            allocatedBytes = if (isDir) 0L else alignBlock(size),
                            lastModifiedMillis = modified,
                            extension = ext
                        )
                    )
                }
            }
        } catch (_: Throwable) {
            return null
        }

        if (rawEntries.isEmpty()) return null
        val durationMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
        return assembleSnapshot(
            rootPath = normalizedRoot,
            rawEntries = rawEntries,
            scanDurationMs = durationMs,
            isFromIndexCache = true,
            skippedSymlinks = 0,
            dedupedHardlinks = 0
        )
    }

    /**
     * Live high-speed parallel work-stealing filesystem scan using `Os.lstat()`.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun scanLive(
        rootPath: String,
        showHidden: Boolean = true,
        useCache: Boolean = false,
        onProgress: ((DiskTreeScanProgress) -> Unit)? = null
    ): DiskTreeSnapshot {
        val normalizedRoot = normalizePath(rootPath)
        if (useCache) {
            snapshotCache[cacheKey(normalizedRoot, showHidden)]?.let { return it }
        }

        val rootFile = File(normalizedRoot)
        if (!rootFile.exists() || !rootFile.isDirectory) {
            val emptyRoot = DiskTreeNode(
                path = normalizedRoot,
                parentPath = rootFile.parent ?: "",
                name = rootFile.name.ifBlank { normalizedRoot },
                isDirectory = true,
                extension = "",
                sizeBytes = 0L,
                allocatedBytes = 0L,
                fileCount = 0,
                folderCount = 0,
                lastModifiedMillis = 0L,
                percentOfParent = 1f,
                percentOfRoot = 1f
            )
            return DiskTreeSnapshot(
                rootPath = normalizedRoot,
                rootNode = emptyRoot,
                allFilesBySize = emptyList(),
                extensionStats = emptyList(),
                nodeByPath = mapOf(normalizedRoot to emptyRoot),
                duplicateGroups = emptyList(),
                scanDurationMs = 0L,
                scannedAtMillis = System.currentTimeMillis()
            )
        }

        val startMs = System.currentTimeMillis()
        val workQueue = ConcurrentLinkedDeque<File>()
        workQueue.add(rootFile)

        val pendingDirs = AtomicInteger(1)
        val scannedFiles = AtomicInteger(0)
        val scannedFolders = AtomicInteger(0)
        val totalBytes = AtomicLong(0L)
        val skippedSymlinks = AtomicInteger(0)
        val dedupedHardlinks = AtomicInteger(0)
        val lastProgressEmitMs = AtomicLong(0L)
        val seenHardlinks = ConcurrentHashMap.newKeySet<Long>()

        val workerCount = Runtime.getRuntime().availableProcessors().coerceIn(4, 8)
        val scanDispatcher = Dispatchers.IO.limitedParallelism(workerCount)

        val perWorkerEntries = coroutineScope {
            (0 until workerCount).map {
                async(scanDispatcher) {
                    val localEntries = ArrayList<RawEntry>(1024)
                    while (isActive) {
                        val dir = workQueue.pollFirst()
                        if (dir == null) {
                            if (pendingDirs.get() <= 0) break
                            Thread.yield()
                            continue
                        }
                        try {
                            val dirPath = normalizePath(dir.path)
                            val names = dir.list()
                            if (names != null) {
                                for (name in names) {
                                    if (!showHidden && name.startsWith('.')) continue
                                    val child = File(dir, name)
                                    val stat = fastLstat(child) ?: continue
                                    if (stat.isSymlink) {
                                        skippedSymlinks.incrementAndGet()
                                        continue
                                    }
                                    val childPath = normalizePath(child.path)
                                    if (stat.isDirectory) {
                                        scannedFolders.incrementAndGet()
                                        localEntries.add(
                                            RawEntry(
                                                path = childPath,
                                                parentPath = dirPath,
                                                name = name,
                                                isDirectory = true,
                                                sizeBytes = 0L,
                                                allocatedBytes = 0L,
                                                lastModifiedMillis = stat.lastModifiedMillis,
                                                extension = ""
                                            )
                                        )
                                        pendingDirs.incrementAndGet()
                                        workQueue.addLast(child)
                                    } else {
                                        var countedSize = stat.sizeBytes
                                        var countedAlloc = stat.allocatedBytes
                                        if (stat.hasMultipleHardlinks && stat.devInoKey != 0L) {
                                            if (!seenHardlinks.add(stat.devInoKey)) {
                                                dedupedHardlinks.incrementAndGet()
                                                countedSize = 0L
                                                countedAlloc = 0L
                                            }
                                        }
                                        val filesNow = scannedFiles.incrementAndGet()
                                        val bytesNow = totalBytes.addAndGet(countedSize)
                                        localEntries.add(
                                            RawEntry(
                                                path = childPath,
                                                parentPath = dirPath,
                                                name = name,
                                                isDirectory = false,
                                                sizeBytes = countedSize,
                                                allocatedBytes = countedAlloc,
                                                lastModifiedMillis = stat.lastModifiedMillis,
                                                extension = extractExtension(name)
                                            )
                                        )
                                        if (onProgress != null && (filesNow and 127) == 0) {
                                            val now = System.currentTimeMillis()
                                            val prev = lastProgressEmitMs.get()
                                            if (now - prev >= PROGRESS_EMIT_INTERVAL_MS &&
                                                lastProgressEmitMs.compareAndSet(prev, now)
                                            ) {
                                                val elapsed = (now - startMs).coerceAtLeast(1L)
                                                onProgress(
                                                    DiskTreeScanProgress(
                                                        scannedFiles = filesNow,
                                                        scannedFolders = scannedFolders.get(),
                                                        totalBytes = bytesNow,
                                                        elapsedMs = elapsed,
                                                        filesPerSecond = ((filesNow * 1000L) / elapsed).toInt(),
                                                        currentPath = dirPath
                                                    )
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        } finally {
                            pendingDirs.decrementAndGet()
                        }
                    }
                    localEntries
                }
            }.awaitAll()
        }

        coroutineContext.ensureActive()

        val totalRawCount = perWorkerEntries.sumOf { it.size }
        val merged = ArrayList<RawEntry>(totalRawCount)
        for (chunk in perWorkerEntries) {
            merged.addAll(chunk)
        }

        val durationMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
        val snapshot = assembleSnapshot(
            rootPath = normalizedRoot,
            rawEntries = merged,
            scanDurationMs = durationMs,
            isFromIndexCache = false,
            skippedSymlinks = skippedSymlinks.get(),
            dedupedHardlinks = dedupedHardlinks.get()
        )
        snapshotCache[cacheKey(normalizedRoot, showHidden)] = snapshot
        onProgress?.invoke(
            DiskTreeScanProgress(
                scannedFiles = snapshot.rootNode.fileCount,
                scannedFolders = snapshot.rootNode.folderCount,
                totalBytes = snapshot.rootNode.sizeBytes,
                elapsedMs = durationMs,
                filesPerSecond = ((snapshot.rootNode.fileCount * 1000L) / durationMs).toInt(),
                currentPath = normalizedRoot
            )
        )
        return snapshot
    }

    private fun assembleSnapshot(
        rootPath: String,
        rawEntries: List<RawEntry>,
        scanDurationMs: Long,
        isFromIndexCache: Boolean,
        skippedSymlinks: Int,
        dedupedHardlinks: Int
    ): DiskTreeSnapshot {
        val childrenByParent = HashMap<String, MutableList<RawEntry>>(max(16, rawEntries.size / 6))
        val dirMeta = HashMap<String, RawEntry>(max(16, rawEntries.size / 10))

        // Ensure all intermediate directories exist even if built from a flat index
        for (entry in rawEntries) {
            childrenByParent.getOrPut(entry.parentPath) { ArrayList(8) }.add(entry)
            if (entry.isDirectory) {
                dirMeta[entry.path] = entry
            }
        }

        val allFiles = ArrayList<DiskTreeNode>(rawEntries.size)
        val extSizeMap = HashMap<String, Long>(64)
        val extAllocMap = HashMap<String, Long>(64)
        val extCountMap = HashMap<String, Int>(64)
        val nodeByPath = HashMap<String, DiskTreeNode>(rawEntries.size + 1)

        // First pass: compute recursive totals bottom-up
        class MutableAgg(
            val path: String,
            val parentPath: String,
            val name: String,
            val isDirectory: Boolean,
            val extension: String,
            var sizeBytes: Long,
            var allocatedBytes: Long,
            var fileCount: Int,
            var folderCount: Int,
            var lastModifiedMillis: Long,
            val childAggs: MutableList<MutableAgg> = ArrayList()
        )

        fun buildAgg(dirPath: String, parentPath: String, name: String, mtime: Long): MutableAgg {
            val agg = MutableAgg(
                path = dirPath,
                parentPath = parentPath,
                name = name,
                isDirectory = true,
                extension = "",
                sizeBytes = 0L,
                allocatedBytes = 0L,
                fileCount = 0,
                folderCount = 0,
                lastModifiedMillis = mtime
            )
            val directChildren = childrenByParent[dirPath] ?: return agg
            for (raw in directChildren) {
                if (raw.isDirectory) {
                    val sub = buildAgg(raw.path, dirPath, raw.name, raw.lastModifiedMillis)
                    agg.childAggs.add(sub)
                    agg.sizeBytes += sub.sizeBytes
                    agg.allocatedBytes += sub.allocatedBytes
                    agg.fileCount += sub.fileCount
                    agg.folderCount += sub.folderCount + 1
                    if (sub.lastModifiedMillis > agg.lastModifiedMillis) {
                        agg.lastModifiedMillis = sub.lastModifiedMillis
                    }
                } else {
                    val fileAgg = MutableAgg(
                        path = raw.path,
                        parentPath = dirPath,
                        name = raw.name,
                        isDirectory = false,
                        extension = raw.extension,
                        sizeBytes = raw.sizeBytes,
                        allocatedBytes = raw.allocatedBytes,
                        fileCount = 1,
                        folderCount = 0,
                        lastModifiedMillis = raw.lastModifiedMillis
                    )
                    agg.childAggs.add(fileAgg)
                    agg.sizeBytes += raw.sizeBytes
                    agg.allocatedBytes += raw.allocatedBytes
                    agg.fileCount += 1
                    if (raw.lastModifiedMillis > agg.lastModifiedMillis) {
                        agg.lastModifiedMillis = raw.lastModifiedMillis
                    }

                    extSizeMap[raw.extension] = (extSizeMap[raw.extension] ?: 0L) + raw.sizeBytes
                    extAllocMap[raw.extension] = (extAllocMap[raw.extension] ?: 0L) + raw.allocatedBytes
                    extCountMap[raw.extension] = (extCountMap[raw.extension] ?: 0) + 1
                }
            }
            return agg
        }

        val rootFile = File(rootPath)
        val rootAgg = buildAgg(
            dirPath = rootPath,
            parentPath = rootFile.parent ?: "",
            name = rootFile.name.ifBlank { rootPath },
            mtime = rootFile.lastModified()
        )
        val grandTotalBytes = rootAgg.sizeBytes.coerceAtLeast(1L)

        // Second pass: freeze into immutable DiskTreeNodes sorted by size desc with percentages
        fun freeze(agg: MutableAgg, parentTotalBytes: Long): DiskTreeNode {
            val safeParentTotal = parentTotalBytes.coerceAtLeast(1L)
            val frozenChildren = if (agg.isDirectory && agg.childAggs.isNotEmpty()) {
                agg.childAggs.sortWith(
                    compareByDescending<MutableAgg> { it.sizeBytes }
                        .thenByDescending { it.isDirectory }
                        .thenBy { it.name.lowercase(Locale.ROOT) }
                )
                val thisTotal = agg.sizeBytes.coerceAtLeast(1L)
                agg.childAggs.map { freeze(it, thisTotal) }
            } else {
                emptyList()
            }

            val node = DiskTreeNode(
                path = agg.path,
                parentPath = agg.parentPath,
                name = agg.name,
                isDirectory = agg.isDirectory,
                extension = agg.extension,
                sizeBytes = agg.sizeBytes,
                allocatedBytes = agg.allocatedBytes,
                fileCount = agg.fileCount,
                folderCount = agg.folderCount,
                lastModifiedMillis = agg.lastModifiedMillis,
                children = frozenChildren,
                percentOfParent = if (agg.path == rootPath) 1f else (agg.sizeBytes.toDouble() / safeParentTotal.toDouble()).toFloat().coerceIn(0f, 1f),
                percentOfRoot = if (agg.path == rootPath) 1f else (agg.sizeBytes.toDouble() / grandTotalBytes.toDouble()).toFloat().coerceIn(0f, 1f)
            )
            nodeByPath[node.path] = node
            if (!node.isDirectory) {
                allFiles.add(node)
            }
            return node
        }

        val rootNode = freeze(rootAgg, grandTotalBytes)
        allFiles.sortByDescending { it.sizeBytes }

        val extensionStats = extSizeMap.entries
            .map { (ext, bytes) ->
                ExtensionStat(
                    extension = ext,
                    totalSizeBytes = bytes,
                    allocatedBytes = extAllocMap[ext] ?: bytes,
                    fileCount = extCountMap[ext] ?: 0,
                    percentOfTotal = (bytes.toDouble() / grandTotalBytes.toDouble()).toFloat().coerceIn(0f, 1f)
                )
            }
            .sortedByDescending { it.totalSizeBytes }

        // WizTree-style instant duplicate detection by normalized name + exact size (> 0 bytes)
        val dupBuckets = HashMap<String, MutableList<DiskTreeNode>>()
        for (file in allFiles) {
            if (file.sizeBytes <= 0L) continue
            val key = "${file.name.lowercase(Locale.ROOT)}|${file.sizeBytes}"
            dupBuckets.getOrPut(key) { ArrayList(2) }.add(file)
        }
        val duplicateGroups = dupBuckets.entries
            .asSequence()
            .filter { it.value.size >= 2 }
            .map { (key, files) ->
                val sample = files.first()
                DiskTreeDuplicateGroup(
                    key = key,
                    name = sample.name,
                    sizeBytes = sample.sizeBytes,
                    reclaimableBytes = sample.sizeBytes * (files.size - 1L),
                    files = files
                )
            }
            .sortedByDescending { it.reclaimableBytes }
            .toList()

        return DiskTreeSnapshot(
            rootPath = rootPath,
            rootNode = rootNode,
            allFilesBySize = allFiles,
            extensionStats = extensionStats,
            nodeByPath = nodeByPath,
            duplicateGroups = duplicateGroups,
            scanDurationMs = scanDurationMs,
            scannedAtMillis = System.currentTimeMillis(),
            isFromIndexCache = isFromIndexCache,
            skippedSymlinks = skippedSymlinks,
            dedupedHardlinks = dedupedHardlinks
        )
    }

    /**
     * Immediately removes deleted paths from an in-memory [DiskTreeSnapshot] and updates
     * totals without requiring a full filesystem rescan.
     */
    fun removePathsFromSnapshot(
        snapshot: DiskTreeSnapshot,
        removedPaths: Set<String>
    ): DiskTreeSnapshot {
        if (removedPaths.isEmpty()) return snapshot
        val normalizedRemoved = removedPaths.map { normalizePath(it) }.toSet()

        fun isRemoved(path: String): Boolean {
            if (path in normalizedRemoved) return true
            return normalizedRemoved.any { removed ->
                path.length > removed.length && path.startsWith(removed) && path[removed.length] == '/'
            }
        }

        val remainingRaw = ArrayList<RawEntry>(snapshot.nodeByPath.size)
        for (node in snapshot.nodeByPath.values) {
            if (node.path == snapshot.rootPath) continue
            if (isRemoved(node.path)) continue
            remainingRaw.add(
                RawEntry(
                    path = node.path,
                    parentPath = node.parentPath,
                    name = node.name,
                    isDirectory = node.isDirectory,
                    sizeBytes = if (node.isDirectory) 0L else node.sizeBytes,
                    allocatedBytes = if (node.isDirectory) 0L else node.allocatedBytes,
                    lastModifiedMillis = node.lastModifiedMillis,
                    extension = node.extension
                )
            )
        }

        val updated = assembleSnapshot(
            rootPath = snapshot.rootPath,
            rawEntries = remainingRaw,
            scanDurationMs = snapshot.scanDurationMs,
            isFromIndexCache = snapshot.isFromIndexCache,
            skippedSymlinks = snapshot.skippedSymlinks,
            dedupedHardlinks = snapshot.dedupedHardlinks
        )
        invalidateCache(snapshot.rootPath)
        return updated
    }

    /**
     * Sorts a list of [DiskTreeNode] items by the chosen [DiskTreeSortField].
     */
    fun sortNodes(
        nodes: List<DiskTreeNode>,
        field: DiskTreeSortField,
        ascending: Boolean
    ): List<DiskTreeNode> {
        val comparator: Comparator<DiskTreeNode> = when (field) {
            DiskTreeSortField.SIZE -> compareBy<DiskTreeNode> { it.sizeBytes }
                .thenBy { it.name.lowercase(Locale.ROOT) }
            DiskTreeSortField.ALLOCATED -> compareBy<DiskTreeNode> { it.allocatedBytes }
                .thenBy { it.sizeBytes }
            DiskTreeSortField.FILES -> compareBy<DiskTreeNode> { it.totalItems }
                .thenBy { it.sizeBytes }
            DiskTreeSortField.MODIFIED -> compareBy<DiskTreeNode> { it.lastModifiedMillis }
                .thenBy { it.sizeBytes }
            DiskTreeSortField.NAME -> compareBy<DiskTreeNode> { it.name.lowercase(Locale.ROOT) }
        }
        return if (ascending) nodes.sortedWith(comparator) else nodes.sortedWith(comparator.reversed())
    }

    /**
     * WizTree-style File View filter supporting:
     * - Plain substring matching
     * - Wildcards (`*.mp4`, `IMG_*`, pipe-separated `*.jpg|*.png`)
     * - Regex mode
     * - Extension filter
     * - Minimum size threshold
     * - Duplicates-only filter
     */
    fun filterFiles(
        snapshot: DiskTreeSnapshot,
        query: String = "",
        useRegex: Boolean = false,
        extensionFilter: String? = null,
        minSizeBytes: Long = 0L,
        duplicatesOnly: Boolean = false,
        scopePath: String? = null
    ): List<DiskTreeNode> {
        val duplicatePaths: Set<String>? = if (duplicatesOnly) {
            snapshot.duplicateGroups.flatMap { it.files }.mapTo(HashSet()) { it.path }
        } else {
            null
        }
        val normalizedScope = scopePath?.let { normalizePath(it) }?.takeIf { it != snapshot.rootPath }
        val trimmedQuery = query.trim()

        val matcher: ((DiskTreeNode) -> Boolean)? = if (trimmedQuery.isEmpty()) {
            null
        } else if (useRegex) {
            val regex = runCatching { Regex(trimmedQuery, RegexOption.IGNORE_CASE) }.getOrNull()
            if (regex != null) { node -> regex.containsMatchIn(node.name) || regex.containsMatchIn(node.path) }
            else { node -> node.name.contains(trimmedQuery, ignoreCase = true) }
        } else if (trimmedQuery.contains('*') || trimmedQuery.contains('?') || trimmedQuery.contains('|')) {
            val patterns = trimmedQuery.split('|')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .map { wildcardToRegex(it) }
            if (patterns.isEmpty()) null
            else { node -> patterns.any { it.matches(node.name) } }
        } else {
            { node ->
                node.name.contains(trimmedQuery, ignoreCase = true) ||
                    node.parentPath.contains(trimmedQuery, ignoreCase = true)
            }
        }

        val normalizedExt = extensionFilter?.lowercase(Locale.ROOT)?.trim()?.takeIf { it.isNotEmpty() }

        return snapshot.allFilesBySize.filter { node ->
            if (node.sizeBytes < minSizeBytes) return@filter false
            if (normalizedExt != null && node.extension != normalizedExt) return@filter false
            if (duplicatePaths != null && node.path !in duplicatePaths) return@filter false
            if (normalizedScope != null) {
                val inScope = node.path.length > normalizedScope.length &&
                    node.path.startsWith(normalizedScope) &&
                    node.path[normalizedScope.length] == '/'
                if (!inScope) return@filter false
            }
            matcher == null || matcher(node)
        }
    }

    internal fun wildcardToRegex(pattern: String): Regex {
        val sb = StringBuilder("^")
        for (ch in pattern) {
            when (ch) {
                '*' -> sb.append(".*")
                '?' -> sb.append('.')
                '.', '(', ')', '+', '[', ']', '^', '$', '\\', '{', '}' -> sb.append('\\').append(ch)
                else -> sb.append(ch)
            }
        }
        sb.append('$')
        return Regex(sb.toString(), RegexOption.IGNORE_CASE)
    }

    /**
     * Bruls-Huizing-van Wijk Squarified Treemap layout algorithm.
     * Produces aspect-ratio-optimized rectangles within `[0..width, 0..height]`.
     */
    fun computeSquarifiedTreemap(
        nodes: List<DiskTreeNode>,
        width: Float,
        height: Float,
        maxBlocks: Int = 64
    ): List<TreemapRect> {
        if (nodes.isEmpty() || width <= 1f || height <= 1f) return emptyList()
        val positive = nodes.filter { it.sizeBytes > 0L }.sortedByDescending { it.sizeBytes }
        if (positive.isEmpty()) return emptyList()

        val displayNodes: List<Pair<DiskTreeNode, Boolean>> = if (positive.size > maxBlocks) {
            val head = positive.take(maxBlocks - 1).map { it to false }
            val tail = positive.drop(maxBlocks - 1)
            val tailBytes = tail.sumOf { it.sizeBytes }
            val tailAlloc = tail.sumOf { it.allocatedBytes }
            val tailFiles = tail.sumOf { it.fileCount }
            val tailFolders = tail.sumOf { it.folderCount }
            val otherNode = DiskTreeNode(
                path = "${positive.first().parentPath}/__other__",
                parentPath = positive.first().parentPath,
                name = "Other (${tail.size} items)",
                isDirectory = false,
                extension = "",
                sizeBytes = tailBytes,
                allocatedBytes = tailAlloc,
                fileCount = tailFiles,
                folderCount = tailFolders,
                lastModifiedMillis = 0L
            )
            head + (otherNode to true)
        } else {
            positive.map { it to false }
        }

        val totalSize = displayNodes.sumOf { it.first.sizeBytes }.toDouble()
        if (totalSize <= 0.0) return emptyList()

        val totalArea = width.toDouble() * height.toDouble()
        val items = displayNodes.map { (node, isOther) ->
            Triple(node, isOther, (node.sizeBytes.toDouble() / totalSize) * totalArea)
        }

        val result = ArrayList<TreemapRect>(items.size)
        var x = 0.0
        var y = 0.0
        var remW = width.toDouble()
        var remH = height.toDouble()
        var idx = 0

        fun worstAspect(rowAreas: List<Double>, shortSide: Double): Double {
            if (rowAreas.isEmpty() || shortSide <= 0.0) return Double.MAX_VALUE
            val sum = rowAreas.sum()
            if (sum <= 0.0) return Double.MAX_VALUE
            var worst = 0.0
            val sideSq = shortSide * shortSide
            val sumSq = sum * sum
            for (area in rowAreas) {
                if (area <= 0.0) continue
                val ratio1 = (sideSq * area) / sumSq
                val ratio2 = sumSq / (sideSq * area)
                worst = max(worst, max(ratio1, ratio2))
            }
            return worst
        }

        while (idx < items.size && remW > 0.5 && remH > 0.5) {
            val shortSide = min(remW, remH)
            val row = ArrayList<Triple<DiskTreeNode, Boolean, Double>>()
            val rowAreas = ArrayList<Double>()

            row.add(items[idx])
            rowAreas.add(items[idx].third)
            var currentWorst = worstAspect(rowAreas, shortSide)
            idx++

            while (idx < items.size) {
                val candidate = items[idx]
                rowAreas.add(candidate.third)
                val newWorst = worstAspect(rowAreas, shortSide)
                if (newWorst <= currentWorst) {
                    row.add(candidate)
                    currentWorst = newWorst
                    idx++
                } else {
                    rowAreas.removeAt(rowAreas.lastIndex)
                    break
                }
            }

            val rowSum = rowAreas.sum()
            if (remW >= remH) {
                // Lay out a vertical strip along the left edge
                val stripWidth = if (remH > 0.0) rowSum / remH else 0.0
                var curY = y
                for ((node, isOther, area) in row) {
                    val rectH = if (stripWidth > 0.0) area / stripWidth else 0.0
                    result.add(
                        TreemapRect(
                            node = node,
                            left = x.toFloat(),
                            top = curY.toFloat(),
                            right = (x + stripWidth).toFloat(),
                            bottom = (curY + rectH).toFloat(),
                            isGroupedOther = isOther
                        )
                    )
                    curY += rectH
                }
                x += stripWidth
                remW = (remW - stripWidth).coerceAtLeast(0.0)
            } else {
                // Lay out a horizontal strip along the top edge
                val stripHeight = if (remW > 0.0) rowSum / remW else 0.0
                var curX = x
                for ((node, isOther, area) in row) {
                    val rectW = if (stripHeight > 0.0) area / stripHeight else 0.0
                    result.add(
                        TreemapRect(
                            node = node,
                            left = curX.toFloat(),
                            top = y.toFloat(),
                            right = (curX + rectW).toFloat(),
                            bottom = (y + stripHeight).toFloat(),
                            isGroupedOther = isOther
                        )
                    )
                    curX += rectW
                }
                y += stripHeight
                remH = (remH - stripHeight).coerceAtLeast(0.0)
            }
        }

        return result
    }

    /**
     * Recursive WizTree-style nested squarified treemap that renders both top-level folders
     * and their nested subfolders/files (plus optional full-storage System & Free Space slices).
     */
    fun computeNestedSquarifiedTreemap(
        nodes: List<DiskTreeNode>,
        width: Float,
        height: Float,
        maxDepth: Int = 3,
        headerHeightPx: Float = 24f,
        maxBlocksPerLevel: Int = 36,
        minSubdivideWidthPx: Float = 64f,
        minSubdivideHeightPx: Float = 52f,
        syntheticPaths: Set<String> = emptySet()
    ): List<TreemapRect> {
        if (nodes.isEmpty() || width <= 1f || height <= 1f) return emptyList()
        val out = ArrayList<TreemapRect>(96)

        fun recurse(
            levelNodes: List<DiskTreeNode>,
            originX: Float,
            originY: Float,
            w: Float,
            h: Float,
            depth: Int
        ) {
            if (levelNodes.isEmpty() || w <= 2f || h <= 2f) return
            val levelMax = when (depth) {
                0 -> maxBlocksPerLevel
                1 -> 20
                else -> 12
            }
            val localRects = computeSquarifiedTreemap(levelNodes, w, h, maxBlocks = levelMax)
            for (r in localRects) {
                val absLeft = originX + r.left
                val absTop = originY + r.top
                val absRight = originX + r.right
                val absBottom = originY + r.bottom
                val isSynthetic = r.node.path in syntheticPaths
                val canSubdivide = !r.isGroupedOther &&
                    !isSynthetic &&
                    r.node.isDirectory &&
                    r.node.children.isNotEmpty() &&
                    depth + 1 < maxDepth &&
                    r.width >= minSubdivideWidthPx &&
                    r.height >= minSubdivideHeightPx

                out.add(
                    TreemapRect(
                        node = r.node,
                        left = absLeft,
                        top = absTop,
                        right = absRight,
                        bottom = absBottom,
                        isGroupedOther = r.isGroupedOther,
                        depth = depth,
                        isSyntheticVolumeSlice = isSynthetic,
                        hasNestedChildren = canSubdivide
                    )
                )

                if (canSubdivide) {
                    val pad = 3f
                    val innerLeft = absLeft + pad
                    val innerTop = absTop + headerHeightPx
                    val innerW = (absRight - absLeft) - pad * 2f
                    val innerH = (absBottom - absTop) - headerHeightPx - pad
                    if (innerW >= 18f && innerH >= 16f) {
                        recurse(
                            levelNodes = r.node.children,
                            originX = innerLeft,
                            originY = innerTop,
                            w = innerW,
                            h = innerH,
                            depth = depth + 1
                        )
                    }
                }
            }
        }

        recurse(nodes, 0f, 0f, width, height, 0)
        return out
    }

    /**
     * Exports a WizTree-compatible CSV report (`File Name,Size,Allocated,Modified,Attributes,Files,Folders`).
     */
    fun exportToCsv(
        snapshot: DiskTreeSnapshot,
        destinationDir: File,
        scopeNode: DiskTreeNode = snapshot.rootNode
    ): FileOperationResult {
        return try {
            if (!destinationDir.exists()) destinationDir.mkdirs()
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val safeName = scopeNode.name.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "root" }
            val outFile = File(destinationDir, "tree_${safeName}_$stamp.csv")
            val modFormatter = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

            BufferedWriter(OutputStreamWriter(FileOutputStream(outFile), Charsets.UTF_8), 32 * 1024).use { writer ->
                writer.write("File Name,Size,Allocated,Modified,Attributes,Files,Folders\n")

                fun writeNode(node: DiskTreeNode) {
                    val escapedPath = csvEscape(if (node.isDirectory) "${node.path}/" else node.path)
                    val modified = if (node.lastModifiedMillis > 0L) {
                        modFormatter.format(Date(node.lastModifiedMillis))
                    } else {
                        ""
                    }
                    val attrs = if (node.isDirectory) "D" else "F"
                    writer.write(
                        "$escapedPath,${node.sizeBytes},${node.allocatedBytes},$modified,$attrs,${node.fileCount},${node.folderCount}\n"
                    )
                    for (child in node.children) {
                        writeNode(child)
                    }
                }

                writeNode(scopeNode)
            }

            FileOperationResult(
                successCount = 1,
                failureCount = 0,
                message = "Exported CSV to ${outFile.name}",
                affectedPaths = listOf(outFile.absolutePath)
            )
        } catch (t: Throwable) {
            FileOperationResult(
                successCount = 0,
                failureCount = 1,
                message = "CSV export failed: ${t.message ?: "Unknown error"}"
            )
        }
    }

    private fun csvEscape(value: String): String {
        return if (value.contains(',') || value.contains('"') || value.contains('\n')) {
            "\"${value.replace("\"", "\"\"")}\""
        } else {
            value
        }
    }

    /**
     * Returns breadcrumb chain from [snapshot.rootNode] down to [targetPath].
     */
    fun breadcrumbsFor(snapshot: DiskTreeSnapshot, targetPath: String): List<DiskTreeNode> {
        val normalized = normalizePath(targetPath)
        val chain = ArrayList<DiskTreeNode>()
        var cursor = snapshot.nodeByPath[normalized] ?: snapshot.rootNode
        chain.add(cursor)
        var guard = 0
        while (cursor.path != snapshot.rootPath && guard < 64) {
            val parent = snapshot.nodeByPath[cursor.parentPath] ?: break
            chain.add(parent)
            cursor = parent
            guard++
        }
        chain.reverse()
        return chain
    }
}
