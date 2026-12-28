package com.amresalehin.emregallery.files.explorer

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * Persistent SQLite store for the File Explorer (`eye_file_explorer.db`).
 *
 * Owns SQLite connection lifecycle, WAL configuration, and singleton management, while delegating
 * schema/migrations to [FileExplorerSchema] and queries to focused DAOs:
 * - [indexedFiles] ([IndexedFilesDao]): root index sync, checkpoints, categories, directory snapshots
 * - [search] ([IndexedFileSearchDao]): FTS4 + B-tree file search and streaming fuzzy fallback
 * - [contentIndex] ([FileContentIndexDao]): full-storage FTS4 content index and snippet search
 * - [metadata] ([ExplorerMetadataDao]): folder size cache, recent folders, bookmarks, display overrides
 *
 * All legacy methods remain exposed as zero-logic forwarding delegates for backward compatibility.
 */
class FileExplorerDatabase(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DATABASE_NAME, null, DATABASE_VERSION) {

    private val schema = FileExplorerSchema()

    val indexedFiles: IndexedFilesDao = IndexedFilesDao(this, schema)
    val search: IndexedFileSearchDao = IndexedFileSearchDao(this, schema)
    val contentIndex: FileContentIndexDao = FileContentIndexDao(this, schema)
    val metadata: ExplorerMetadataDao = ExplorerMetadataDao(this)

    init {
        runCatching { setWriteAheadLoggingEnabled(true) }
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        runCatching { db.enableWriteAheadLogging() }
        runCatching {
            db.rawQuery("PRAGMA synchronous = NORMAL", null).use { }
            db.rawQuery("PRAGMA temp_store = MEMORY", null).use { }
            db.rawQuery("PRAGMA cache_size = -8192", null).use { }
        }
    }

