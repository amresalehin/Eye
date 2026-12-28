package com.amresalehin.emre.files.disktree

import android.content.Context
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import com.amresalehin.emre.files.explorer.FileExplorerDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext

/**
 * Filesystem and SQLite-index scanning backend for [DiskTreeEngine].
 */
internal object DiskTreeScanner {

    private const val PROGRESS_EMIT_INTERVAL_MS = 75L

    @Volatile
    private var osLstatAvailable: Boolean = true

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
                    allocatedBytes = if (allocated == 0L && logical > 0L) DiskTreePathUtils.alignBlock(logical) else allocated,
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
                allocatedBytes = if (isDir) 0L else DiskTreePathUtils.alignBlock(logical),
                lastModifiedMillis = file.lastModified(),
                devInoKey = 0L,
                hasMultipleHardlinks = false
            )
        } catch (_: Throwable) {
            null
        }
    }

    fun buildFromDatabaseIndex(
        context: Context,
        rootPath: String,
        showHidden: Boolean
    ): DiskTreeSnapshot? {
        val startNs = System.nanoTime()
        val normalizedRoot = DiskTreePathUtils.normalizePath(rootPath)
        val db = FileExplorerDatabase.getInstance(context)
        if (!db.hasSyncedRoot(normalizedRoot)) return null

        val rawEntries = ArrayList<RawDiskTreeEntry>(4096)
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
                    val parent = DiskTreePathUtils.normalizePath(cursor.getString(1) ?: normalizedRoot)
                    val name = cursor.getString(2) ?: continue
                    val isDir = cursor.getInt(3) == 1
                    val size = if (isDir) 0L else cursor.getLong(4).coerceAtLeast(0L)
                    val modified = cursor.getLong(5)
                    val ext = if (isDir) "" else {
                        val rawExt = cursor.getString(6).orEmpty().lowercase(Locale.ROOT)
                        rawExt.ifBlank { "(no ext)" }
                    }
                    rawEntries.add(
                        RawDiskTreeEntry(
                            path = DiskTreePathUtils.normalizePath(path),
                            parentPath = parent,
                            name = name,
                            isDirectory = isDir,
                            sizeBytes = size,
                            allocatedBytes = if (isDir) 0L else DiskTreePathUtils.alignBlock(size),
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
        return DiskTreeSnapshotAssembler.assembleSnapshot(
            rootPath = normalizedRoot,
            rawEntries = rawEntries,
            scanDurationMs = durationMs,
            isFromIndexCache = true,
            skippedSymlinks = 0,
            dedupedHardlinks = 0
        )
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun scanLive(
        rootPath: String,
        showHidden: Boolean = true,
        onProgress: ((DiskTreeScanProgress) -> Unit)? = null
    ): DiskTreeSnapshot {
        val normalizedRoot = DiskTreePathUtils.normalizePath(rootPath)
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
                    val localEntries = ArrayList<RawDiskTreeEntry>(1024)
                    while (isActive) {
                        val dir = workQueue.pollFirst()
                        if (dir == null) {
                            if (pendingDirs.get() <= 0) break
                            Thread.yield()
                            continue
                        }
                        try {
                            val dirPath = DiskTreePathUtils.normalizePath(dir.path)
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
                                    val childPath = DiskTreePathUtils.normalizePath(child.path)
                                    if (stat.isDirectory) {
                                        scannedFolders.incrementAndGet()
                                        localEntries.add(
                                            RawDiskTreeEntry(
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
                                            RawDiskTreeEntry(
                                                path = childPath,
                                                parentPath = dirPath,
                                                name = name,
                                                isDirectory = false,
                                                sizeBytes = countedSize,
                                                allocatedBytes = countedAlloc,
                                                lastModifiedMillis = stat.lastModifiedMillis,
                                                extension = DiskTreePathUtils.extractExtension(name)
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
        val merged = ArrayList<RawDiskTreeEntry>(totalRawCount)
        for (chunk in perWorkerEntries) {
            merged.addAll(chunk)
        }

        val durationMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
        val snapshot = DiskTreeSnapshotAssembler.assembleSnapshot(
            rootPath = normalizedRoot,
            rawEntries = merged,
            scanDurationMs = durationMs,
            isFromIndexCache = false,
            skippedSymlinks = skippedSymlinks.get(),
            dedupedHardlinks = dedupedHardlinks.get()
        )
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
}
