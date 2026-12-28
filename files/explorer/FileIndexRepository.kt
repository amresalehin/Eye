package com.amresalehin.emregallery.files.explorer

import android.content.Context
import android.os.Build
import android.os.Environment
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.coroutineContext

/**
 * Manages the persistent SQLite file index, MediaStore/filesystem synchronization checkpoints,
 * and instant in-memory caches for Quick Tiles, category counts, and directory listings.
 */
object FileIndexRepository {

    private val sqliteSyncMutex = Mutex()
    private val backgroundSnapshotScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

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
        runCatching { StorageVolumeDiscovery.discoverStorageVolumes(context) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) return
        val rootPath = StorageVolumeDiscovery.primaryStorageRootPath()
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
        val msVersion = MediaStoreFileScanner.currentMediaStoreVersion(context)
        val msGeneration = MediaStoreFileScanner.currentMediaStoreGeneration(context)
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
                val delta = MediaStoreFileScanner.queryMediaStoreDelta(
                    context = context,
                    rootPath = rootPath,
                    sinceGeneration = rechecked.mediaStoreGeneration
                )
                if (delta != null) {
                    val livePaths = MediaStoreFileScanner.queryAllMediaStorePaths(context, rootPath)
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
            val bulkMediaStore = MediaStoreFileScanner.queryAllFilesFromMediaStore(context, rootPath)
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
                    val entry = FileMetadataCatalog.toFileEntry(child, computeChildCount = false)
                    collected.add(entry)
                    if (child.isDirectory && !FileMetadataCatalog.shouldSkipSystemDir(child) && FileExplorerHardening.isSafeToTraverse(child, visited)) {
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
            return (System.currentTimeMillis() - checkpoint.lastSyncedMillis) <= FileExplorerConstants.SQLITE_INDEX_FRESHNESS_MS
        }
        return (System.currentTimeMillis() - checkpoint.lastSyncedMillis) <= FileExplorerConstants.SQLITE_INDEX_FRESHNESS_MS
    }

    fun isRootIndexStale(context: Context, rootPath: String): Boolean {
        val checkpoint = FileExplorerDatabase.getInstance(context).loadSyncCheckpoint(rootPath) ?: return true
        return !isCheckpointUpToDate(
            checkpoint = checkpoint,
            msVersion = MediaStoreFileScanner.currentMediaStoreVersion(context),
            msGeneration = MediaStoreFileScanner.currentMediaStoreGeneration(context)
        )
    }

    fun invalidatePersistentPaths(context: Context, affectedPaths: List<String>) {
        if (affectedPaths.isEmpty()) return
        invalidateCategoryMemoryCaches()
        runCatching {
            val db = FileExplorerDatabase.getInstance(context)
            val toDelete = ArrayList<String>()
            val toUpsertByRoot = LinkedHashMap<String, MutableList<FileEntry>>()
            val primaryRoot = StorageVolumeDiscovery.primaryStorageRootPath()
            for (path in affectedPaths) {
                val file = File(path)
                if (!file.exists()) {
                    toDelete.add(path)
                } else {
                    val root = if (FileExplorerHardening.isWithinRoot(file.absolutePath, primaryRoot)) primaryRoot else (file.parent ?: primaryRoot)
                    toUpsertByRoot.getOrPut(root) { ArrayList() }.add(FileMetadataCatalog.toFileEntry(file, computeChildCount = false))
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
            largeFileThresholdBytes = FileExplorerConstants.LARGE_FILE_THRESHOLD_BYTES,
            recentCutoffMillis = System.currentTimeMillis() - FileExplorerConstants.RECENT_WINDOW_MILLIS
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
                largeFileThresholdBytes = FileExplorerConstants.LARGE_FILE_THRESHOLD_BYTES,
                recentCutoffMillis = now - FileExplorerConstants.RECENT_WINDOW_MILLIS,
                sortOrder = sortOrder,
                limit = null
            )
            categoryMemoryCache[cacheKey] = rows
            return rows
        }
        val fallback = FileSearchCoordinator.scanCategoryFiles(rootPath, category, showHidden, maxResults = Int.MAX_VALUE)
        val sorted = if (sortOrder != null) FileMetadataCatalog.sortEntries(fallback, sortOrder) else fallback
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
        val allChildren = FileMetadataCatalog.listDirectory(cleanDir, showHidden = true, sortOrder = sortOrder)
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
        val allChildren = FileMetadataCatalog.listDirectory(cleanDir, showHidden = true, sortOrder = sortOrder)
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
}
