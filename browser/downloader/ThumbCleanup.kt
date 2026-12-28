package com.amresalehin.emregallery.browser.downloader

import android.content.Context
import kotlinx.coroutines.launch
import java.io.File
import com.amresalehin.emregallery.core.storage.StorageCleanupResult

/** Managed download-thumbnail orphan measurement and cleanup for [DownloadActivityManager]. */
internal object DownloadThumbnailCleanupManager {

    private fun managedThumbnailDirs(context: Context): List<File> {
        val appCtx = context.applicationContext
        return listOf(
            File(appCtx.cacheDir, "media_thumbnails"),
            File(appCtx.filesDir, "media_thumbnails")
        )
    }

    fun deleteManagedThumbnailsAsync(removedItems: List<DownloadActivityItem>) {
        val ctx = DownloadActivityState.appContext ?: return
        val paths = removedItems.mapNotNull { it.thumbnailUrl }.filter { it.isNotBlank() }
        if (paths.isEmpty()) return
        DownloadActivityState.scope.launch {
            val thumbDirs = managedThumbnailDirs(ctx).mapNotNull { dir ->
                runCatching { dir.canonicalPath + File.separator }.getOrNull()
            }
            if (thumbDirs.isEmpty()) return@launch
            for (path in paths) {
                runCatching {
                    val file = File(path)
                    val canonical = file.canonicalPath
                    if (thumbDirs.any { prefix -> canonical.startsWith(prefix) } && file.isFile) {
                        file.delete()
                    }
                }
            }
        }
    }

    fun measureOrphanedMediaThumbnails(context: Context): Pair<Long, Int> {
        val referenced = DownloadActivityState.activitiesFlow.value
            .mapNotNull { it.thumbnailUrl }
            .mapNotNull { runCatching { File(it).canonicalPath }.getOrNull() }
            .toHashSet()
        val now = System.currentTimeMillis()
        var bytes = 0L
        var count = 0
        for (thumbDir in managedThumbnailDirs(context)) {
            val files = thumbDir.listFiles() ?: continue
            for (file in files) {
                if (!file.isFile) continue
                if (file.name.endsWith(".tmp") && (now - file.lastModified()) < 60_000L) continue
                val canonical = runCatching { file.canonicalPath }.getOrNull() ?: continue
                if (canonical !in referenced) {
                    bytes += file.length().coerceAtLeast(0L)
                    count++
                }
            }
        }
        return bytes to count
    }

    fun pruneOrphanedMediaThumbnails(context: Context): StorageCleanupResult {
        val appCtx = context.applicationContext
        val referenced = DownloadActivityState.activitiesFlow.value
            .mapNotNull { it.thumbnailUrl }
            .mapNotNull { runCatching { File(it).canonicalPath }.getOrNull() }
            .toHashSet()
        val now = System.currentTimeMillis()
        var freed = 0L
        var removed = 0
        for (thumbDir in managedThumbnailDirs(appCtx)) {
            val files = thumbDir.listFiles() ?: continue
            for (file in files) {
                if (!file.isFile) continue
                if (file.name.endsWith(".tmp") && (now - file.lastModified()) < 60_000L) continue
                val canonical = runCatching { file.canonicalPath }.getOrNull() ?: continue
                if (canonical !in referenced) {
                    val size = file.length().coerceAtLeast(0L)
                    if (runCatching { file.delete() }.getOrDefault(false)) {
                        freed += size
                        removed++
                    }
                }
            }
            if (thumbDir.parentFile == appCtx.filesDir && (thumbDir.listFiles()?.isEmpty() == true)) {
                runCatching { thumbDir.delete() }
            }
        }
        return StorageCleanupResult(bytesFreed = freed, filesRemoved = removed)
    }
}
