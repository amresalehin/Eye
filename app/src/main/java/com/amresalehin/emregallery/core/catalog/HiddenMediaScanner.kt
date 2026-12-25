package com.amresalehin.emregallery.core.catalog

import android.content.Context
import android.net.Uri
import android.os.Environment
import com.amresalehin.emregallery.core.ui.UiResponsivenessCoordinator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/**
 * Scans external storage for media files and folders normally hidden by Android's MediaStore:
 * - Dot-prefixed folders (e.g. `.hidden`, `.Statuses`, `DCIM/.secret`), excluding OS thumbnail/cache/trash dirs
 * - Dot-prefixed media files (e.g. `.photo.jpg`)
 * - Folders (and subtrees) containing a `.nomedia` marker
 * - `Android/media/` subdirectories (e.g. WhatsApp/Telegram app media folders)
 */
object HiddenMediaScanner {

    private val IMAGE_MIME_TYPES = mapOf(
        "jpg" to "image/jpeg",
        "jpeg" to "image/jpeg",
        "png" to "image/png",
        "webp" to "image/webp",
        "gif" to "image/gif",
        "heic" to "image/heic",
        "heif" to "image/heif",
        "avif" to "image/avif",
        "bmp" to "image/bmp",
        "dng" to "image/x-adobe-dng",
        "raw" to "image/x-dcraw",
        "arw" to "image/x-sony-arw",
        "cr2" to "image/x-canon-cr2",
        "nef" to "image/x-nikon-nef"
    )

    private val VIDEO_MIME_TYPES = mapOf(
        "mp4" to "video/mp4",
        "m4v" to "video/mp4",
        "mkv" to "video/x-matroska",
        "webm" to "video/webm",
        "mov" to "video/quicktime",
        "avi" to "video/x-msvideo",
        "3gp" to "video/3gpp",
        "ts" to "video/mp2t",
        "flv" to "video/x-flv"
    )

    // Common non-media file extensions skipped by name before issuing FUSE stat() calls.
    private val NON_MEDIA_FILE_EXTENSIONS = setOf(
        "opus", "ogg", "mp3", "m4a", "aac", "wav", "flac", "amr", "wma",
        "pdf", "txt", "md", "csv", "json", "xml", "html", "htm", "log",
        "doc", "docx", "xls", "xlsx", "ppt", "pptx", "epub", "rtf",
        "zip", "rar", "7z", "tar", "gz", "xz", "bz2", "apk", "apks", "xapk", "obb",
        "db", "db-wal", "db-shm", "sqlite", "sqlite3", "crypt12", "crypt14", "crypt15",
        "bin", "dat", "bak", "tmp", "part", "crdownload", "ini", "cfg", "properties",
        "so", "dex", "odex", "vdex", "jar", "class", "py", "js", "kt", "java", "cpp", "h"
    )

    private const val MAX_SCAN_DEPTH = 14

    // Standard Android/OEM system cache, thumbnail, and trash directories to skip even when
    // "Show Hidden Files & Folders" is enabled.
    private val IGNORED_DIR_NAMES = setOf(
        ".thumbnails",
        ".thumbs",
        ".thumbdata",
        ".trash",
        ".trashed",
        ".trashbin",
        ".recycle",
        ".recycle_bin",
        ".cache",
        ".temp",
        ".tmp",
        ".android_secure",
        ".git",
        "node_modules",
        "lost.dir"
    )

    private data class DirNode(
        val dir: File,
        val relativePath: String,
        val insideHiddenTree: Boolean,
        val depth: Int
    )

    suspend fun scanHiddenMedia(
        context: Context,
        existingMedia: List<MediaItem>
    ): List<MediaItem> = withContext(UiResponsivenessCoordinator.backgroundIndexingDispatcher) {
        val roots = collectStorageRoots(context)
        if (roots.isEmpty()) return@withContext emptyList()
        scanRoots(roots, existingMedia, yieldForUi = true)
    }

