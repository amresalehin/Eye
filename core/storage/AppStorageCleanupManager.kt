package com.amresalehin.emregallery.core.storage

import android.content.Context
import android.os.StatFs
import android.webkit.CookieManager
import android.webkit.WebStorage
import coil.Coil
import coil.annotation.ExperimentalCoilApi
import com.amresalehin.emregallery.IndexingForegroundService
import com.amresalehin.emregallery.studio.backup.IntelligenceBackupManager
import com.amresalehin.emregallery.people.engine.BuffaloLFaceEngine
import com.amresalehin.emregallery.people.engine.YoloFaceModelManager
import com.amresalehin.emregallery.people.engine.FaceProcessingCoordinator
import com.amresalehin.emregallery.intelligence.ocr.OcrSyncEvents
import com.amresalehin.emregallery.intelligence.ocr.PpOcrV5ModelManager
import com.amresalehin.emregallery.intelligence.ocr.TesseractModel
import com.amresalehin.emregallery.intelligence.ocr.TesseractOcr
import com.amresalehin.emregallery.intelligence.ocr.vlm.DeepReadModel
import com.amresalehin.emregallery.intelligence.ocr.vlm.DeepReadModelManager
import com.amresalehin.emregallery.intelligence.ocr.vlm.LlamaCppBridge
import com.amresalehin.emregallery.intelligence.semantic.SemanticModelManager
import com.amresalehin.emregallery.intelligence.semantic.SemanticModelProfile
import com.amresalehin.emregallery.gallery.map.PhotoMapBackgroundIndexer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.osmdroid.config.Configuration
import java.io.File
import kotlin.coroutines.resume
import com.amresalehin.emregallery.browser.downloader.DownloadActivityManager
import com.amresalehin.emregallery.browser.downloader.MediaInboxSearchHistory
import com.amresalehin.emregallery.browser.web.BrowserBlobCaptureStore
import com.amresalehin.emregallery.browser.web.BrowserFaviconCache
import com.amresalehin.emregallery.browser.web.BrowserHistoryManager
import com.amresalehin.emregallery.browser.web.LiveBrowserWebViewRegistry
import com.amresalehin.emregallery.core.catalog.MediaCatalogCache
import com.amresalehin.emregallery.core.catalog.MediaCatalogDatabase
import com.amresalehin.emregallery.core.catalog.MediaSnapshotCache
import com.amresalehin.emregallery.core.media.ExifMetadataCache
import com.amresalehin.emregallery.core.media.PreparedThumbnailCache
import com.amresalehin.emregallery.core.preferences.PreferencesRepository
import com.amresalehin.emregallery.gallery.map.PhotoMapLocationCache
import com.amresalehin.emregallery.people.data.FaceThumbnailFetcher

enum class StorageCleanupCategory {
    TEMP_AND_JUNK,
    IMAGE_AND_THUMBNAIL_CACHE,
    MAP_TILE_CACHE,
    METADATA_CACHES,
    BROWSER_AND_SEARCH_HISTORY,
    DOWNLOADED_MODELS
}

enum class ModelStorageGroup(
    val displayName: String,
    val subtitle: String
) {
    SEMANTIC_SEARCH(
        displayName = "Semantic Search (CLIP & Knowledge)",
        subtitle = "On-device visual & text semantic search weights"
    ),
    DEEP_READ_VLM(
        displayName = "Deep Read Local VLM",
        subtitle = "Local vision-language OCR & scene analysis weights"
    ),
    PP_OCR_V5(
        displayName = "PP-OCRv5",
        subtitle = "PaddleOCR v5 text detection & script recognition packs"
    ),
    TESSERACT_OCR(
        displayName = "Tesseract OCR",
        subtitle = "Tesseract Fast & Best traineddata language packs"
    ),
    FACE_RECOGNITION(
        displayName = "Face Recognition",
        subtitle = "YOLO v5 & Buffalo L face detection and embedding weights"
    )
}

data class StorageCategorySummary(
    val category: StorageCleanupCategory,
    val bytes: Long,
    val fileCount: Int
)

data class ModelGroupSummary(
    val group: ModelStorageGroup,
    val bytes: Long,
    val fileCount: Int,
    val isBusyInService: Boolean = false
)

