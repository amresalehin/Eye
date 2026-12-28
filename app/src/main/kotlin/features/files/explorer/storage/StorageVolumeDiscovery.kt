package com.amresalehin.emregallery.files.explorer

import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import java.io.File

/**
 * Discovers internal, removable (SD/USB), and SAF-mounted storage volumes,
 * reads volume capacity stats, and manages default and custom directory bookmarks.
 */
object StorageVolumeDiscovery {

    @Volatile
    private var cachedStorageVolumes: List<StorageVolumeInfo>? = null

    fun peekCachedStorageVolumes(): List<StorageVolumeInfo>? = cachedStorageVolumes

    fun buildInitialPrimaryVolume(): List<StorageVolumeInfo> {
        cachedStorageVolumes?.let { if (it.isNotEmpty()) return it }
        return runCatching {
            val primaryRoot = Environment.getExternalStorageDirectory()
            if (primaryRoot != null && primaryRoot.exists()) {
                val path = primaryRoot.absolutePath
                val (total, free) = readStorageStats(path)
                listOf(
                    StorageVolumeInfo(
                        name = "Internal Storage",
                        rootPath = path,
                        totalBytes = total,
                        freeBytes = free,
                        isRemovable = false
                    )
                )
            } else {
                emptyList()
            }
        }.getOrDefault(emptyList())
    }

    fun primaryStorageRootPath(): String =
        Environment.getExternalStorageDirectory().absolutePath

    fun discoverStorageVolumes(context: Context): List<StorageVolumeInfo> {
        val volumes = mutableListOf<StorageVolumeInfo>()
        val seenPaths = LinkedHashSet<String>()

        val primaryRoot = Environment.getExternalStorageDirectory()
        if (primaryRoot != null && primaryRoot.exists()) {
            val path = primaryRoot.absolutePath
            seenPaths.add(path)
            val (total, free) = readStorageStats(path)
            volumes.add(
                StorageVolumeInfo(
                    name = "Internal Storage",
                    rootPath = path,
                    totalBytes = total,
                    freeBytes = free,
                    isRemovable = false
                )
            )
        }

        // API 30+: authoritative StorageManager volume enumeration
        runCatching {
            val storageManager = context.getSystemService(Context.STORAGE_SERVICE) as? StorageManager
            if (storageManager != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                storageManager.storageVolumes.forEach { volume ->
                    val dir = volume.directory ?: return@forEach
                    val path = dir.absolutePath
                    if (dir.exists() && seenPaths.add(path)) {
                        val (total, free) = readStorageStats(path)
                        val desc = volume.getDescription(context)?.takeIf { it.isNotBlank() }
                            ?: if (volume.isRemovable) "SD Card / USB" else "Storage"
                        volumes.add(
                            StorageVolumeInfo(
                                name = desc,
                                rootPath = path,
                                totalBytes = total,
                                freeBytes = free,
                                isRemovable = volume.isRemovable
                            )
                        )
                    }
                }
            }
        }

        // API 26–29 fallback (and secondary mount discovery): derive removable SD / USB roots from getExternalFilesDirs
        runCatching {
            context.getExternalFilesDirs(null)?.forEach { appDir ->
                if (appDir == null) return@forEach
                val abs = appDir.absolutePath
                val androidIdx = abs.indexOf("/Android/data/")
                if (androidIdx > 0) {
                    val volumeRoot = File(abs.substring(0, androidIdx))
                    val path = volumeRoot.absolutePath
                    if (volumeRoot.exists() && volumeRoot.isDirectory && seenPaths.add(path)) {
                        val (total, free) = readStorageStats(path)
                        volumes.add(
                            StorageVolumeInfo(
                                name = volumeRoot.name.ifBlank { "SD Card / USB" },
                                rootPath = path,
                                totalBytes = total,
                                freeBytes = free,
                                isRemovable = true
                            )
                        )
                    }
                }
            }
        }

        // Append user-mounted SAF tree roots (SD cards, USB OTG, or restricted folders)
        runCatching {
            SafStorageBridge.loadMountedVolumes(context).forEach { safVol ->
                if (seenPaths.add(safVol.rootPath)) {
                    volumes.add(safVol)
                }
            }
        }

        if (volumes.isNotEmpty()) {
            cachedStorageVolumes = volumes
        }
        return volumes
    }

    fun readStorageStats(path: String): Pair<Long, Long> {
        return runCatching {
            val stat = StatFs(path)
            stat.totalBytes to stat.availableBytes
        }.getOrDefault(0L to 0L)
    }

    fun defaultQuickBookmarks(rootPath: String): List<QuickBookmark> {
        val candidates = listOf(
            "Downloads" to File(rootPath, Environment.DIRECTORY_DOWNLOADS),
            "DCIM" to File(rootPath, Environment.DIRECTORY_DCIM),
            "Pictures" to File(rootPath, Environment.DIRECTORY_PICTURES),
            "Documents" to File(rootPath, Environment.DIRECTORY_DOCUMENTS),
            "Movies" to File(rootPath, Environment.DIRECTORY_MOVIES),
            "Music" to File(rootPath, Environment.DIRECTORY_MUSIC)
        )
        return candidates
            .filter { (_, dir) -> dir.exists() && dir.isDirectory }
            .map { (label, dir) -> QuickBookmark(label = label, path = dir.absolutePath, isCustom = false) }
    }

    fun loadCustomBookmarks(context: Context): List<QuickBookmark> {
        val db = FileExplorerDatabase.getInstance(context)
        if (!db.hasAnyCustomBookmarks()) {
            val prefs = context.getSharedPreferences(FileExplorerConstants.PREFS_NAME, Context.MODE_PRIVATE)
            val legacy = prefs.getStringSet(FileExplorerConstants.KEY_BOOKMARKS, emptySet()).orEmpty()
            if (legacy.isNotEmpty()) {
                db.seedCustomBookmarks(legacy)
                prefs.edit().remove(FileExplorerConstants.KEY_BOOKMARKS).apply()
            }
        }
        return db.loadCustomBookmarks()
    }

    fun toggleCustomBookmark(context: Context, directoryPath: String): Boolean {
        val db = FileExplorerDatabase.getInstance(context)
        return db.toggleCustomBookmark(directoryPath)
    }
}