    /**
     * Loads every hidden media item inside one selected Device Folders entry.
     *
     * This deliberately scans only the requested subtree. Folder covers are discovered with a
     * one-item-per-folder scan, so they must not be mistaken for the folder's complete contents.
     */
    suspend fun scanHiddenMediaInFolder(
        context: Context,
        folderRelativePath: String,
        existingMedia: List<MediaItem>
    ): List<MediaItem> = withContext(UiResponsivenessCoordinator.backgroundIndexingDispatcher) {
        val segments = folderRelativePath
            .replace('\\', '/')
            .split('/')
            .filter { it.isNotBlank() }
        if (segments.isEmpty() || segments.any { it == "." || it == ".." }) {
            return@withContext emptyList()
        }
        val normalizedPath = segments.joinToString("/")
        val results = ArrayList<MediaItem>()
        for (storageRoot in collectStorageRoots(context)) {
            val canonicalRoot = runCatching { storageRoot.canonicalFile }.getOrNull() ?: continue
            val targetDir = runCatching { File(canonicalRoot, normalizedPath).canonicalFile }.getOrNull()
                ?: continue
            val rootPrefix = canonicalRoot.path.trimEnd(File.separatorChar) + File.separator
            if (!targetDir.path.startsWith(rootPrefix) || !targetDir.isDirectory || !targetDir.canRead()) {
                continue
            }

            val alreadyFound = if (results.isEmpty()) existingMedia else existingMedia + results
            results += scanRoots(
                roots = listOf(targetDir),
                existingMedia = alreadyFound,
                yieldForUi = true,
                initialRelativePath = normalizedPath,
                initialInsideHiddenTree = isInsideHiddenTree(canonicalRoot, segments)
            )
        }
        results.sortedByDescending { it.dateTakenMillis }
    }

    private fun isInsideHiddenTree(storageRoot: File, segments: List<String>): Boolean {
        var current = storageRoot
        val pathParts = ArrayList<String>(segments.size)
        var insideHiddenTree = false
        for (segment in segments) {
            // A .nomedia marker in any ancestor hides the selected folder's entire subtree.
            if (!insideHiddenTree && current.list()?.any { it.equals(".nomedia", ignoreCase = true) } == true) {
                insideHiddenTree = true
            }
            pathParts += segment
            val relativePath = pathParts.joinToString("/")
            if (segment.startsWith(".") ||
                relativePath.equals("Android/media", ignoreCase = true) ||
                relativePath.startsWith("Android/media/", ignoreCase = true)
            ) {
                insideHiddenTree = true
            }
            current = File(current, segment)
        }
        return insideHiddenTree
    }

    /**
     * Fast, UI-priority hidden folder discovery for Device Folders.
     *
     * Runs on [Dispatchers.IO] (never queued behind OCR/AI/Face background indexers and never
     * paused while the user scrolls), emits at most one representative cover [MediaItem] per
     * hidden folder to avoid per-file FUSE stat() overhead, and invokes [onProgress] progressively
     * as new hidden folders are found.
     */
    suspend fun scanHiddenFolderCovers(
        context: Context,
        onProgress: suspend (List<MediaItem>) -> Unit = {}
    ): List<MediaItem> = withContext(Dispatchers.IO) {
        val roots = collectStorageRoots(context)
        if (roots.isEmpty()) return@withContext emptyList()
        scanRootsForFolderCovers(roots, onProgress)
    }

