package com.amresalehin.emregallery.data

import android.content.Context
import android.net.Uri
import android.os.Environment
import com.amresalehin.emregallery.ui.UiResponsivenessCoordinator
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
 *
 * Runs strictly off the main thread and only when the user enables "Show Hidden Files & Folders".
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
        "lost.dir"
    )

    suspend fun scanHiddenMedia(
        context: Context,
        existingMedia: List<MediaItem>
    ): List<MediaItem> = withContext(UiResponsivenessCoordinator.backgroundIndexingDispatcher) {
        val roots = collectStorageRoots(context)
        if (roots.isEmpty()) return@withContext emptyList()
        scanRoots(roots, existingMedia)
    }

    internal suspend fun scanRoots(
        roots: List<File>,
        existingMedia: List<MediaItem>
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
        val visitedCanonicalDirs = HashSet<String>(256)
        var dirsScanned = 0

        data class DirNode(
            val dir: File,
            val relativePath: String,
            val insideHiddenTree: Boolean,
            val depth: Int
        )

        for (root in roots) {
            if (!root.exists() || !root.isDirectory || !root.canRead()) continue
            val stack = ArrayDeque<DirNode>()
            stack.addLast(DirNode(root, "", false, 0))

            while (stack.isNotEmpty()) {
                val node = stack.removeLast()
                dirsScanned++
                if (dirsScanned % 128 == 0) {
                    currentCoroutineContext().ensureActive()
                    UiResponsivenessCoordinator.awaitUiIdle()
                }

                val canonical = runCatching { node.dir.canonicalPath }.getOrElse { node.dir.absolutePath }
                if (!visitedCanonicalDirs.add(canonical)) continue

                val children = node.dir.listFiles() ?: continue

                // Check if this directory itself is hidden (contains .nomedia, starts with '.', or is Android/media).
                val hasNoMediaMarker = !node.insideHiddenTree &&
                    children.any { !it.isDirectory && it.name.equals(".nomedia", ignoreCase = true) }
                val dirIsHidden = node.insideHiddenTree || hasNoMediaMarker

                for (child in children) {
                    val childName = child.name
                    if (child.isDirectory) {
                        if (node.depth >= MAX_SCAN_DEPTH) continue
                        val childRel = if (node.relativePath.isEmpty()) childName else "${node.relativePath}/$childName"
                        val childRelLower = childRel.lowercase(Locale.ROOT)
                        val childNameLower = childName.lowercase(Locale.ROOT)
                        // Skip OS-protected app sandbox directories and standard system cache/thumbnail/trash folders.
                        if (childRelLower == "android/data" ||
                            childRelLower == "android/obb" ||
                            childNameLower in IGNORED_DIR_NAMES
                        ) continue

                        val childHidden = dirIsHidden ||
                            childName.startsWith(".") ||
                            childRelLower == "android/media" ||
                            childRelLower.startsWith("android/media/")

                        stack.addLast(DirNode(child, childRel, childHidden, node.depth + 1))
                    } else if (child.isFile) {
                        val isHiddenFile = dirIsHidden || childName.startsWith(".")
                        if (!isHiddenFile) continue
                        // Skip Android MediaStore trash/pending placeholders, thumbnail cache files, and .nomedia markers.
                        if (childName.startsWith(".trashed-", ignoreCase = true)) continue
                        if (childName.startsWith(".pending-", ignoreCase = true)) continue
                        if (childName.startsWith(".thumbdata", ignoreCase = true)) continue
                        if (childName.equals(".nomedia", ignoreCase = true)) continue

                        val sizeBytes = child.length()
                        if (sizeBytes <= 0L) continue

                        val ext = childName.substringAfterLast('.', "").lowercase(Locale.ROOT)
                        val imageMime = IMAGE_MIME_TYPES[ext]
                        val videoMime = if (imageMime == null) VIDEO_MIME_TYPES[ext] else null
                        val mimeType = imageMime ?: videoMime ?: continue

                        val normKey = "${node.relativePath.lowercase(Locale.ROOT)}/${childName.lowercase(Locale.ROOT)}"
                        if (normKey in existingByPathAndName) continue

                        val uriString = Uri.fromFile(child).toString()
                        if (uriString in existingUris) continue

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
                    }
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
