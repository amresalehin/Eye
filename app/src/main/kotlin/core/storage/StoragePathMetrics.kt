package com.amresalehin.emregallery.core.storage

import android.content.Context
import android.os.StatFs
import kotlinx.coroutines.flow.first
import org.osmdroid.config.Configuration
import java.io.File
import com.amresalehin.emregallery.core.catalog.MediaCatalogDatabase
import com.amresalehin.emregallery.core.media.ExifMetadataCache
import com.amresalehin.emregallery.gallery.map.PhotoMapLocationCache

/**
 * Shared storage path definitions, crash-orphan detection, and deduplicated disk-usage measurement.
 */
internal object StoragePathMetrics {

    const val COIL_DISK_CACHE_DIR = "image_cache"
    const val VAULT_PLAYBACK_TMP_DIR = "vault_playback_tmp"
    const val BACKUP_STAGING_DIR = "emre_backup_staging"
    const val BROWSER_BLOB_DIR = "browser_blob_captures"
    const val WEBVIEW_AUTO_PRUNE_THRESHOLD_BYTES = 32L * 1024L * 1024L
    const val OSMDROID_MAX_CACHE_BYTES = 64L * 1024L * 1024L
    const val OSMDROID_TRIM_CACHE_BYTES = 48L * 1024L * 1024L
    const val RETIRED_FACE_THUMBNAIL_DIR_V3 = "face-thumbnails-v3"
    const val RETIRED_FACE_THUMBNAIL_DIR_V4 = "face-thumbnails-v4"
    const val BUFFALO_FACE_MODEL_DIR = "face-models/buffalo_l"
    const val RETIRED_LOCAL_VLM_DIR = "models/local_vlm"
    const val EXIF_CACHE_DB = ExifMetadataCache.DB_NAME
    const val PHOTO_MAP_LOCATION_DB = PhotoMapLocationCache.DB_NAME
    const val MEDIA_CATALOG_DB = MediaCatalogDatabase.DATABASE_NAME

    // Default age threshold for automatic startup sweeping so active tasks are never disrupted.
    const val DEFAULT_ORPHAN_MIN_AGE_MS = 30L * 60L * 1000L
    const val COOKIE_CLEAR_TIMEOUT_MS = 3_000L

    fun measureDeviceStorage(context: Context): Pair<Long, Long> {
        return runCatching {
            val stat = StatFs(context.filesDir.absolutePath)
            stat.availableBytes.coerceAtLeast(0L) to stat.totalBytes.coerceAtLeast(0L)
        }.getOrDefault(0L to 0L)
    }

    fun resolveMapTileCacheDirs(context: Context): List<File> {
        val dirs = LinkedHashSet<File>()
        runCatching {
            Configuration.getInstance().osmdroidTileCache?.let { dirs += it }
        }
        dirs += File(context.cacheDir, "osmdroid")
        dirs += File(context.filesDir, "osmdroid")
        context.externalCacheDir?.let { dirs += File(it, "osmdroid") }
        return dirs.toList()
    }

    fun resolveBrowserDiskCacheDirs(context: Context): List<File> {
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

    fun isCrashOrphanTempEntry(file: File): Boolean {
        val name = file.name
        return name == BACKUP_STAGING_DIR ||
            (file.isFile && (
                (name.startsWith("deep_read_") && name.endsWith(".jpg")) ||
                    (name.startsWith("local_vlm_") && name.endsWith(".jpg")) ||
                    name.endsWith("_reddit_audio.m4a")
                ))
    }

    fun newestModifiedMillis(path: File): Long {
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
    fun measurePaths(paths: Collection<File>): Pair<Long, Int> {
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

    fun measurePath(path: File): Pair<Long, Int> {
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