    internal suspend fun scanRootsForFolderCovers(
        roots: List<File>,
        onProgress: suspend (List<MediaItem>) -> Unit = {}
    ): List<MediaItem> {
        val discovered = ArrayList<MediaItem>(32)
        val visitedDirs = HashSet<String>(256)
        var dirsScanned = 0
        var lastEmittedCount = 0
        var lastEmitTimeMs = System.currentTimeMillis()

        for (root in roots) {
            if (!root.exists() || !root.isDirectory || !root.canRead()) continue
            val stack = ArrayDeque<DirNode>()
            stack.addLast(DirNode(root, "", false, 0))

            while (stack.isNotEmpty()) {
                val node = stack.removeLast()
                dirsScanned++
                if (dirsScanned % 64 == 0) {
                    currentCoroutineContext().ensureActive()
                }

                val dirKey = if (node.depth <= 1) {
                    runCatching { node.dir.canonicalPath }.getOrElse { node.dir.absolutePath }
                } else {
                    node.dir.absolutePath
                }
                if (!visitedDirs.add(dirKey)) continue

                // Use File.list() (readdir only) so we can filter by filename & extension
                // before issuing any per-entry FUSE stat() syscalls.
                val names = node.dir.list() ?: continue
                if (names.isEmpty()) continue

                val hasNoMediaMarker = !node.insideHiddenTree &&
                    names.any { it.equals(".nomedia", ignoreCase = true) }
                val dirIsHidden = node.insideHiddenTree || hasNoMediaMarker

                var coverFoundForDir = false

                for (childName in names) {
                    if (childName.equals(".nomedia", ignoreCase = true)) continue
                    if (childName.startsWith(".trashed-", ignoreCase = true)) continue
                    if (childName.startsWith(".pending-", ignoreCase = true)) continue
                    if (childName.startsWith(".thumbdata", ignoreCase = true)) continue

                    val dotIdx = childName.lastIndexOf('.')
                    val ext = if (dotIdx > 0 && dotIdx < childName.length - 1) {
                        childName.substring(dotIdx + 1).lowercase(Locale.ROOT)
                    } else {
                        ""
                    }

                    val imageMime = if (ext.isNotEmpty()) IMAGE_MIME_TYPES[ext] else null
                    val videoMime = if (ext.isNotEmpty() && imageMime == null) VIDEO_MIME_TYPES[ext] else null
                    val mimeType = imageMime ?: videoMime

                    if (mimeType != null) {
                        // Known media file extension: only stat() one valid cover file per hidden folder.
                        if (!coverFoundForDir && (dirIsHidden || childName.startsWith("."))) {
                            val child = File(node.dir, childName)
                            val sizeBytes = child.length()
                            if (sizeBytes > 0L && child.isFile) {
                                val lastModifiedMillis = child.lastModified().coerceAtLeast(0L)
                                val lastModifiedSec = lastModifiedMillis / 1000L
                                discovered.add(
                                    MediaItem(
                                        id = stableNegativeId(child.absolutePath),
                                        uri = Uri.fromFile(child).toString(),
                                        name = childName,
                                        mimeType = mimeType,
                                        dateAddedSeconds = lastModifiedSec,
                                        dateTakenMillis = lastModifiedMillis,
                                        sizeBytes = sizeBytes,
                                        width = 0,
                                        height = 0,
                                        relativePath = node.relativePath,
                                        isVideo = videoMime != null,
                                        durationMillis = 0L,
                                        isTrashed = false,
                                        orientationDegrees = 0,
                                        dateModifiedSeconds = lastModifiedSec,
                                        mediaStoreDateTakenMillis = lastModifiedMillis
                                    )
                                )
                                coverFoundForDir = true
                            }
                        }
                        continue
                    }

                    if (ext.isNotEmpty() && ext in NON_MEDIA_FILE_EXTENSIONS) continue
                    if (node.depth >= MAX_SCAN_DEPTH) continue

                    val childNameLower = childName.lowercase(Locale.ROOT)
                    if (childNameLower in IGNORED_DIR_NAMES) continue

                    val childRel = if (node.relativePath.isEmpty()) childName else "${node.relativePath}/$childName"
                    val childRelLower = childRel.lowercase(Locale.ROOT)
                    if (childRelLower == "android/data" || childRelLower == "android/obb") continue

                    val child = File(node.dir, childName)
                    if (!child.isDirectory) continue

                    val childHidden = dirIsHidden ||
                        childName.startsWith(".") ||
                        childRelLower == "android/media" ||
                        childRelLower.startsWith("android/media/")

                    stack.addLast(DirNode(child, childRel, childHidden, node.depth + 1))
                }

                if (discovered.size > lastEmittedCount) {
                    val now = System.currentTimeMillis()
                    if (discovered.size - lastEmittedCount >= 4 || now - lastEmitTimeMs >= 180L) {
                        lastEmittedCount = discovered.size
                        lastEmitTimeMs = now
                        onProgress(ArrayList(discovered))
                    }
                }
            }
        }

        if (discovered.size != lastEmittedCount) {
            onProgress(ArrayList(discovered))
        }
        return discovered
    }