    override fun onCreate(db: SQLiteDatabase) {
        schema.createAllTables(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        schema.upgrade(db, oldVersion, newVersion)
    }

    // --- Indexed Files & Sync Checkpoints ---

    fun lastSyncedMillis(rootPath: String): Long? =
        indexedFiles.lastSyncedMillis(rootPath)

    fun loadSyncCheckpoint(rootPath: String): IndexSyncCheckpoint? =
        indexedFiles.loadSyncCheckpoint(rootPath)

    fun hasSyncedRoot(rootPath: String): Boolean =
        indexedFiles.hasSyncedRoot(rootPath)

    fun replaceRootIndex(
        rootPath: String,
        entries: List<FileEntry>,
        syncedAtMillis: Long = System.currentTimeMillis(),
        mediaStoreVersion: String = "",
        mediaStoreGeneration: Long = -1L,
        syncSource: String = "filesystem"
    ) = indexedFiles.replaceRootIndex(
        rootPath, entries, syncedAtMillis, mediaStoreVersion, mediaStoreGeneration, syncSource
    )

    fun applyIncrementalSync(
        rootPath: String,
        upserts: List<FileEntry>,
        deletedPaths: List<String>,
        syncedAtMillis: Long = System.currentTimeMillis(),
        mediaStoreVersion: String = "",
        mediaStoreGeneration: Long = -1L,
        syncSource: String = "mediastore"
    ) = indexedFiles.applyIncrementalSync(
        rootPath, upserts, deletedPaths, syncedAtMillis, mediaStoreVersion, mediaStoreGeneration, syncSource
    )

    fun loadIndexedFilePaths(rootPath: String): HashSet<String> =
        indexedFiles.loadIndexedFilePaths(rootPath)

    fun upsertEntries(rootPath: String, entries: List<FileEntry>) =
        indexedFiles.upsertEntries(rootPath, entries)

    fun deletePathsAndDescendants(paths: List<String>) =
        indexedFiles.deletePathsAndDescendants(paths)

    fun queryCategory(
        rootPath: String,
        category: FileCategory,
        showHidden: Boolean,
        largeFileThresholdBytes: Long,
        recentCutoffMillis: Long,
        sortOrder: FileSortOrder? = null,
        limit: Int? = null
    ): List<FileEntry> = indexedFiles.queryCategory(
        rootPath, category, showHidden, largeFileThresholdBytes, recentCutoffMillis, sortOrder, limit
    )

    fun queryCategoryCounts(
        rootPath: String,
        showHidden: Boolean,
        largeFileThresholdBytes: Long,
        recentCutoffMillis: Long
    ): Map<FileCategory, Int> = indexedFiles.queryCategoryCounts(
        rootPath, showHidden, largeFileThresholdBytes, recentCutoffMillis
    )

    fun loadDirectorySnapshot(directoryPath: String): DirectorySnapshot? =
        indexedFiles.loadDirectorySnapshot(directoryPath)

    fun invalidateDirectorySnapshot(directoryPath: String) =
        indexedFiles.invalidateDirectorySnapshot(directoryPath)

    fun queryDirectory(
        directoryPath: String,
        showHidden: Boolean,
        sortOrder: FileSortOrder
    ): List<FileEntry> = indexedFiles.queryDirectory(directoryPath, showHidden, sortOrder)

    fun replaceDirectoryChildren(
        rootPath: String,
        directoryPath: String,
        children: List<FileEntry>,
        dirLastModifiedMillis: Long,
        syncedAtMillis: Long = System.currentTimeMillis()
    ) = indexedFiles.replaceDirectoryChildren(
        rootPath, directoryPath, children, dirLastModifiedMillis, syncedAtMillis
    )

    fun queryAllUnderPath(
        rootPath: String,
        scopePath: String,
        showHidden: Boolean
    ): List<FileEntry> = indexedFiles.queryAllUnderPath(rootPath, scopePath, showHidden)

    // --- Indexed File Search ---

    fun searchIndexedFiles(
        rootPath: String,
        scopePath: String,
        includeSubfolders: Boolean,
        hints: FileSearchSqlHints,
        largeFileThresholdBytes: Long,
        recentCutoffMillis: Long,
        useFts: Boolean = true,
        useLikePreFilter: Boolean = false,
        limit: Int = Int.MAX_VALUE,
        skipSqlSort: Boolean = false
    ): List<FileEntry> = search.searchIndexedFiles(
        rootPath, scopePath, includeSubfolders, hints,
        largeFileThresholdBytes, recentCutoffMillis, useFts, useLikePreFilter, limit, skipSqlSort
    )

    fun streamFuzzySearchIndexedFiles(
        rootPath: String,
        scopePath: String,
        includeSubfolders: Boolean,
        compiled: FileExplorerSearchEngine.CompiledFileSearch,
        largeFileThresholdBytes: Long,
        recentCutoffMillis: Long,
        maxResults: Int = Int.MAX_VALUE,
        isCancelled: () -> Boolean = { false }
    ): List<FileEntry> = search.streamFuzzySearchIndexedFiles(
        rootPath, scopePath, includeSubfolders, compiled,
        largeFileThresholdBytes, recentCutoffMillis, maxResults, isCancelled
    )

    fun queryContentSearchCandidates(
        rootPath: String,
        scopePath: String,
        includeSubfolders: Boolean,
        hints: FileSearchSqlHints,
        searchableExtensions: Set<String>,
        maxFileSizeBytes: Long,
        largeFileThresholdBytes: Long,
        recentCutoffMillis: Long,
        limit: Int = Int.MAX_VALUE
    ): List<FileEntry> = search.queryContentSearchCandidates(
        rootPath, scopePath, includeSubfolders, hints,
        searchableExtensions, maxFileSizeBytes, largeFileThresholdBytes, recentCutoffMillis, limit
    )

    // --- Persistent Full-Storage FTS4 Content Index ---

    fun queryPendingContentIndexFiles(
        rootPath: String,
        searchableExtensions: Set<String>,
        maxFileSizeBytes: Long,
        batchSize: Int = 64
    ): List<FileEntry> = contentIndex.queryPendingContentIndexFiles(
        rootPath, searchableExtensions, maxFileSizeBytes, batchSize
    )

    fun upsertIndexedContents(rootPath: String, items: List<IndexedContentEntry>) =
        contentIndex.upsertIndexedContents(rootPath, items)

    fun pruneStaleContentIndex(rootPath: String) =
        contentIndex.pruneStaleContentIndex(rootPath)

    fun getContentIndexStats(
        rootPath: String,
        searchableExtensions: Set<String>,
        maxFileSizeBytes: Long
    ): ContentIndexStats = contentIndex.getContentIndexStats(
        rootPath, searchableExtensions, maxFileSizeBytes
    )

    fun searchIndexedContentsFts(
        rootPath: String,
        scopePath: String,
        includeSubfolders: Boolean,
        hints: FileSearchSqlHints,
        ftsExpression: String,
        largeFileThresholdBytes: Long,
        recentCutoffMillis: Long,
        limit: Int = Int.MAX_VALUE
    ): List<FileContentMatch> = contentIndex.searchIndexedContentsFts(
        rootPath, scopePath, includeSubfolders, hints,
        ftsExpression, largeFileThresholdBytes, recentCutoffMillis, limit
    )

    fun scanIndexedContentsInDb(
        rootPath: String,
        scopePath: String,
        includeSubfolders: Boolean,
        hints: FileSearchSqlHints,
        compiled: FileExplorerSearchEngine.CompiledFileSearch,
        largeFileThresholdBytes: Long,
        recentCutoffMillis: Long,
        limit: Int = Int.MAX_VALUE,
        isCancelled: () -> Boolean = { false }
    ): List<FileContentMatch> = contentIndex.scanIndexedContentsInDb(
        rootPath, scopePath, includeSubfolders, hints,
        compiled, largeFileThresholdBytes, recentCutoffMillis, limit, isCancelled
    )

    // --- Explorer Metadata (Folder Sizes, Recents, Bookmarks, Overrides) ---

    fun getCachedFolderSize(folderPath: String, maxAgeMillis: Long = 10L * 60L * 1000L): Long? =
        metadata.getCachedFolderSize(folderPath, maxAgeMillis)

    fun saveCachedFolderSize(folderPath: String, sizeBytes: Long, fileCount: Int, folderCount: Int) =
        metadata.saveCachedFolderSize(folderPath, sizeBytes, fileCount, folderCount)

    fun loadRecentFolders(limit: Int = Int.MAX_VALUE): List<String> =
        metadata.loadRecentFolders(limit)

    fun recordRecentFolder(path: String, maxEntries: Int = Int.MAX_VALUE) =
        metadata.recordRecentFolder(path, maxEntries)

    fun replaceRecentFolders(paths: List<String>, maxEntries: Int = Int.MAX_VALUE) =
        metadata.replaceRecentFolders(paths, maxEntries)

    fun clearRecentFolders() =
        metadata.clearRecentFolders()

    fun loadCustomBookmarks(): List<QuickBookmark> =
        metadata.loadCustomBookmarks()

    fun hasAnyCustomBookmarks(): Boolean =
        metadata.hasAnyCustomBookmarks()

    fun toggleCustomBookmark(directoryPath: String): Boolean =
        metadata.toggleCustomBookmark(directoryPath)

    fun seedCustomBookmarks(paths: Collection<String>) =
        metadata.seedCustomBookmarks(paths)

    fun loadAllFolderOverrides(): Map<String, FolderDisplayOverride> =
        metadata.loadAllFolderOverrides()

    fun saveFolderOverride(directoryPath: String, override: FolderDisplayOverride) =
        metadata.saveFolderOverride(directoryPath, override)

    fun clearFolderOverride(directoryPath: String) =
        metadata.clearFolderOverride(directoryPath)

    companion object {
        const val DATABASE_NAME = "eye_file_explorer.db"
        const val DATABASE_VERSION = 6

        @Volatile
        private var instance: FileExplorerDatabase? = null

        fun getInstance(context: Context): FileExplorerDatabase {
            return instance ?: synchronized(this) {
                instance ?: FileExplorerDatabase(context.applicationContext).also { instance = it }
            }
        }

        fun resetInstanceForRestore() {
            synchronized(this) {
                runCatching { instance?.close() }
                instance = null
            }
        }
    }
}
