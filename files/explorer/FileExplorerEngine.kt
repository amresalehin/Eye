package com.amresalehin.emregallery.files.explorer

import android.content.Context
import com.amresalehin.emregallery.core.catalog.MediaItem
import java.io.File

/**
 * Backward-compatible facade over the decomposed Files explorer subsystems:
 * - [StorageVolumeDiscovery]: storage volumes, capacity stats, and bookmarks
 * - [FileMetadataCatalog]: POSIX stat() entry mapping, classification, MIME, listing, sorting, grouping
 * - [FileIndexRepository]: persistent SQLite + MediaStore index sync and in-memory caches
 * - [FileSearchCoordinator]: live/indexed filename search, FTS4 content search, and category scans
 * - [FileMutationEngine]: create, rename, delete, and clipboard copy/move with conflict resolution
 * - [FileArchiveEngine]: atomic ZIP compression and Zip-Slip-hardened extraction
 * - [FileInspectionAndTextIo]: properties inspection, SHA-256, and chunked/atomic text I/O
 * - [FileSystemIntentsBridge]: Android open/share intents, MediaItem conversion, and MediaScanner
 *
 * New callers may depend directly on the focused module for their domain.
 */
object FileExplorerEngine {

    const val MAX_TEXT_EDITOR_BYTES: Long = FileExplorerConstants.MAX_TEXT_EDITOR_BYTES
    const val LARGE_TEXT_CHUNK_BYTES: Int = FileExplorerConstants.LARGE_TEXT_CHUNK_BYTES

    // --- Search Index Cache ---

    fun invalidateSearchIndex(rootPath: String? = null) =
        FileSearchCoordinator.invalidateSearchIndex(rootPath)

    // --- Storage Volumes & Bookmarks ---

    fun peekCachedStorageVolumes(): List<StorageVolumeInfo>? =
        StorageVolumeDiscovery.peekCachedStorageVolumes()

    fun buildInitialPrimaryVolume(): List<StorageVolumeInfo> =
        StorageVolumeDiscovery.buildInitialPrimaryVolume()

    fun primaryStorageRootPath(): String =
        StorageVolumeDiscovery.primaryStorageRootPath()

    fun discoverStorageVolumes(context: Context): List<StorageVolumeInfo> =
        StorageVolumeDiscovery.discoverStorageVolumes(context)

    fun readStorageStats(path: String): Pair<Long, Long> =
        StorageVolumeDiscovery.readStorageStats(path)

    fun defaultQuickBookmarks(rootPath: String): List<QuickBookmark> =
        StorageVolumeDiscovery.defaultQuickBookmarks(rootPath)

    fun loadCustomBookmarks(context: Context): List<QuickBookmark> =
        StorageVolumeDiscovery.loadCustomBookmarks(context)

    fun toggleCustomBookmark(context: Context, directoryPath: String): Boolean =
        StorageVolumeDiscovery.toggleCustomBookmark(context, directoryPath)

    // --- Directory Listing, Metadata, Classification, Sorting & Grouping ---

    fun listDirectory(
        directoryPath: String,
        showHidden: Boolean,
        sortOrder: FileSortOrder,
        computeFolderSizes: Boolean = false
    ): List<FileEntry> =
        FileMetadataCatalog.listDirectory(directoryPath, showHidden, sortOrder, computeFolderSizes)

    fun toFileEntry(
        file: File,
        computeChildCount: Boolean = false,
        computeFolderSize: Boolean = false
    ): FileEntry =
        FileMetadataCatalog.toFileEntry(file, computeChildCount, computeFolderSize)

    fun classifyCategory(extension: String): FileCategory =
        FileMetadataCatalog.classifyCategory(extension)

    fun resolveMimeType(extension: String): String =
        FileMetadataCatalog.resolveMimeType(extension)

    fun sortEntries(entries: List<FileEntry>, sortOrder: FileSortOrder): List<FileEntry> =
        FileMetadataCatalog.sortEntries(entries, sortOrder)

    fun groupEntries(
        entries: List<FileEntry>,
        groupBy: FileGroupBy,
        nowMillis: Long = System.currentTimeMillis()
    ): List<FileEntryGroup> =
        FileMetadataCatalog.groupEntries(entries, groupBy, nowMillis)

    // --- Search & Category Scanning ---

    fun matchesSearchQuery(name: String, rawQuery: String, useRegex: Boolean = false): Boolean =
        FileSearchCoordinator.matchesSearchQuery(name, rawQuery, useRegex)

    fun matchesSearchFilter(entry: FileEntry, filter: FileSearchFilter): Boolean =
        FileSearchCoordinator.matchesSearchFilter(entry, filter)