    internal suspend fun scanRoots(
        roots: List<File>,
        existingMedia: List<MediaItem>,
        yieldForUi: Boolean = true,
        initialRelativePath: String = "",
        initialInsideHiddenTree: Boolean = false
    ): List<MediaItem> {
        val existingByPathAndName = HashSet<String>(existingMedia.size * 2)
        val existingUris = HashSet<String>(existingMedia.size)
        for (item in existingMedia) {
            existingUris.add(item.uri)
            val normPath = item.relativePath.trim().trim('/').lowercase(Locale.ROOT)
            val normName = item.name.trim().lowercase(Locale.ROOT)
            existingByPathAndName.add("$normPath/$normName")
        }

        val results = ArrayList<MediaItem>(64)
        val visitedDirs = HashSet<String>(256)
        var dirsScanned = 0

        for (root in roots) {
            if (!root.exists() || !root.isDirectory || !root.canRead()) continue
            val stack = ArrayDeque<DirNode>()
            stack.addLast(DirNode(root, initialRelativePath, initialInsideHiddenTree, 0))

            while (stack.isNotEmpty()) {
                val node = stack.removeLast()
                dirsScanned++
                if (dirsScanned % 128 == 0) {
                    currentCoroutineContext().ensureActive()
                    if (yieldForUi) {
                        UiResponsivenessCoordinator.awaitUiIdle()
                    }
                }

                val dirKey = if (node.depth <= 1) {
                    runCatching { node.dir.canonicalPath }.getOrElse { node.dir.absolutePath }
                } else {
                    node.dir.absolutePath
                }
                if (!visitedDirs.add(dirKey)) continue

                val names = node.dir.list() ?: continue
                if (names.isEmpty()) continue

                // Check .nomedia by filename first to avoid per-entry stat() calls.
                val hasNoMediaMarker = !node.insideHiddenTree &&
                    names.any { it.equals(".nomedia", ignoreCase = true) }
                val dirIsHidden = node.insideHiddenTree || hasNoMediaMarker
                val relPathLower = node.relativePath.lowercase(Locale.ROOT)

                for (childName in names) {
                    if (childName.equals(".nomedia", ignoreCase = true)) continue
                    if (childName.startsWith(".trashed-", ignoreCase = true)) continue
                    if (childName.startsWith(".pending-", ignoreCase = true)) continue
                    if (childName.startsWith(".thumbdata", ignoreCase = true)) continue

                    val dotIdx = childName.lastIndexOf('.')
                    val ext = if (dotIdx > 0 && dotIdx < childName.length - 1) {
                        childName.substring(dotIdx + 1).lowercase(Locale.ROOT)
                    } else {
                        ""
                    }

                    val imageMime = if (ext.isNotEmpty()) IMAGE_MIME_TYPES[ext] else null
                    val videoMime = if (ext.isNotEmpty() && imageMime == null) VIDEO_MIME_TYPES[ext] else null
                    val mimeType = imageMime ?: videoMime

                    if (mimeType != null) {
                        val isHiddenFile = dirIsHidden || childName.startsWith(".")
                        if (!isHiddenFile) continue

                        val normKey = "$relPathLower/${childName.lowercase(Locale.ROOT)}"
                        if (normKey in existingByPathAndName) continue

                        val child = File(node.dir, childName)
                        val uriString = Uri.fromFile(child).toString()
                        if (uriString in existingUris) continue

                        val sizeBytes = child.length()
                        if (sizeBytes <= 0L || !child.isFile) continue

                        val lastModifiedMillis = child.lastModified().coerceAtLeast(0L)
                        val lastModifiedSec = lastModifiedMillis / 1000L
                        val itemId = stableNegativeId(child.absolutePath)

                        results.add(
                            MediaItem(
                                id = itemId,
                                uri = uriString,
                                name = childName,
                                mimeType = mimeType,
                                dateAddedSeconds = lastModifiedSec,
                                dateTakenMillis = lastModifiedMillis,
                                sizeBytes = sizeBytes,
                                width = 0,
                                height = 0,
                                relativePath = node.relativePath,
                                isVideo = videoMime != null,
                                durationMillis = 0L,
                                isTrashed = false,
                                orientationDegrees = 0,
                                dateModifiedSeconds = lastModifiedSec,
                                mediaStoreDateTakenMillis = lastModifiedMillis
                            )
                        )
                        continue
                    }

                    if (ext.isNotEmpty() && ext in NON_MEDIA_FILE_EXTENSIONS) continue
                    if (node.depth >= MAX_SCAN_DEPTH) continue

                    val childNameLower = childName.lowercase(Locale.ROOT)
                    if (childNameLower in IGNORED_DIR_NAMES) continue

                    val childRel = if (node.relativePath.isEmpty()) childName else "${node.relativePath}/$childName"
                    val childRelLower = childRel.lowercase(Locale.ROOT)
                    if (childRelLower == "android/data" || childRelLower == "android/obb") continue

                    val child = File(node.dir, childName)
                    if (!child.isDirectory) continue

                    val childHidden = dirIsHidden ||
                        childName.startsWith(".") ||
                        childRelLower == "android/media" ||
                        childRelLower.startsWith("android/media/")

                    stack.addLast(DirNode(child, childRel, childHidden, node.depth + 1))
                }
            }
        }

        results.sortByDescending { it.dateTakenMillis }
        return results
    }

    private fun collectStorageRoots(context: Context): List<File> {
        val roots = LinkedHashMap<String, File>()
        runCatching {
            val primary = Environment.getExternalStorageDirectory()
            if (primary != null && primary.exists() && primary.isDirectory) {
                roots[primary.canonicalPath] = primary
            }
        }
        // Also include mounted secondary SD card / USB storage roots if available.
        runCatching {
            context.getExternalFilesDirs(null).forEach { appDir ->
                if (appDir != null) {
                    val path = appDir.absolutePath
                    val markerIndex = path.indexOf("/Android/data/")
                    if (markerIndex > 0) {
                        val root = File(path.substring(0, markerIndex))
                        if (root.exists() && root.isDirectory) {
                            roots.putIfAbsent(root.canonicalPath, root)
                        }
                    }
                }
            }
        }
        return roots.values.toList()
    }

    internal fun stableNegativeId(path: String): Long {
        // 64-bit FNV-1a hash forced strictly negative so it never collides with positive MediaStore IDs.
        var hash = -3750763034362895579L // 0xcbf29ce484222325
        for (i in path.indices) {
            hash = hash xor path[i].code.toLong()
            hash *= 1099511628211L
        }
        return if (hash >= 0L) -(hash + 1L) else hash
    }
}
