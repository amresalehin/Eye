package com.amresalehin.emregallery.core.storage

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Centralized storage inspection and safe cleanup manager for Emre.
 *
 * Strictly preserves user media, Locked Vault files (`filesDir/locked_vault`), custom albums,
 * user notes, and app preferences. Only targets rebuildable caches, orphaned temp/junk files,
 * optional browsing/search history, and explicitly selected downloadable AI/OCR models.
 */
object AppStorageCleanupManager {

    private val cleanupMutex = Mutex()

    fun getCachedBreakdown(): AppStorageBreakdown? = AppStorageInspector.getCachedBreakdown()

    fun pruneCrashOrphanedTempFiles(
        context: Context,
        minAgeMillis: Long = StoragePathMetrics.DEFAULT_ORPHAN_MIN_AGE_MS
    ): StorageCleanupResult = AppStorageCategoryCleaner.pruneCrashOrphanedTempFiles(context, minAgeMillis)

    suspend fun inspectStorage(context: Context): AppStorageBreakdown =
        AppStorageInspector.inspectStorage(context)

    suspend fun clearAllSafeCacheAndJunk(context: Context): StorageCleanupResult = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        cleanupMutex.withLock {
            val results = coroutineScope {
                listOf(
                    async(Dispatchers.IO) { AppStorageCategoryCleaner.clearTempAndJunk(appContext) },
                    async(Dispatchers.IO) { AppStorageCategoryCleaner.clearImageAndThumbnailCaches(appContext) },
                    async(Dispatchers.IO) { AppStorageCategoryCleaner.clearMapTileCache(appContext) },
                    async(Dispatchers.IO) { AppStorageCategoryCleaner.clearMetadataCaches(appContext) }
                ).awaitAll()
            }
            StorageSyncEvents.notifyMetadataCacheCleared()
            StorageCleanupResult(
                bytesFreed = results.sumOf { it.bytesFreed },
                filesRemoved = results.sumOf { it.filesRemoved }
            )
        }
    }

    suspend fun clearCategory(
        context: Context,
        category: StorageCleanupCategory
    ): StorageCleanupResult = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        cleanupMutex.withLock {
            val result = when (category) {
                StorageCleanupCategory.TEMP_AND_JUNK -> AppStorageCategoryCleaner.clearTempAndJunk(appContext)
                StorageCleanupCategory.IMAGE_AND_THUMBNAIL_CACHE -> AppStorageCategoryCleaner.clearImageAndThumbnailCaches(appContext)
                StorageCleanupCategory.MAP_TILE_CACHE -> AppStorageCategoryCleaner.clearMapTileCache(appContext)
                StorageCleanupCategory.METADATA_CACHES -> AppStorageCategoryCleaner.clearMetadataCaches(appContext)
                StorageCleanupCategory.BROWSER_AND_SEARCH_HISTORY -> AppStorageCategoryCleaner.clearBrowserAndSearchHistory(appContext)
                StorageCleanupCategory.DOWNLOADED_MODELS -> ModelStorageCleaner.clearDownloadedModels(appContext)
            }
            when (category) {
                StorageCleanupCategory.METADATA_CACHES -> StorageSyncEvents.notifyMetadataCacheCleared()
                StorageCleanupCategory.DOWNLOADED_MODELS -> StorageSyncEvents.notifyModelInventoryChanged()
                else -> StorageSyncEvents.notifyStorageChanged()
            }
            result
        }
    }

    suspend fun clearModelGroup(
        context: Context,
        group: ModelStorageGroup
    ): StorageCleanupResult = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        cleanupMutex.withLock {
            val result = ModelStorageCleaner.clearModelGroupLocked(appContext, group)
            if (result.bytesFreed > 0L || result.filesRemoved > 0) {
                StorageSyncEvents.notifyModelInventoryChanged()
            }
            result
        }
    }

    internal fun isModelGroupActive(group: ModelStorageGroup): Boolean =
        ModelStorageCleaner.isModelGroupActive(group)

    fun configureBoundedMapTileCache(context: Context) =
        AppStorageCategoryCleaner.configureBoundedMapTileCache(context)

    fun pruneWebViewCachesIfOverBudget(
        context: Context,
        maxBytes: Long = StoragePathMetrics.WEBVIEW_AUTO_PRUNE_THRESHOLD_BYTES
    ): StorageCleanupResult = AppStorageCategoryCleaner.pruneWebViewCachesIfOverBudget(context, maxBytes)

    internal fun isCrashOrphanTempEntry(file: File): Boolean =
        StoragePathMetrics.isCrashOrphanTempEntry(file)

    internal fun measurePaths(paths: Collection<File>): Pair<Long, Int> =
        StoragePathMetrics.measurePaths(paths)
}