    suspend fun searchAdvanced(
        rootPath: String,
        query: String,
        filter: FileSearchFilter,
        maxResults: Int = FileExplorerConstants.MAX_SEARCH_RESULTS
    ): List<FileEntry> =
        FileSearchCoordinator.searchAdvanced(rootPath, query, filter, maxResults)

    suspend fun searchRecursive(
        rootPath: String,
        query: String,
        showHidden: Boolean,
        maxResults: Int = FileExplorerConstants.MAX_SEARCH_RESULTS
    ): List<FileEntry> =
        FileSearchCoordinator.searchRecursive(rootPath, query, showHidden, maxResults)

    suspend fun searchAdvancedWithIndex(
        context: Context,
        rootPath: String,
        scopePath: String,
        query: String,
        filter: FileSearchFilter,
        maxResults: Int = FileExplorerConstants.MAX_SEARCH_RESULTS
    ): List<FileEntry> =
        FileSearchCoordinator.searchAdvancedWithIndex(context, rootPath, scopePath, query, filter, maxResults)

    suspend fun searchFileContents(
        context: Context,
        rootPath: String,
        scopePath: String,
        query: String,
        filter: FileSearchFilter,
        excludePaths: Set<String> = emptySet(),
        maxResults: Int = Int.MAX_VALUE
    ): List<FileContentMatch> =
        FileSearchCoordinator.searchFileContents(context, rootPath, scopePath, query, filter, excludePaths, maxResults)

    suspend fun scanCategoryFiles(
        rootPath: String,
        category: FileCategory,
        showHidden: Boolean,
        maxResults: Int = Int.MAX_VALUE
    ): List<FileEntry> =
        FileSearchCoordinator.scanCategoryFiles(rootPath, category, showHidden, maxResults)

    // --- Persistent Index & Memory Caches ---

    fun peekCachedCategory(
        rootPath: String,
        category: FileCategory,
        showHidden: Boolean,
        sortOrder: FileSortOrder? = null
    ): List<FileEntry>? =
        FileIndexRepository.peekCachedCategory(rootPath, category, showHidden, sortOrder)

    fun peekCachedCategoryCounts(
        rootPath: String,
        showHidden: Boolean
    ): Map<FileCategory, Int>? =
        FileIndexRepository.peekCachedCategoryCounts(rootPath, showHidden)

    fun peekCachedDirectory(
        directoryPath: String,
        showHidden: Boolean,
        sortOrder: FileSortOrder
    ): List<FileEntry>? =
        FileIndexRepository.peekCachedDirectory(directoryPath, showHidden, sortOrder)

    fun trimMemoryCache() =
        FileIndexRepository.trimMemoryCache()

    suspend fun prewarmPersistentIndex(context: Context) =
        FileIndexRepository.prewarmPersistentIndex(context)

    suspend fun syncRootIndex(
        context: Context,
        rootPath: String,
        force: Boolean = false
    ): Int =
        FileIndexRepository.syncRootIndex(context, rootPath, force)

    fun isRootIndexStale(context: Context, rootPath: String): Boolean =
        FileIndexRepository.isRootIndexStale(context, rootPath)

    fun invalidatePersistentPaths(context: Context, affectedPaths: List<String>) =
        FileIndexRepository.invalidatePersistentPaths(context, affectedPaths)

    fun queryCategoryCounts(
        context: Context,
        rootPath: String,
        showHidden: Boolean
    ): Map<FileCategory, Int> =
        FileIndexRepository.queryCategoryCounts(context, rootPath, showHidden)

    suspend fun loadCategoryFilesFast(
        context: Context,
        rootPath: String,
        category: FileCategory,
        showHidden: Boolean,
        sortOrder: FileSortOrder? = null
    ): List<FileEntry> =
        FileIndexRepository.loadCategoryFilesFast(context, rootPath, category, showHidden, sortOrder)

    fun loadDirectoryFast(
        context: Context,
        rootPath: String,
        directoryPath: String,
        showHidden: Boolean,
        sortOrder: FileSortOrder
    ): List<FileEntry> =
        FileIndexRepository.loadDirectoryFast(context, rootPath, directoryPath, showHidden, sortOrder)

    fun refreshDirectoryIfChanged(
        context: Context,
        rootPath: String,
        directoryPath: String,
        showHidden: Boolean,
        sortOrder: FileSortOrder,
        force: Boolean = false
    ): List<FileEntry>? =
        FileIndexRepository.refreshDirectoryIfChanged(context, rootPath, directoryPath, showHidden, sortOrder, force)