data class AppStorageBreakdown(
    val tempAndJunk: StorageCategorySummary,
    val imageAndThumbnailCache: StorageCategorySummary,
    val mapTileCache: StorageCategorySummary,
    val metadataCaches: StorageCategorySummary,
    val downloadedModels: StorageCategorySummary,
    val browserAndSearchData: StorageCategorySummary = StorageCategorySummary(
        category = StorageCleanupCategory.BROWSER_AND_SEARCH_HISTORY,
        bytes = 0L,
        fileCount = 0
    ),
    val browserHistoryCount: Int = 0,
    val gallerySearchCount: Int = 0,
    val inboxSearchCount: Int = 0,
    val modelGroups: List<ModelGroupSummary> = emptyList(),
    val deviceAvailableBytes: Long = 0L,
    val deviceTotalBytes: Long = 0L
) {
    val totalSafeCacheAndJunkBytes: Long
        get() = tempAndJunk.bytes +
            imageAndThumbnailCache.bytes +
            mapTileCache.bytes +
            metadataCaches.bytes

    val totalSafeCacheAndJunkFiles: Int
        get() = tempAndJunk.fileCount +
            imageAndThumbnailCache.fileCount +
            mapTileCache.fileCount +
            metadataCaches.fileCount

    val totalManagedBytes: Long
        get() = totalSafeCacheAndJunkBytes + browserAndSearchData.bytes + downloadedModels.bytes

    val totalBrowserHistoryAndSearchItems: Int
        get() = browserHistoryCount + gallerySearchCount + inboxSearchCount
}

data class StorageCleanupResult(
    val bytesFreed: Long,
    val filesRemoved: Int,
    val skippedReason: String? = null
)

/**
 * Process-wide reactive sync bus so screens (Storage & Clear Data, Indexing Status,
 * Photo Map, Browser Settings) stay immediately consistent after any cache or model mutation.
 */
object StorageSyncEvents {
    private val _storageVersion = MutableStateFlow(0L)
    val storageVersion: StateFlow<Long> = _storageVersion.asStateFlow()

    private val _modelInventoryVersion = MutableStateFlow(0L)
    val modelInventoryVersion: StateFlow<Long> = _modelInventoryVersion.asStateFlow()

    private val _metadataCacheClearedVersion = MutableStateFlow(0L)
    val metadataCacheClearedVersion: StateFlow<Long> = _metadataCacheClearedVersion.asStateFlow()

    fun notifyStorageChanged() {
        _storageVersion.update { it + 1L }
    }

    fun notifyModelInventoryChanged() {
        _modelInventoryVersion.update { it + 1L }
        _storageVersion.update { it + 1L }
    }

    fun notifyMetadataCacheCleared() {
        _metadataCacheClearedVersion.update { it + 1L }
        _storageVersion.update { it + 1L }
    }
}

/**
 * Centralized storage inspection and safe cleanup manager for Emre.
 *
 * Strictly preserves user media, Locked Vault files (`filesDir/locked_vault`), custom albums,
 * user notes, and app preferences. Only targets rebuildable caches, orphaned temp/junk files,
 * optional browsing/search history, and explicitly selected downloadable AI/OCR models.
 */
object AppStorageCleanupManager {

    private const val COIL_DISK_CACHE_DIR = "image_cache"
    private const val VAULT_PLAYBACK_TMP_DIR = "vault_playback_tmp"
    private const val BACKUP_STAGING_DIR = "emre_backup_staging"
    private const val BROWSER_BLOB_DIR = "browser_blob_captures"
    private const val WEBVIEW_AUTO_PRUNE_THRESHOLD_BYTES = 32L * 1024L * 1024L
    private const val OSMDROID_MAX_CACHE_BYTES = 64L * 1024L * 1024L
    private const val OSMDROID_TRIM_CACHE_BYTES = 48L * 1024L * 1024L
    private const val RETIRED_FACE_THUMBNAIL_DIR_V3 = "face-thumbnails-v3"
    private const val RETIRED_FACE_THUMBNAIL_DIR_V4 = "face-thumbnails-v4"
    private const val BUFFALO_FACE_MODEL_DIR = "face-models/buffalo_l"
    private const val RETIRED_LOCAL_VLM_DIR = "models/local_vlm"
    private const val EXIF_CACHE_DB = ExifMetadataCache.DB_NAME
    private const val PHOTO_MAP_LOCATION_DB = PhotoMapLocationCache.DB_NAME
    private const val MEDIA_CATALOG_DB = MediaCatalogDatabase.DATABASE_NAME

