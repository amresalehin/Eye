package com.amresalehin.emregallery.data

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebStorage
import coil.Coil
import coil.annotation.ExperimentalCoilApi
import com.amresalehin.emregallery.face.EnteFaceModelManager
import com.amresalehin.emregallery.face.FaceThumbnailHelper
import com.amresalehin.emregallery.ocr.PpOcrV5ModelManager
import com.amresalehin.emregallery.ocr.TesseractModel
import com.amresalehin.emregallery.ocr.TesseractOcr
import com.amresalehin.emregallery.ocr.vlm.DeepReadModel
import com.amresalehin.emregallery.ocr.vlm.DeepReadModelManager
import com.amresalehin.emregallery.ocr.vlm.LlamaCppBridge
import com.amresalehin.emregallery.semantic.SemanticModelManager
import com.amresalehin.emregallery.semantic.SemanticModelProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.osmdroid.config.Configuration
import java.io.File

enum class StorageCleanupCategory {
    TEMP_AND_JUNK,
    IMAGE_AND_THUMBNAIL_CACHE,
    MAP_TILE_CACHE,
    METADATA_CACHES,
    BROWSER_AND_SEARCH_HISTORY,
    DOWNLOADED_MODELS
}

data class StorageCategorySummary(
    val category: StorageCleanupCategory,
    val bytes: Long,
    val fileCount: Int
)

data class AppStorageBreakdown(
    val tempAndJunk: StorageCategorySummary,
    val imageAndThumbnailCache: StorageCategorySummary,
    val mapTileCache: StorageCategorySummary,
    val metadataCaches: StorageCategorySummary,
    val downloadedModels: StorageCategorySummary
) {
    val totalSafeCacheAndJunkBytes: Long
        get() = tempAndJunk.bytes +
            imageAndThumbnailCache.bytes +
            mapTileCache.bytes +
            metadataCaches.bytes

    val totalManagedBytes: Long
        get() = totalSafeCacheAndJunkBytes + downloadedModels.bytes
}

data class StorageCleanupResult(
    val bytesFreed: Long,
    val filesRemoved: Int
)