    // --- Filesystem Mutations & Clipboard ---

    fun createFolder(parentPath: String, folderName: String): FileOperationResult =
        FileMutationEngine.createFolder(parentPath, folderName)

    fun createTextFile(parentPath: String, fileName: String, initialContent: String = ""): FileOperationResult =
        FileMutationEngine.createTextFile(parentPath, fileName, initialContent)

    fun rename(sourcePath: String, newName: String): FileOperationResult =
        FileMutationEngine.rename(sourcePath, newName)

    fun deletePaths(paths: List<String>): FileOperationResult =
        FileMutationEngine.deletePaths(paths)

    suspend fun deletePathsSuspend(
        paths: List<String>,
        onProgress: ((currentItem: String, completed: Int, total: Int) -> Unit)? = null
    ): FileOperationResult =
        FileMutationEngine.deletePathsSuspend(paths, onProgress)

    fun pasteClipboard(clipboard: FileClipboard, destinationDirPath: String): FileOperationResult =
        FileMutationEngine.pasteClipboard(clipboard, destinationDirPath)

    suspend fun pasteClipboardSuspend(
        clipboard: FileClipboard,
        destinationDirPath: String,
        defaultPolicy: ConflictPolicy = ConflictPolicy.ASK,
        onProgress: ((currentItem: String, completedItems: Int, totalItems: Int, bytesDone: Long, totalBytes: Long) -> Unit)? = null,
        onConflict: (suspend (FileConflictInfo) -> ConflictDecision)? = null
    ): FileOperationResult =
        FileMutationEngine.pasteClipboardSuspend(clipboard, destinationDirPath, defaultPolicy, onProgress, onConflict)

    fun resolveNonConflictingTarget(
        destDir: File,
        originalName: String,
        isDirectory: Boolean = false
    ): File =
        FileMutationEngine.resolveNonConflictingTarget(destDir, originalName, isDirectory)

    // --- ZIP Archives ---

    fun compressToZip(sourcePaths: List<String>, destinationZipPath: String): FileOperationResult =
        FileArchiveEngine.compressToZip(sourcePaths, destinationZipPath)

    suspend fun compressToZipSuspend(
        sourcePaths: List<String>,
        destinationZipPath: String,
        onProgress: ((currentItem: String, completedItems: Int, totalItems: Int) -> Unit)? = null
    ): FileOperationResult =
        FileArchiveEngine.compressToZipSuspend(sourcePaths, destinationZipPath, onProgress)

    fun extractZip(zipPath: String, destinationParentPath: String): FileOperationResult =
        FileArchiveEngine.extractZip(zipPath, destinationParentPath)

    suspend fun extractZipSuspend(
        zipPath: String,
        destinationParentPath: String,
        onProgress: ((currentItem: String, extractedCount: Int) -> Unit)? = null
    ): FileOperationResult =
        FileArchiveEngine.extractZipSuspend(zipPath, destinationParentPath, onProgress)

    // --- Properties Inspection, Hashing & Text I/O ---

    fun inspectProperties(entry: FileEntry, includeSha256: Boolean = false): FilePropertiesInfo =
        FileInspectionAndTextIo.inspectProperties(entry, includeSha256)

    fun inspectMultipleProperties(entries: List<FileEntry>): Triple<Long, Int, Int> =
        FileInspectionAndTextIo.inspectMultipleProperties(entries)

    fun computeSha256(file: File): String? =
        FileInspectionAndTextIo.computeSha256(file)

    fun readTextFile(path: String): Result<String> =
        FileInspectionAndTextIo.readTextFile(path)

    fun readTextChunk(
        path: String,
        offset: Long = 0L,
        maxBytes: Int = FileExplorerConstants.LARGE_TEXT_CHUNK_BYTES
    ): Result<TextFileChunk> =
        FileInspectionAndTextIo.readTextChunk(path, offset, maxBytes)

    fun writeTextFile(path: String, content: String): Result<Unit> =
        FileInspectionAndTextIo.writeTextFile(path, content)

    // --- Android Platform & Intents Bridge ---

    fun toMediaItem(entry: FileEntry): MediaItem =
        FileSystemIntentsBridge.toMediaItem(entry)

    fun openWithSystemApp(context: Context, entry: FileEntry): Boolean =
        FileSystemIntentsBridge.openWithSystemApp(context, entry)

    fun shareFiles(context: Context, entries: List<FileEntry>): Boolean =
        FileSystemIntentsBridge.shareFiles(context, entries)

    fun notifyMediaScanner(context: Context, paths: List<String>) =
        FileSystemIntentsBridge.notifyMediaScanner(context, paths)
}