    // Default age threshold for automatic startup sweeping so active tasks are never disrupted.
    private const val DEFAULT_ORPHAN_MIN_AGE_MS = 30L * 60L * 1000L
    private const val COOKIE_CLEAR_TIMEOUT_MS = 3_000L

    private val cleanupMutex = Mutex()
    @Volatile
    private var cachedBreakdown: AppStorageBreakdown? = null

    fun getCachedBreakdown(): AppStorageBreakdown? = cachedBreakdown

    /**
     * Sweeps temp files left in cacheDir/externalCacheDir by crashed or force-killed OCR/VLM,
     * backup staging, or downloader muxing tasks. Safe to call at app startup.
     */
    fun pruneCrashOrphanedTempFiles(
        context: Context,
        minAgeMillis: Long = DEFAULT_ORPHAN_MIN_AGE_MS
    ): StorageCleanupResult {
        val appContext = context.applicationContext
        val now = System.currentTimeMillis()
        val cutoff = if (minAgeMillis <= 0L) Long.MAX_VALUE else now - minAgeMillis
        var freed = 0L
        var removed = 0

        val cacheRoots = LinkedHashSet<File>()
        cacheRoots += appContext.cacheDir
        appContext.externalCacheDir?.let { cacheRoots += it }

        for (root in cacheRoots) {
            if (!root.isDirectory) continue
            root.listFiles()?.forEach { entry ->
                if (isCrashOrphanTempEntry(entry)) {
                    if (entry.name == BACKUP_STAGING_DIR && IntelligenceBackupManager.isOperationInProgress()) {
                        return@forEach
                    }
                    // For directories (e.g. emre_backup_staging), check the newest nested file
                    // timestamp so an actively written staging directory is never deleted.
                    val latestModified = newestModifiedMillis(entry)
                    if (latestModified <= cutoff) {
                        val stats = measurePath(entry)
                        if (runCatching { entry.deleteRecursively() }.getOrDefault(false)) {
                            freed += stats.first
                            removed += stats.second
                        }
                    }
                }
            }
        }

        // Retired legacy cache/model directories if still present.
        listOf(
            File(appContext.filesDir, RETIRED_LOCAL_VLM_DIR),
            File(appContext.filesDir, RETIRED_FACE_THUMBNAIL_DIR_V3),
            File(appContext.filesDir, RETIRED_FACE_THUMBNAIL_DIR_V4)
        ).forEach { retiredDir ->
            if (retiredDir.exists()) {
                val stats = measurePath(retiredDir)
                if (runCatching { retiredDir.deleteRecursively() }.getOrDefault(false)) {
                    freed += stats.first
                    removed += stats.second
                }
            }
        }

        return StorageCleanupResult(bytesFreed = freed, filesRemoved = removed)
    }