/**
 * Centralized storage inspection and safe cleanup manager for Emre Gallery.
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
    private const val FACE_THUMBNAIL_DIR = "face-thumbnails-v3"
    private const val BUFFALO_FACE_MODEL_DIR = "face-models/buffalo_l"
    private const val RETIRED_LOCAL_VLM_DIR = "models/local_vlm"
    private const val EXIF_CACHE_DB = "exif_metadata_cache.db"
    private const val PHOTO_MAP_LOCATION_DB = "photo_map_locations.db"

    // Default age threshold for automatic startup sweeping so active tasks are never disrupted.
    private const val DEFAULT_ORPHAN_MIN_AGE_MS = 30L * 60L * 1000L

    /**
     * Sweeps temp files left in cacheDir by crashed or force-killed OCR/VLM, backup staging,
     * or downloader muxing tasks. Safe to call at app startup.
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

        val cacheDir = appContext.cacheDir
        if (cacheDir.isDirectory) {
            cacheDir.listFiles()?.forEach { entry ->
                if (isCrashOrphanTempEntry(entry) && entry.lastModified() <= cutoff) {
                    val stats = measurePath(entry)
                    if (runCatching { entry.deleteRecursively() }.getOrDefault(false)) {
                        freed += stats.first
                        removed += stats.second
                    }
                }
            }
        }

        // Retired legacy VLM directory if still present.
        val retiredVlm = File(appContext.filesDir, RETIRED_LOCAL_VLM_DIR)
        if (retiredVlm.exists()) {
            val stats = measurePath(retiredVlm)
            if (runCatching { retiredVlm.deleteRecursively() }.getOrDefault(false)) {
                freed += stats.first
                removed += stats.second
            }
        }

        return StorageCleanupResult(bytesFreed = freed, filesRemoved = removed)
    }

    suspend fun inspectStorage(context: Context): AppStorageBreakdown = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext

        val tempStats = measureTempAndJunk(appContext)
        val imageStats = measureImageAndThumbnailCaches(appContext)
        val mapStats = measureMapTileCache(appContext)
        val metadataStats = measureMetadataCaches(appContext)
        val modelStats = measureDownloadedModels(appContext)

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
                bytes = modelStats.first,
                fileCount = modelStats.second
            )
        )
    }

    suspend fun clearAllSafeCacheAndJunk(context: Context): StorageCleanupResult = withContext(Dispatchers.IO) {
        val results = listOf(
            clearCategory(context, StorageCleanupCategory.TEMP_AND_JUNK),
            clearCategory(context, StorageCleanupCategory.IMAGE_AND_THUMBNAIL_CACHE),
            clearCategory(context, StorageCleanupCategory.MAP_TILE_CACHE),
            clearCategory(context, StorageCleanupCategory.METADATA_CACHES)
        )
        StorageCleanupResult(
            bytesFreed = results.sumOf { it.bytesFreed },
            filesRemoved = results.sumOf { it.filesRemoved }
        )
    }

    suspend fun clearCategory(
        context: Context,
        category: StorageCleanupCategory
    ): StorageCleanupResult = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        when (category) {
            StorageCleanupCategory.TEMP_AND_JUNK -> clearTempAndJunk(appContext)
            StorageCleanupCategory.IMAGE_AND_THUMBNAIL_CACHE -> clearImageAndThumbnailCaches(appContext)
            StorageCleanupCategory.MAP_TILE_CACHE -> clearMapTileCache(appContext)
            StorageCleanupCategory.METADATA_CACHES -> clearMetadataCaches(appContext)
            StorageCleanupCategory.BROWSER_AND_SEARCH_HISTORY -> clearBrowserAndSearchHistory(appContext)
            StorageCleanupCategory.DOWNLOADED_MODELS -> clearDownloadedModels(appContext)
        }
    }

    private fun clearTempAndJunk(context: Context): StorageCleanupResult {
        val before = measureTempAndJunk(context)

        runCatching { VaultCrypto.pruneTempFiles(context, minAgeMillis = 0L) }
        runCatching { BrowserBlobCaptureStore.pruneUnusedCaptures(context, minAgeMillis = 0L) }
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
        val before = measureImageAndThumbnailCaches(context)

        runCatching {
            val loader = Coil.imageLoader(context)
            loader.memoryCache?.clear()
            loader.diskCache?.clear()
        }
        val coilDir = File(context.cacheDir, COIL_DISK_CACHE_DIR)
        if (coilDir.isDirectory) {
            coilDir.listFiles()?.forEach { runCatching { it.deleteRecursively() } }
        }

        runCatching { PreparedThumbnailCache.clearAll(context) }
        runCatching { FaceThumbnailHelper.clearDiskCache(context) }

        val after = measureImageAndThumbnailCaches(context)
        return StorageCleanupResult(
            bytesFreed = (before.first - after.first).coerceAtLeast(0L),
            filesRemoved = (before.second - after.second).coerceAtLeast(0)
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
        runCatching { MediaCaptureDateResolver.clearCache(context) }
        runCatching { ExifMetadataCache.getInstance(context).clearAll() }
        runCatching { PhotoMapLocationCache.getInstance(context).clearAll() }

        val after = measureMetadataCaches(context)
        return StorageCleanupResult(
            bytesFreed = (before.first - after.first).coerceAtLeast(0L),
            filesRemoved = (before.second - after.second).coerceAtLeast(0)
        )
    }

    private suspend fun clearBrowserAndSearchHistory(context: Context): StorageCleanupResult {
        runCatching { BrowserHistoryManager(context).clearHistory() }
        runCatching { PreferencesRepository.getInstance(context).clearRecentSearches() }
        runCatching {
            CookieManager.getInstance().removeAllCookies {
                runCatching { CookieManager.getInstance().flush() }
            }
        }
        runCatching { WebStorage.getInstance().deleteAllData() }
        return StorageCleanupResult(bytesFreed = 0L, filesRemoved = 0)
    }

    private fun clearDownloadedModels(context: Context): StorageCleanupResult {
        val before = measureDownloadedModels(context)

        // Semantic search models
        SemanticModelProfile.entries.forEach { profile ->
            runCatching { SemanticModelManager.deleteModel(context, profile) }
        }

        // Deep Read VLM models
        runCatching { LlamaCppBridge.release() }
        DeepReadModel.entries.forEach { model ->
            runCatching { DeepReadModelManager.deleteModel(context, model) }
        }

        // PP-OCRv5 models
        runCatching { PpOcrV5ModelManager.deleteAllModels(context) }

        // Tesseract models
        TesseractModel.entries.forEach { model ->
            runCatching { TesseractOcr.deleteModelStorage(context, model) }
        }

        // Face recognition models (Buffalo-L and Ente)
        runCatching { File(context.filesDir, BUFFALO_FACE_MODEL_DIR).deleteRecursively() }
        runCatching { EnteFaceModelManager.getModelDir(context).deleteRecursively() }

        val after = measureDownloadedModels(context)
        return StorageCleanupResult(
            bytesFreed = (before.first - after.first).coerceAtLeast(0L),
            filesRemoved = (before.second - after.second).coerceAtLeast(0)
        )
    }

    private fun measureTempAndJunk(context: Context): Pair<Long, Int> {
        val targets = mutableListOf<File>()
        targets += File(context.cacheDir, VAULT_PLAYBACK_TMP_DIR)
        targets += File(context.filesDir, BROWSER_BLOB_DIR)
        targets += File(context.filesDir, RETIRED_LOCAL_VLM_DIR)
        targets += PreparedThumbnailCache.legacyCacheDirectory(context)

        context.cacheDir.listFiles()?.forEach { entry ->
            if (isCrashOrphanTempEntry(entry)) {
                targets += entry
            }
        }
        return measurePaths(targets)
    }

    private fun measureImageAndThumbnailCaches(context: Context): Pair<Long, Int> {
        val targets = listOf(
            File(context.cacheDir, COIL_DISK_CACHE_DIR),
            PreparedThumbnailCache.cacheDirectory(context),
            File(context.filesDir, FACE_THUMBNAIL_DIR)
        )
        return measurePaths(targets)
    }

    private fun measureMapTileCache(context: Context): Pair<Long, Int> {
        return measurePaths(resolveMapTileCacheDirs(context))
    }

    private fun measureMetadataCaches(context: Context): Pair<Long, Int> {
        val targets = mutableListOf(
            MediaCatalogCache.catalogFile(context),
            MediaSnapshotCache.snapshotFile(context),
            MediaCaptureDateResolver.cacheFile(context)
        )
        listOf(EXIF_CACHE_DB, PHOTO_MAP_LOCATION_DB).forEach { dbName ->
            val dbFile = context.getDatabasePath(dbName)
            targets += dbFile
            targets += File("${dbFile.path}-wal")
            targets += File("${dbFile.path}-shm")
        }
        return measurePaths(targets)
    }

    private fun measureDownloadedModels(context: Context): Pair<Long, Int> {
        val targets = mutableListOf<File>()
        SemanticModelProfile.entries.forEach { profile ->
            targets += SemanticModelManager.getModelDir(context, profile)
        }
        DeepReadModel.entries.forEach { model ->
            targets += DeepReadModelManager.getModelDir(context, model)
        }
        targets += PpOcrV5ModelManager.getStorageDir(context)
        TesseractModel.entries.forEach { model ->
            targets += TesseractOcr.getTessdataDir(context, model)
        }
        targets += File(context.filesDir, BUFFALO_FACE_MODEL_DIR)
        targets += EnteFaceModelManager.getModelDir(context)
        return measurePaths(targets)
    }

    private fun resolveMapTileCacheDirs(context: Context): List<File> {
        val dirs = LinkedHashSet<File>()
        runCatching {
            Configuration.getInstance().osmdroidTileCache?.let { dirs += it }
        }
        dirs += File(context.cacheDir, "osmdroid")
        dirs += File(context.filesDir, "osmdroid")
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

    private fun measurePaths(paths: Collection<File>): Pair<Long, Int> {
        val seen = HashSet<String>()
        var totalBytes = 0L
        var totalFiles = 0
        for (path in paths) {
            val canonical = runCatching { path.canonicalPath }.getOrDefault(path.absolutePath)
            if (!seen.add(canonical)) continue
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
        path.walkTopDown().forEach { entry ->
            if (entry.isFile) {
                bytes += entry.length().coerceAtLeast(0L)
                count++
            }
        }
        return bytes to count
    }
}
