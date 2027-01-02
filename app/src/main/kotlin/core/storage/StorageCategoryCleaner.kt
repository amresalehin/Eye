package com.amresalehin.emre.core.storage

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebStorage
import coil.Coil
import coil.annotation.ExperimentalCoilApi
import com.amresalehin.emre.backup.AiBackupManager
import com.amresalehin.emre.gallery.map.AiLocationEstimationManager
import com.amresalehin.emre.gallery.map.PhotoMapBackgroundIndexer
import com.amresalehin.emre.search.PlaceLocationResolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.osmdroid.config.Configuration
import java.io.File
import kotlin.coroutines.resume
import com.amresalehin.emre.browser.downloader.DownloadActivityManager
import com.amresalehin.emre.browser.downloader.MediaInboxSearchHistory
import com.amresalehin.emre.browser.web.BrowserBlobCaptureStore
import com.amresalehin.emre.browser.web.BrowserFaviconCache
import com.amresalehin.emre.browser.web.BrowserHistoryManager
import com.amresalehin.emre.browser.web.LiveBrowserWebViewRegistry
import com.amresalehin.emre.core.catalog.MediaCatalogCache
import com.amresalehin.emre.core.catalog.MediaCatalogDatabase
import com.amresalehin.emre.core.catalog.MediaSnapshotCache
import com.amresalehin.emre.core.media.ExifMetadataCache
import com.amresalehin.emre.core.media.PreparedThumbnailCache
import com.amresalehin.emre.core.preferences.PreferencesRepository
import com.amresalehin.emre.gallery.map.PhotoMapLocationCache
import com.amresalehin.emre.people.data.FaceThumbnailFetcher
import com.amresalehin.emre.core.network.*
import com.amresalehin.emre.gallery.locked.*

/**
 * Executes category-level cache, temp, metadata, map tile, and browser history cleanups.
 */
internal object AppStorageCategoryCleaner {