    suspend fun inspectStorage(context: Context): AppStorageBreakdown = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        coroutineScope {
            val tempDeferred = async(Dispatchers.IO) { measureTempAndJunk(appContext) }
            val imageDeferred = async(Dispatchers.IO) { measureImageAndThumbnailCaches(appContext) }
            val mapDeferred = async(Dispatchers.IO) { measureMapTileCache(appContext) }
            val metadataDeferred = async(Dispatchers.IO) { measureMetadataCaches(appContext) }
            val browserCacheDeferred = async(Dispatchers.IO) { measureBrowserDiskCache(appContext) }
            val historyCountsDeferred = async(Dispatchers.IO) { measureHistoryAndSearchCounts(appContext) }
            val modelGroupsDeferred = async(Dispatchers.IO) { measureModelGroups(appContext) }
            val deviceStorageDeferred = async(Dispatchers.IO) { measureDeviceStorage(appContext) }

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

    suspend fun clearAllSafeCacheAndJunk(context: Context): StorageCleanupResult = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        cleanupMutex.withLock {
            val results = coroutineScope {
                listOf(
                    async(Dispatchers.IO) { clearTempAndJunk(appContext) },
                    async(Dispatchers.IO) { clearImageAndThumbnailCaches(appContext) },
                    async(Dispatchers.IO) { clearMapTileCache(appContext) },
                    async(Dispatchers.IO) { clearMetadataCaches(appContext) }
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
                StorageCleanupCategory.TEMP_AND_JUNK -> clearTempAndJunk(appContext)
                StorageCleanupCategory.IMAGE_AND_THUMBNAIL_CACHE -> clearImageAndThumbnailCaches(appContext)
                StorageCleanupCategory.MAP_TILE_CACHE -> clearMapTileCache(appContext)
                StorageCleanupCategory.METADATA_CACHES -> clearMetadataCaches(appContext)
                StorageCleanupCategory.BROWSER_AND_SEARCH_HISTORY -> clearBrowserAndSearchHistory(appContext)
                StorageCleanupCategory.DOWNLOADED_MODELS -> clearDownloadedModels(appContext)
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
            val result = clearModelGroupLocked(appContext, group)
            if (result.bytesFreed > 0L || result.filesRemoved > 0) {
                StorageSyncEvents.notifyModelInventoryChanged()
            }
            result
        }
    }

    internal fun isModelGroupActive(group: ModelStorageGroup): Boolean = when (group) {
        ModelStorageGroup.SEMANTIC_SEARCH ->
            IndexingForegroundService.isTaskActiveInProcess(IndexingForegroundService.TASK_SEMANTIC) ||
                IndexingForegroundService.isTaskActiveInProcess(IndexingForegroundService.TASK_SEMANTIC_MODEL)
        ModelStorageGroup.DEEP_READ_VLM ->
            IndexingForegroundService.isTaskActiveInProcess(IndexingForegroundService.TASK_OCR) ||
                IndexingForegroundService.isTaskActiveInProcess(IndexingForegroundService.TASK_AI)
        ModelStorageGroup.PP_OCR_V5,
        ModelStorageGroup.TESSERACT_OCR ->
            IndexingForegroundService.isTaskActiveInProcess(IndexingForegroundService.TASK_OCR)
        ModelStorageGroup.FACE_RECOGNITION ->
            FaceProcessingCoordinator.isBusy()
    }

    private fun clearTempAndJunk(context: Context): StorageCleanupResult {
        val before = measureTempAndJunk(context)

        runCatching { VaultCrypto.pruneTempFiles(context, minAgeMillis = 0L) }
        runCatching { BrowserBlobCaptureStore.pruneUnusedCaptures(context, minAgeMillis = 0L) }
        runCatching { DownloadActivityManager.pruneOrphanedMediaThumbnails(context) }
        pruneCrashOrphanedTempFiles(context, minAgeMillis = 0L)

        // Legacy prepared thumbnails in cacheDir (current ones live in filesDir).
        val legacyPreparedDir = PreparedThumbnailCache.legacyCacheDirectory(context)
        if (legacyPreparedDir.exists()) {
            runCatching { legacyPreparedDir.deleteRecursively() }
        }

        val after = measureTempAndJunk(context)
        return StorageCleanupResult(
            bytesFreed = (before.first - after.first).coerceAtLeast(0L),
            filesRemoved = (before.second - after.second).coerceAtLeast(0)
        )
    }

    @OptIn(ExperimentalCoilApi::class)
    private fun clearImageAndThumbnailCaches(context: Context): StorageCleanupResult {
        val coilDir = File(context.cacheDir, COIL_DISK_CACHE_DIR)
        val coilBefore = measurePath(coilDir)
        val preparedBefore = measurePath(PreparedThumbnailCache.cacheDirectory(context))

        val clearedViaCoil = runCatching {
            val loader = Coil.imageLoader(context)
            loader.memoryCache?.clear()
            if (coilDir.exists()) {
                val diskCache = loader.diskCache
                if (diskCache != null) {
                    diskCache.clear()
                    true
                } else {
                    false
                }
            } else {
                true
            }
        }.getOrDefault(false)

        // Only remove raw files in Coil's disk cache directory if Coil's DiskCache is unavailable,
        // so we never delete an open DiskLruCache journal file out from under Coil.
        if (!clearedViaCoil && coilDir.isDirectory) {
            coilDir.listFiles()?.forEach { runCatching { it.deleteRecursively() } }
        }

        runCatching { PreparedThumbnailCache.clearAll(context) }
        runCatching { FaceThumbnailFetcher.clearAll(context) }

        val coilAfter = measurePath(coilDir)
        val preparedAfter = measurePath(PreparedThumbnailCache.cacheDirectory(context))

        return StorageCleanupResult(
            bytesFreed = (coilBefore.first - coilAfter.first).coerceAtLeast(0L) +
                (preparedBefore.first - preparedAfter.first).coerceAtLeast(0L),
            filesRemoved = (coilBefore.second - coilAfter.second).coerceAtLeast(0) +
                (preparedBefore.second - preparedAfter.second).coerceAtLeast(0)
        )
    }

    private fun clearMapTileCache(context: Context): StorageCleanupResult {
        val dirs = resolveMapTileCacheDirs(context)
        val before = measurePaths(dirs)
        dirs.forEach { dir ->
            if (dir.isDirectory) {
                dir.listFiles()?.forEach { child ->
                    runCatching { child.deleteRecursively() }
                }
            } else if (dir.isFile) {
                runCatching { dir.delete() }
            }
        }
        val after = measurePaths(dirs)
        return StorageCleanupResult(
            bytesFreed = (before.first - after.first).coerceAtLeast(0L),
            filesRemoved = (before.second - after.second).coerceAtLeast(0)
        )
    }

    private fun clearMetadataCaches(context: Context): StorageCleanupResult {
        val before = measureMetadataCaches(context)

        runCatching { MediaCatalogCache.clear(context) }
        runCatching { MediaSnapshotCache.clear(context) }
        // Preserve MediaCaptureDateResolver (media_capture_dates.bin) so clearing caches does not
        // force expensive EXIF/XMP/Takeout capture-date recalculations across the entire library.
        runCatching { MediaCatalogDatabase.clearPersistedCatalog(context) }
        runCatching { ExifMetadataCache.clearIfPresent(context) }
        runCatching { com.amresalehin.emregallery.studio.metadata.UnifiedMetadataStore.clearIfPresent(context) }
        runCatching { PhotoMapLocationCache.clearIfPresent(context) }
        runCatching { PhotoMapBackgroundIndexer.resetForRestore() }

        val after = measureMetadataCaches(context)
        return StorageCleanupResult(
            bytesFreed = (before.first - after.first).coerceAtLeast(0L),
            filesRemoved = (before.second - after.second).coerceAtLeast(0)
        )
    }

    private suspend fun clearBrowserAndSearchHistory(context: Context): StorageCleanupResult {
        val before = measureBrowserDiskCache(context)

        runCatching { BrowserHistoryManager(context).clearHistory() }
        runCatching { PreferencesRepository.getInstance(context).clearRecentSearches() }
        runCatching { MediaInboxSearchHistory(context).clear() }
        runCatching { OkHttpDownloader.sharedCookieJar.clearSession() }
        runCatching { LiveBrowserWebViewRegistry.clearActiveWebViewData() }
        runCatching { BrowserFaviconCache.clearAll(context) }

        // Await WebView cookie removal + flush cleanly instead of fire-and-forget.
        withTimeoutOrNull(COOKIE_CLEAR_TIMEOUT_MS) {
            suspendCancellableCoroutine<Unit> { cont ->
                val started = runCatching {
                    val cm = CookieManager.getInstance()
                    cm.removeAllCookies {
                        runCatching { cm.flush() }
                        if (cont.isActive) cont.resume(Unit)
                    }
                    true
                }.getOrDefault(false)
                if (!started && cont.isActive) {
                    cont.resume(Unit)
                }
            }
        }

        runCatching {
            withTimeoutOrNull(COOKIE_CLEAR_TIMEOUT_MS) {
                withContext(Dispatchers.Main.immediate) {
                    runCatching { WebStorage.getInstance().deleteAllData() }
                }
            }
        }

        resolveBrowserDiskCacheDirs(context).forEach { dir ->
            if (dir.isDirectory) {
                dir.listFiles()?.forEach { child ->
                    runCatching { child.deleteRecursively() }
                }
            } else if (dir.isFile) {
                runCatching { dir.delete() }
            }
        }

        val after = measureBrowserDiskCache(context)
        return StorageCleanupResult(
            bytesFreed = (before.first - after.first).coerceAtLeast(0L),
            filesRemoved = (before.second - after.second).coerceAtLeast(0)
        )
    }

    private fun clearDownloadedModels(context: Context): StorageCleanupResult {
        var totalFreed = 0L
        var totalRemoved = 0
        val skippedGroups = mutableListOf<String>()

        for (group in ModelStorageGroup.entries) {
            val result = clearModelGroupLocked(context, group)
            totalFreed += result.bytesFreed
            totalRemoved += result.filesRemoved
            if (result.skippedReason != null) {
                skippedGroups += group.displayName
            }
        }

        val skippedReason = if (skippedGroups.isNotEmpty()) {
            "Skipped active model(s): ${skippedGroups.joinToString(", ")}. Stop active indexing or downloads first."
        } else {
            null
        }
        return StorageCleanupResult(
            bytesFreed = totalFreed,
            filesRemoved = totalRemoved,
            skippedReason = skippedReason
        )
    }

    private fun clearModelGroupLocked(
        context: Context,
        group: ModelStorageGroup
    ): StorageCleanupResult {
        if (isModelGroupActive(group)) {
            return StorageCleanupResult(
                bytesFreed = 0L,
                filesRemoved = 0,
                skippedReason = "${group.displayName} is currently active. Stop the running task before deleting."
            )
        }

        val targets = modelGroupPaths(context, group)
        val before = measurePaths(targets)

        when (group) {
            ModelStorageGroup.SEMANTIC_SEARCH -> {
                SemanticModelProfile.entries.forEach { profile ->
                    runCatching { SemanticModelManager.deleteModel(context, profile) }
                }
            }
            ModelStorageGroup.DEEP_READ_VLM -> {
                runCatching { LlamaCppBridge.release() }
                DeepReadModel.entries.forEach { model ->
                    runCatching { DeepReadModelManager.deleteModel(context, model) }
                }
            }
            ModelStorageGroup.PP_OCR_V5 -> {
                runCatching { PpOcrV5ModelManager.deleteAllModels(context) }
            }
            ModelStorageGroup.TESSERACT_OCR -> {
                TesseractModel.entries.forEach { model ->
                    runCatching { TesseractOcr.deleteModelStorage(context, model) }
                }
            }
            ModelStorageGroup.FACE_RECOGNITION -> {
                runCatching { File(context.filesDir, BUFFALO_FACE_MODEL_DIR).deleteRecursively() }
                runCatching { YoloFaceModelManager.getModelDir(context).deleteRecursively() }
                runCatching { BuffaloLFaceEngine.getModelDir(context).deleteRecursively() }
            }
        }

        if (group == ModelStorageGroup.DEEP_READ_VLM ||
            group == ModelStorageGroup.PP_OCR_V5 ||
            group == ModelStorageGroup.TESSERACT_OCR
        ) {
            OcrSyncEvents.notifyModelInventoryChanged()
        }

        val after = measurePaths(targets)
        return StorageCleanupResult(
            bytesFreed = (before.first - after.first).coerceAtLeast(0L),
            filesRemoved = (before.second - after.second).coerceAtLeast(0)
        )
    }

    private fun measureTempAndJunk(context: Context): Pair<Long, Int> {
        val targets = mutableListOf<File>()
        targets += File(context.cacheDir, VAULT_PLAYBACK_TMP_DIR)
        targets += File(context.cacheDir, BROWSER_BLOB_DIR)
        targets += File(context.filesDir, BROWSER_BLOB_DIR)
        targets += File(context.filesDir, RETIRED_LOCAL_VLM_DIR)
        targets += File(context.filesDir, RETIRED_FACE_THUMBNAIL_DIR_V3)
        targets += File(context.filesDir, RETIRED_FACE_THUMBNAIL_DIR_V4)
        targets += PreparedThumbnailCache.legacyCacheDirectory(context)

        val cacheRoots = LinkedHashSet<File>()
        cacheRoots += context.cacheDir
        context.externalCacheDir?.let { cacheRoots += it }
        for (root in cacheRoots) {
            root.listFiles()?.forEach { entry ->
                if (isCrashOrphanTempEntry(entry)) {
                    targets += entry
                }
            }
        }

        val base = measurePaths(targets)
        val orphanedThumbs = runCatching {
            DownloadActivityManager.measureOrphanedMediaThumbnails(context)
        }.getOrDefault(0L to 0)
        return (base.first + orphanedThumbs.first) to (base.second + orphanedThumbs.second)
    }

    private fun measureImageAndThumbnailCaches(context: Context): Pair<Long, Int> {
        val targets = listOf(
            File(context.cacheDir, COIL_DISK_CACHE_DIR),
            PreparedThumbnailCache.cacheDirectory(context)
        )
        return measurePaths(targets)
    }

    private fun measureMapTileCache(context: Context): Pair<Long, Int> {
        return measurePaths(resolveMapTileCacheDirs(context))
    }

    private fun measureMetadataCaches(context: Context): Pair<Long, Int> {
        val targets = mutableListOf(
            MediaCatalogCache.catalogFile(context),
            MediaSnapshotCache.snapshotFile(context)
        )
        listOf(MEDIA_CATALOG_DB, EXIF_CACHE_DB, PHOTO_MAP_LOCATION_DB, com.amresalehin.emregallery.studio.metadata.UnifiedMetadataStore.DB_NAME).forEach { dbName ->
            val dbFile = context.getDatabasePath(dbName)
            targets += dbFile
            targets += File("${dbFile.path}-wal")
            targets += File("${dbFile.path}-shm")
        }
        return measurePaths(targets)
    }

    private fun measureBrowserDiskCache(context: Context): Pair<Long, Int> {
        return measurePaths(resolveBrowserDiskCacheDirs(context))
    }

    private suspend fun measureHistoryAndSearchCounts(context: Context): Triple<Int, Int, Int> {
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

    private suspend fun measureModelGroups(context: Context): List<ModelGroupSummary> = coroutineScope {
        ModelStorageGroup.entries.map { group ->
            async(Dispatchers.IO) {
                currentCoroutineContext().ensureActive()
                val stats = measurePaths(modelGroupPaths(context, group))
                ModelGroupSummary(
                    group = group,
                    bytes = stats.first,
                    fileCount = stats.second,
                    isBusyInService = isModelGroupActive(group)
                )
            }
        }.awaitAll()
    }

    private fun modelGroupPaths(context: Context, group: ModelStorageGroup): List<File> = when (group) {
        ModelStorageGroup.SEMANTIC_SEARCH -> SemanticModelProfile.entries.map { profile ->
            SemanticModelManager.getModelDir(context, profile)
        }
        ModelStorageGroup.DEEP_READ_VLM -> DeepReadModel.entries.map { model ->
            DeepReadModelManager.getModelDir(context, model)
        }
        ModelStorageGroup.PP_OCR_V5 -> listOf(PpOcrV5ModelManager.getStorageDir(context))
        ModelStorageGroup.TESSERACT_OCR -> TesseractModel.entries.map { model ->
            TesseractOcr.getTessdataDir(context, model)
        }
        ModelStorageGroup.FACE_RECOGNITION -> listOf(
            File(context.filesDir, BUFFALO_FACE_MODEL_DIR),
            YoloFaceModelManager.getModelDir(context),
            BuffaloLFaceEngine.getModelDir(context)
        )
    }

    private fun measureDeviceStorage(context: Context): Pair<Long, Long> {
        return runCatching {
            val stat = StatFs(context.filesDir.absolutePath)
            stat.availableBytes.coerceAtLeast(0L) to stat.totalBytes.coerceAtLeast(0L)
        }.getOrDefault(0L to 0L)
    }

    private fun resolveMapTileCacheDirs(context: Context): List<File> {
        val dirs = LinkedHashSet<File>()
        runCatching {
            Configuration.getInstance().osmdroidTileCache?.let { dirs += it }
        }
        dirs += File(context.cacheDir, "osmdroid")
        dirs += File(context.filesDir, "osmdroid")
        context.externalCacheDir?.let { dirs += File(it, "osmdroid") }
        return dirs.toList()
    }

    /**
     * Points OSMDroid's tile cache to cacheDir (instead of filesDir / User data) with a bounded
     * 64 MB cap, and removes any legacy filesDir/osmdroid tile cache directory.
     */
    fun configureBoundedMapTileCache(context: Context) {
        val appContext = context.applicationContext
        runCatching {
            val baseDir = File(appContext.cacheDir, "osmdroid")
            val tileDir = File(baseDir, "tiles")
            val cfg = Configuration.getInstance()
            cfg.osmdroidBasePath = baseDir
            cfg.osmdroidTileCache = tileDir
            cfg.tileFileSystemCacheMaxBytes = OSMDROID_MAX_CACHE_BYTES
            cfg.tileFileSystemCacheTrimBytes = OSMDROID_TRIM_CACHE_BYTES
        }
        val legacyFilesOsmdroid = File(appContext.filesDir, "osmdroid")
        if (legacyFilesOsmdroid.exists()) {
            runCatching { legacyFilesOsmdroid.deleteRecursively() }
        }
    }

    /**
     * Automatically clears disposable Chromium WebView disk caches under app_webview/Default and
     * cacheDir once they grow past [maxBytes], preserving cookies, logins, and LocalStorage.
     * Call before WebView warm-up on startup so cache handles are not open during pruning.
     */
    fun pruneWebViewCachesIfOverBudget(
        context: Context,
        maxBytes: Long = WEBVIEW_AUTO_PRUNE_THRESHOLD_BYTES
    ): StorageCleanupResult {
        val appContext = context.applicationContext
        val cacheDirs = resolveBrowserDiskCacheDirs(appContext)
        val before = measurePaths(cacheDirs)
        if (before.first <= maxBytes) {
            return StorageCleanupResult(bytesFreed = 0L, filesRemoved = 0)
        }
        cacheDirs.forEach { dir ->
            if (dir.isDirectory) {
                dir.listFiles()?.forEach { child ->
                    runCatching { child.deleteRecursively() }
                }
            } else if (dir.isFile) {
                runCatching { dir.delete() }
            }
        }
        val after = measurePaths(cacheDirs)
        return StorageCleanupResult(
            bytesFreed = (before.first - after.first).coerceAtLeast(0L),
            filesRemoved = (before.second - after.second).coerceAtLeast(0)
        )
    }

    private fun resolveBrowserDiskCacheDirs(context: Context): List<File> {
        val dirs = LinkedHashSet<File>()
        dirs += File(context.cacheDir, "WebView")
        dirs += File(context.cacheDir, "org.chromium.android_webview")
        val dataDir = context.filesDir.parentFile
        if (dataDir != null) {
            val webViewDefault = File(dataDir, "app_webview/Default")
            dirs += File(webViewDefault, "Cache")
            dirs += File(webViewDefault, "Code Cache")
            dirs += File(webViewDefault, "GPUCache")
            dirs += File(webViewDefault, "GrShaderCache")
            dirs += File(webViewDefault, "DawnCache")
            dirs += File(webViewDefault, "GraphiteDawnCache")
            dirs += File(webViewDefault, "Service Worker/CacheStorage")
            dirs += File(webViewDefault, "Service Worker/ScriptCache")
        }
        return dirs.toList()
    }

    internal fun isCrashOrphanTempEntry(file: File): Boolean {
        val name = file.name
        return name == BACKUP_STAGING_DIR ||
            (file.isFile && (
                (name.startsWith("deep_read_") && name.endsWith(".jpg")) ||
                    (name.startsWith("local_vlm_") && name.endsWith(".jpg")) ||
                    name.endsWith("_reddit_audio.m4a")
                ))
    }

    private fun newestModifiedMillis(path: File): Long {
        if (!path.exists()) return 0L
        var latest = path.lastModified()
        if (path.isFile) return latest
        val stack = ArrayDeque<File>()
        stack.addLast(path)
        while (stack.isNotEmpty()) {
            val current = stack.removeLast()
            val mod = current.lastModified()
            if (mod > latest) latest = mod
            if (current.isDirectory) {
                runCatching { current.listFiles() }.getOrNull()?.forEach { child ->
                    stack.addLast(child)
                }
            }
        }
        return latest
    }

    /**
     * Measures the deduplicated byte size and file count across [paths].
     * Eliminates both exact duplicates and parent-child overlaps (for example,
     * `cache/osmdroid/tiles` nested inside `cache/osmdroid`) so bytes are never double-counted.
     */
    internal fun measurePaths(paths: Collection<File>): Pair<Long, Int> {
        val canonicalized = paths.mapNotNull { file ->
            if (!file.exists()) return@mapNotNull null
            val canonical = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)
            canonical to file
        }.sortedBy { it.first.length }

        val includedRoots = mutableListOf<String>()
        var totalBytes = 0L
        var totalFiles = 0

        for ((canonical, path) in canonicalized) {
            val alreadyCovered = includedRoots.any { parent ->
                canonical == parent || canonical.startsWith("$parent${File.separator}")
            }
            if (alreadyCovered) continue
            includedRoots += canonical
            val (bytes, count) = measurePath(path)
            totalBytes += bytes
            totalFiles += count
        }
        return totalBytes to totalFiles
    }

    private fun measurePath(path: File): Pair<Long, Int> {
        if (!path.exists()) return 0L to 0
        if (path.isFile) return path.length().coerceAtLeast(0L) to 1
        var bytes = 0L
        var count = 0
        val stack = ArrayDeque<File>()
        stack.addLast(path)
        while (stack.isNotEmpty()) {
            val current = stack.removeLast()
            val children = runCatching { current.listFiles() }.getOrNull() ?: continue
            for (child in children) {
                if (child.isFile) {
                    bytes += child.length().coerceAtLeast(0L)
                    count++
                } else if (child.isDirectory) {
                    stack.addLast(child)
                }
            }
        }
        return bytes to count
    }
}
