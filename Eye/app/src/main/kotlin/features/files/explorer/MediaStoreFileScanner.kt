package com.amresalehin.emregallery.files.explorer

import android.content.Context
import android.os.Build
import android.provider.MediaStore
import kotlinx.coroutines.ensureActive
import java.util.Locale
import kotlin.coroutines.coroutineContext

/**
 * Zero-FUSE MediaStore.Files queries (full bulk scans, API 30+ incremental generation deltas,
 * and live path sets) used to seed and update the persistent SQLite file index.
 */
internal object MediaStoreFileScanner {

    internal fun currentMediaStoreVersion(context: Context): String {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.getVersion(context, MediaStore.VOLUME_EXTERNAL)
            } else {
                @Suppress("DEPRECATION")
                MediaStore.getVersion(context)
            }
        }.getOrNull().orEmpty()
    }

    internal fun currentMediaStoreGeneration(context: Context): Long {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return -1L
        return runCatching {
            MediaStore.getGeneration(context, MediaStore.VOLUME_EXTERNAL)
        }.getOrDefault(-1L)
    }

    /**
     * Single zero-FUSE MediaStore.Files query returning all non-directory files under `rootPath`.
     * Excludes directories in SQL via `format != 12289` (MtpConstants.FORMAT_ASSOCIATION) so it
     * never touches `File.isDirectory` or FUSE.
     */
    internal suspend fun queryAllFilesFromMediaStore(
        context: Context,
        rootPath: String
    ): List<FileEntry>? {
        val files = queryMediaStoreRows(
            context = context,
            rootPath = rootPath,
            extraSelection = null,
            extraArgs = emptyArray()
        ) ?: return null
        if (files.isEmpty()) return files

        // Synthesize unique ancestor directory rows from file paths (pure string parsing, zero FUSE calls)
        // so browsing any folder immediately has its subfolders ready in SQLite on first launch.
        val cleanRoot = rootPath.trimEnd('/')
        val dirLatestMod = HashMap<String, Long>(512)
        for (entry in files) {
            var cur = entry.path
            while (true) {
                val slash = cur.lastIndexOf('/')
                if (slash <= cleanRoot.length) break
                val parent = cur.substring(0, slash)
                val prev = dirLatestMod[parent]
                if (prev == null || entry.lastModifiedMillis > prev) {
                    dirLatestMod[parent] = entry.lastModifiedMillis
                }
                cur = parent
            }
        }
        if (dirLatestMod.isEmpty()) return files
        val combined = ArrayList<FileEntry>(files.size + dirLatestMod.size)
        combined.addAll(files)
        for ((dirPath, modMillis) in dirLatestMod) {
            val name = dirPath.substringAfterLast('/')
            if (name.isBlank()) continue
            val isHidden = name.startsWith(".") || dirPath.contains("/.")
            combined.add(
                FileEntry(
                    path = dirPath,
                    name = name,
                    isDirectory = true,
                    sizeBytes = 0L,
                    lastModifiedMillis = modMillis,
                    extension = "",
                    mimeType = "inode/directory",
                    childCount = -1,
                    isHidden = isHidden,
                    canRead = true,
                    canWrite = true,
                    category = FileCategory.ALL
                )
            )
        }
        return combined
    }

    internal suspend fun queryMediaStoreDelta(
        context: Context,
        rootPath: String,
        sinceGeneration: Long
    ): List<FileEntry>? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return queryMediaStoreRows(
            context = context,
            rootPath = rootPath,
            extraSelection = "${MediaStore.MediaColumns.GENERATION_MODIFIED} > ?",
            extraArgs = arrayOf(sinceGeneration.toString())
        )
    }

    internal suspend fun queryAllMediaStorePaths(
        context: Context,
        rootPath: String
    ): HashSet<String>? {
        return runCatching {
            val cleanRoot = rootPath.trimEnd('/')
            val uri = MediaStore.Files.getContentUri("external")
            val projection = arrayOf(MediaStore.Files.FileColumns.DATA)
            val selection = "${MediaStore.Files.FileColumns.DATA} LIKE ? AND format != $FileExplorerConstants.MTP_FORMAT_ASSOCIATION"
            val args = arrayOf("$cleanRoot/%")
            context.contentResolver.query(uri, projection, selection, args, null)?.use { cursor ->
                val dataIdx = cursor.getColumnIndex(MediaStore.Files.FileColumns.DATA)
                if (dataIdx < 0) return null
                val paths = HashSet<String>((cursor.count.coerceAtLeast(16) * 4) / 3 + 1)
                var row = 0
                while (cursor.moveToNext()) {
                    if ((row++ and 511) == 0) coroutineContext.ensureActive()
                    val p = cursor.getString(dataIdx) ?: continue
                    if (p.contains("/Android/data/") || p.contains("/Android/obb/")) continue
                    paths.add(p)
                }
                paths
            }
        }.getOrNull()
    }

    private suspend fun queryMediaStoreRows(
        context: Context,
        rootPath: String,
        extraSelection: String?,
        extraArgs: Array<String>
    ): List<FileEntry>? {
        return runCatching {
            val cleanRoot = rootPath.trimEnd('/')
            val uri = MediaStore.Files.getContentUri("external")
            val projection = arrayOf(
                MediaStore.Files.FileColumns.DATA,
                MediaStore.Files.FileColumns.DISPLAY_NAME,
                MediaStore.Files.FileColumns.SIZE,
                MediaStore.Files.FileColumns.DATE_MODIFIED,
                MediaStore.Files.FileColumns.MIME_TYPE
            )
            val selection = StringBuilder(
                "${MediaStore.Files.FileColumns.DATA} LIKE ? AND format != $FileExplorerConstants.MTP_FORMAT_ASSOCIATION AND ${MediaStore.Files.FileColumns.SIZE} >= 0"
            )
            val args = ArrayList<String>(1 + extraArgs.size).apply {
                add("$cleanRoot/%")
                addAll(extraArgs)
            }
            if (!extraSelection.isNullOrBlank()) {
                selection.append(" AND (").append(extraSelection).append(")")
            }
            context.contentResolver.query(uri, projection, selection.toString(), args.toTypedArray(), null)?.use { cursor ->
                val dataIdx = cursor.getColumnIndex(MediaStore.Files.FileColumns.DATA)
                val nameIdx = cursor.getColumnIndex(MediaStore.Files.FileColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(MediaStore.Files.FileColumns.SIZE)
                val modIdx = cursor.getColumnIndex(MediaStore.Files.FileColumns.DATE_MODIFIED)
                val mimeIdx = cursor.getColumnIndex(MediaStore.Files.FileColumns.MIME_TYPE)
                if (dataIdx < 0) return null
                val results = ArrayList<FileEntry>(cursor.count.coerceAtLeast(64))
                var rowCount = 0
                while (cursor.moveToNext()) {
                    if ((rowCount++ and 255) == 0) coroutineContext.ensureActive()
                    val filePath = cursor.getString(dataIdx) ?: continue
                    if (filePath.contains("/Android/data/") || filePath.contains("/Android/obb/")) continue
                    val slashIdx = filePath.lastIndexOf('/')
                    val fallbackName = if (slashIdx >= 0 && slashIdx + 1 < filePath.length) {
                        filePath.substring(slashIdx + 1)
                    } else {
                        filePath
                    }
                    val name = (if (nameIdx >= 0) cursor.getString(nameIdx) else null)
                        ?.takeIf { it.isNotBlank() }
                        ?: fallbackName
                    if (name.isBlank()) continue
                    val isHidden = name.startsWith(".") || filePath.contains("/.")
                    val dotIdx = name.lastIndexOf('.')
                    val ext = if (dotIdx > 0 && dotIdx + 1 < name.length) {
                        name.substring(dotIdx + 1).lowercase(Locale.ROOT)
                    } else {
                        ""
                    }
                    val size = if (sizeIdx >= 0) cursor.getLong(sizeIdx).coerceAtLeast(0L) else 0L
                    val modMillis = if (modIdx >= 0) cursor.getLong(modIdx) * 1000L else 0L
                    val mime = (if (mimeIdx >= 0) cursor.getString(mimeIdx) else null)
                        ?.takeIf { it.isNotBlank() }
                        ?: FileMetadataCatalog.resolveMimeType(ext)
                    val classified = FileMetadataCatalog.classifyCategory(ext)
                    results.add(
                        FileEntry(
                            path = filePath,
                            name = name,
                            isDirectory = false,
                            sizeBytes = size,
                            lastModifiedMillis = modMillis,
                            extension = ext,
                            mimeType = mime,
                            childCount = -1,
                            isHidden = isHidden,
                            canRead = true,
                            canWrite = true,
                            category = classified
                        )
                    )
                }
                results
            }
        }.getOrNull()
    }
}