    /**
     * Sweeps temp files left in cacheDir/externalCacheDir by crashed or force-killed OCR/VLM,
     * backup staging, or downloader muxing tasks. Safe to call at app startup.
     */
    fun pruneCrashOrphanedTempFiles(
        context: Context,
        minAgeMillis: Long = StoragePathMetrics.DEFAULT_ORPHAN_MIN_AGE_MS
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
                if (StoragePathMetrics.isCrashOrphanTempEntry(entry)) {
                    if (entry.name == StoragePathMetrics.BACKUP_STAGING_DIR && AiBackupManager.isOperationInProgress()) {
                        return@forEach
                    }
                    // For directories (e.g. emre_backup_staging), check the newest nested file
                    // timestamp so an actively written staging directory is never deleted.
                    val latestModified = StoragePathMetrics.newestModifiedMillis(entry)
                    if (latestModified <= cutoff) {
                        val stats = StoragePathMetrics.measurePath(entry)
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
            File(appContext.filesDir, StoragePathMetrics.RETIRED_LOCAL_VLM_DIR),
            File(appContext.filesDir, StoragePathMetrics.RETIRED_FACE_THUMBNAIL_DIR_V3),
            File(appContext.filesDir, StoragePathMetrics.RETIRED_FACE_THUMBNAIL_DIR_V4)
        ).forEach { retiredDir ->
            if (retiredDir.exists()) {
                val stats = StoragePathMetrics.measurePath(retiredDir)
                if (runCatching { retiredDir.deleteRecursively() }.getOrDefault(false)) {
                    freed += stats.first
                    removed += stats.second
                }
            }
        }

        return StorageCleanupResult(bytesFreed = freed, filesRemoved = removed)
    }

    fun clearTempAndJunk(context: Context): StorageCleanupResult {
        val before = AppStorageInspector.measureTempAndJunk(context)

        runCatching { VaultCrypto.pruneTempFiles(context, minAgeMillis = 0L) }
        runCatching { BrowserBlobCaptureStore.pruneUnusedCaptures(context, minAgeMillis = 0L) }
        runCatching { DownloadActivityManager.pruneOrphanedMediaThumbnails(context) }
        pruneCrashOrphanedTempFiles(context, minAgeMillis = 0L)

        // Legacy prepared thumbnails in cacheDir (current ones live in filesDir).
        val legacyPreparedDir = PreparedThumbnailCache.legacyCacheDirectory(context)
        if (legacyPreparedDir.exists()) {
            runCatching { legacyPreparedDir.deleteRecursively() }
        }

        val after = AppStorageInspector.measureTempAndJunk(context)
        return StorageCleanupResult(
            bytesFreed = (before.first - after.first).coerceAtLeast(0L),
            filesRemoved = (before.second - after.second).coerceAtLeast(0)
        )
    }

    @OptIn(ExperimentalCoilApi::class)
    fun clearImageAndThumbnailCaches(context: Context): StorageCleanupResult {
        val coilDir = File(context.cacheDir, StoragePathMetrics.COIL_DISK_CACHE_DIR)
        val coilBefore = StoragePathMetrics.measurePath(coilDir)
        val preparedBefore = StoragePathMetrics.measurePath(PreparedThumbnailCache.cacheDirectory(context))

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

        val coilAfter = StoragePathMetrics.measurePath(coilDir)
        val preparedAfter = StoragePathMetrics.measurePath(PreparedThumbnailCache.cacheDirectory(context))

        return StorageCleanupResult(
            bytesFreed = (coilBefore.first - coilAfter.first).coerceAtLeast(0L) +
                (preparedBefore.first - preparedAfter.first).coerceAtLeast(0L),
            filesRemoved = (coilBefore.second - coilAfter.second).coerceAtLeast(0) +
                (preparedBefore.second - preparedAfter.second).coerceAtLeast(0)
        )
    }

    fun clearMapTileCache(context: Context): StorageCleanupResult {
        val dirs = StoragePathMetrics.resolveMapTileCacheDirs(context)
        val before = StoragePathMetrics.measurePaths(dirs)
        dirs.forEach { dir ->
            if (dir.isDirectory) {
                dir.listFiles()?.forEach { child ->
                    runCatching { child.deleteRecursively() }
                }
            } else if (dir.isFile) {
                runCatching { dir.delete() }
            }
        }
        val after = StoragePathMetrics.measurePaths(dirs)
        return StorageCleanupResult(
            bytesFreed = (before.first - after.first).coerceAtLeast(0L),
            filesRemoved = (before.second - after.second).coerceAtLeast(0)
        )
    }

    fun clearMetadataCaches(context: Context): StorageCleanupResult {
        val before = AppStorageInspector.measureMetadataCaches(context)

        runCatching { MediaCatalogCache.clear(context) }
        runCatching { MediaSnapshotCache.clear(context) }
        // Preserve MediaCaptureDateResolver (media_capture_dates.bin) so clearing caches does not
        // force expensive EXIF/XMP/Takeout capture-date recalculations across the entire library.
        runCatching { MediaCatalogDatabase.clearPersistedCatalog(context) }
        runCatching { ExifMetadataCache.clearIfPresent(context) }
        runCatching { com.amresalehin.emre.metadata.UnifiedMetadataStore.clearIfPresent(context) }
        runCatching { AiLocationEstimationManager.cancelBatch(context) }
        runCatching { PhotoMapBackgroundIndexer.cancelIndexing() }
        runCatching { PhotoMapLocationCache.clearIfPresent(context) }
        runCatching { PlaceLocationResolver.clearInMemoryCache() }
        runCatching { PhotoMapBackgroundIndexer.resetForRestore() }

        val after = AppStorageInspector.measureMetadataCaches(context)
        return StorageCleanupResult(
            bytesFreed = (before.first - after.first).coerceAtLeast(0L),
            filesRemoved = (before.second - after.second).coerceAtLeast(0)
        )
    }

    suspend fun clearBrowserAndSearchHistory(context: Context): StorageCleanupResult {
        val before = AppStorageInspector.measureBrowserDiskCache(context)

        runCatching { BrowserHistoryManager(context).clearHistory() }
        runCatching { PreferencesRepository.getInstance(context).clearRecentSearches() }
        runCatching { MediaInboxSearchHistory(context).clear() }
        runCatching { OkHttpDownloader.sharedCookieJar.clearSession() }
        runCatching { LiveBrowserWebViewRegistry.clearActiveWebViewData() }
        runCatching { BrowserFaviconCache.clearAll(context) }

        // Await WebView cookie removal + flush cleanly instead of fire-and-forget.
        withTimeoutOrNull(StoragePathMetrics.COOKIE_CLEAR_TIMEOUT_MS) {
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
            withTimeoutOrNull(StoragePathMetrics.COOKIE_CLEAR_TIMEOUT_MS) {
                withContext(Dispatchers.Main.immediate) {
                    runCatching { WebStorage.getInstance().deleteAllData() }
                }
            }
        }

        StoragePathMetrics.resolveBrowserDiskCacheDirs(context).forEach { dir ->
            if (dir.isDirectory) {
                dir.listFiles()?.forEach { child ->
                    runCatching { child.deleteRecursively() }
                }
            } else if (dir.isFile) {
                runCatching { dir.delete() }
            }
        }

        val after = AppStorageInspector.measureBrowserDiskCache(context)
        return StorageCleanupResult(
            bytesFreed = (before.first - after.first).coerceAtLeast(0L),
            filesRemoved = (before.second - after.second).coerceAtLeast(0)
        )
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
            cfg.tileFileSystemCacheMaxBytes = StoragePathMetrics.OSMDROID_MAX_CACHE_BYTES
            cfg.tileFileSystemCacheTrimBytes = StoragePathMetrics.OSMDROID_TRIM_CACHE_BYTES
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
        maxBytes: Long = StoragePathMetrics.WEBVIEW_AUTO_PRUNE_THRESHOLD_BYTES
    ): StorageCleanupResult {
        val appContext = context.applicationContext
        val cacheDirs = StoragePathMetrics.resolveBrowserDiskCacheDirs(appContext)
        val before = StoragePathMetrics.measurePaths(cacheDirs)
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
        val after = StoragePathMetrics.measurePaths(cacheDirs)
        return StorageCleanupResult(
            bytesFreed = (before.first - after.first).coerceAtLeast(0L),
            filesRemoved = (before.second - after.second).coerceAtLeast(0)
        )
    }
}
