package com.amresalehin.emregallery.core.storage

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import com.amresalehin.emregallery.browser.downloader.DownloadActivityManager
import com.amresalehin.emregallery.browser.downloader.MediaInboxSearchHistory
import com.amresalehin.emregallery.browser.web.BrowserHistoryManager
import com.amresalehin.emregallery.core.catalog.MediaCatalogCache
import com.amresalehin.emregallery.core.catalog.MediaSnapshotCache
import com.amresalehin.emregallery.core.media.PreparedThumbnailCache
import com.amresalehin.emregallery.core.preferences.PreferencesRepository

/**
 * Inspects and caches the breakdown of managed caches, history counts, models, and device storage.
 */
internal object AppStorageInspector {

    @Volatile
    private var cachedBreakdown: AppStorageBreakdown? = null

    fun getCachedBreakdown(): AppStorageBreakdown? = cachedBreakdown

    suspend fun inspectStorage(context: Context): AppStorageBreakdown = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        coroutineScope {
            val tempDeferred = async(Dispatchers.IO) { measureTempAndJunk(appContext) }
            val imageDeferred = async(Dispatchers.IO) { measureImageAndThumbnailCaches(appContext) }
            val mapDeferred = async(Dispatchers.IO) { measureMapTileCache(appContext) }
            val metadataDeferred = async(Dispatchers.IO) { measureMetadataCaches(appContext) }
            val browserCacheDeferred = async(Dispatchers.IO) { measureBrowserDiskCache(appContext) }
            val historyCountsDeferred = async(Dispatchers.IO) { measureHistoryAndSearchCounts(appContext) }
            val modelGroupsDeferred = async(Dispatchers.IO) { ModelStorageCleaner.measureModelGroups(appContext) }
            val deviceStorageDeferred = async(Dispatchers.IO) { StoragePathMetrics.measureDeviceStorage(appContext) }

            val tempStats = tempDeferred.await()
            val imageStats = imageDeferred.await()
            val mapStats = mapDeferred.await()
            val metadataStats = metadataDeferred.await()
            val browserCacheStats = browserCacheDeferred.await()
            val (browserHistoryCount, gallerySearchCount, inboxSearchCount) = historyCountsDeferred.await()
            val modelGroups = modelGroupsDeferred.await()
            val (deviceAvailableBytes, deviceTotalBytes) = deviceStorageDeferred.await()

            val totalModelBytes = modelGroups.sumOf { it.bytes }
            val totalModelFiles = modelGroups.sumOf { it.fileCount }

            AppStorageBreakdown(
                tempAndJunk = StorageCategorySummary(
                    category = StorageCleanupCategory.TEMP_AND_JUNK,
                    bytes = tempStats.first,
                    fileCount = tempStats.second
                ),
                imageAndThumbnailCache = StorageCategorySummary(
                    category = StorageCleanupCategory.IMAGE_AND_THUMBNAIL_CACHE,
                    bytes = imageStats.first,
                    fileCount = imageStats.second
                ),
                mapTileCache = StorageCategorySummary(
                    category = StorageCleanupCategory.MAP_TILE_CACHE,
                    bytes = mapStats.first,
                    fileCount = mapStats.second
                ),
                metadataCaches = StorageCategorySummary(
                    category = StorageCleanupCategory.METADATA_CACHES,
                    bytes = metadataStats.first,
                    fileCount = metadataStats.second
                ),
                downloadedModels = StorageCategorySummary(
                    category = StorageCleanupCategory.DOWNLOADED_MODELS,
                    bytes = totalModelBytes,
                    fileCount = totalModelFiles
                ),
                browserAndSearchData = StorageCategorySummary(
                    category = StorageCleanupCategory.BROWSER_AND_SEARCH_HISTORY,
                    bytes = browserCacheStats.first,
                    fileCount = browserCacheStats.second
                ),
                browserHistoryCount = browserHistoryCount,
                gallerySearchCount = gallerySearchCount,
                inboxSearchCount = inboxSearchCount,
                modelGroups = modelGroups,
                deviceAvailableBytes = deviceAvailableBytes,
                deviceTotalBytes = deviceTotalBytes
            ).also { cachedBreakdown = it }
        }
    }

    fun measureTempAndJunk(context: Context): Pair<Long, Int> {
        val targets = mutableListOf<File>()
        targets += File(context.cacheDir, StoragePathMetrics.VAULT_PLAYBACK_TMP_DIR)
        targets += File(context.cacheDir, StoragePathMetrics.BROWSER_BLOB_DIR)
        targets += File(context.filesDir, StoragePathMetrics.BROWSER_BLOB_DIR)
        targets += File(context.filesDir, StoragePathMetrics.RETIRED_LOCAL_VLM_DIR)
        targets += File(context.filesDir, StoragePathMetrics.RETIRED_FACE_THUMBNAIL_DIR_V3)
        targets += File(context.filesDir, StoragePathMetrics.RETIRED_FACE_THUMBNAIL_DIR_V4)
        targets += PreparedThumbnailCache.legacyCacheDirectory(context)

        val cacheRoots = LinkedHashSet<File>()
        cacheRoots += context.cacheDir
        context.externalCacheDir?.let { cacheRoots += it }
        for (root in cacheRoots) {
            root.listFiles()?.forEach { entry ->
                if (StoragePathMetrics.isCrashOrphanTempEntry(entry)) {
                    targets += entry
                }
            }
        }

        val base = StoragePathMetrics.measurePaths(targets)
        val orphanedThumbs = runCatching {
            DownloadActivityManager.measureOrphanedMediaThumbnails(context)
        }.getOrDefault(0L to 0)
        return (base.first + orphanedThumbs.first) to (base.second + orphanedThumbs.second)
    }

    fun measureImageAndThumbnailCaches(context: Context): Pair<Long, Int> {
        val targets = listOf(
            File(context.cacheDir, StoragePathMetrics.COIL_DISK_CACHE_DIR),
            PreparedThumbnailCache.cacheDirectory(context)
        )
        return StoragePathMetrics.measurePaths(targets)
    }

    fun measureMapTileCache(context: Context): Pair<Long, Int> {
        return StoragePathMetrics.measurePaths(StoragePathMetrics.resolveMapTileCacheDirs(context))
    }

    fun measureMetadataCaches(context: Context): Pair<Long, Int> {
        val targets = mutableListOf(
            MediaCatalogCache.catalogFile(context),
            MediaSnapshotCache.snapshotFile(context)
        )
        listOf(StoragePathMetrics.MEDIA_CATALOG_DB, StoragePathMetrics.EXIF_CACHE_DB, StoragePathMetrics.PHOTO_MAP_LOCATION_DB, com.amresalehin.emregallery.studio.metadata.UnifiedMetadataStore.DB_NAME).forEach { dbName ->
            val dbFile = context.getDatabasePath(dbName)
            targets += dbFile
            targets += File("${dbFile.path}-wal")
            targets += File("${dbFile.path}-shm")
        }
        return StoragePathMetrics.measurePaths(targets)
    }

    fun measureBrowserDiskCache(context: Context): Pair<Long, Int> {
        return StoragePathMetrics.measurePaths(StoragePathMetrics.resolveBrowserDiskCacheDirs(context))
    }

    suspend fun measureHistoryAndSearchCounts(context: Context): Triple<Int, Int, Int> {
        val browserHistoryCount = runCatching {
            BrowserHistoryManager(context).allSites.first().size
        }.getOrDefault(0)
        val gallerySearchCount = runCatching {
            PreferencesRepository.getInstance(context).recentSearches.first().size
        }.getOrDefault(0)
        val inboxSearchCount = runCatching {
            MediaInboxSearchHistory(context).recentSearches.first().size
        }.getOrDefault(0)
        return Triple(browserHistoryCount, gallerySearchCount, inboxSearchCount)
    }
}
