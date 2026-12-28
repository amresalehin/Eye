package com.amresalehin.emregallery.files.explorer

import android.database.Cursor

/**
 * Shared internal SQL/cursor helpers used across the File Explorer DAOs.
 */
internal object FileExplorerSqlHelpers {

    val WHITESPACE_REGEX = Regex("\\s+")

    fun parentDirOf(path: String, fallback: String): String {
        val idx = path.lastIndexOf('/')
        return if (idx > 0) path.substring(0, idx) else fallback
    }

    fun Cursor.toFileEntry(): FileEntry {
        val catName = getString(8)
        val category = FileCategory.entries.firstOrNull { it.name == catName } ?: FileCategory.ALL
        return FileEntry(
            path = getString(0),
            name = getString(1),
            isDirectory = getInt(2) != 0,
            sizeBytes = getLong(3),
            lastModifiedMillis = getLong(4),
            extension = getString(5),
            mimeType = getString(6),
            childCount = -1,
            isHidden = getInt(7) != 0,
            canRead = true,
            canWrite = true,
            category = category
        )
    }

    fun escapeSqlLike(value: String): String {
        val sb = StringBuilder(value.length + 4)
        for (ch in value) {
            when (ch) {
                '\\', '%', '_' -> sb.append('\\').append(ch)
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    fun appendContentStructuralWhere(
        where: StringBuilder,
        args: ArrayList<String>,
        cleanRoot: String,
        cleanScope: String,
        includeSubfolders: Boolean,
        hints: FileSearchSqlHints,
        largeFileThresholdBytes: Long,
        recentCutoffMillis: Long
    ) {
        if (!includeSubfolders) {
            where.append(" AND f.parent_path = ?")
            args.add(cleanScope)
        } else if (cleanScope != cleanRoot) {
            where.append(" AND f.path >= ? AND f.path < ?")
            args.add("$cleanScope/")
            args.add("${cleanScope}0")
        }
        if (!hints.showHidden) {
            where.append(" AND f.is_hidden = 0")
        }
        if (hints.extensions.isNotEmpty()) {
            where.append(" AND f.extension IN (")
            hints.extensions.forEachIndexed { idx, ext ->
                if (idx > 0) where.append(',')
                where.append('?')
                args.add(ext)
            }
            where.append(')')
        }
        val cat = hints.category
        if (cat != null && cat != FileCategory.ALL) {
            when (cat) {
                FileCategory.LARGE_FILES -> {
                    where.append(" AND f.size_bytes >= ?")
                    args.add(largeFileThresholdBytes.toString())
                }
                FileCategory.RECENT -> {
                    where.append(" AND f.last_modified_millis >= ?")
                    args.add(recentCutoffMillis.toString())
                }
                else -> {
                    where.append(" AND f.category = ?")
                    args.add(cat.name)
                }
            }
        }
        if (hints.minSizeBytes != null) {
            where.append(" AND f.size_bytes >= ?")
            args.add(hints.minSizeBytes.toString())
        }
        if (hints.maxSizeBytes != null) {
            where.append(" AND f.size_bytes <= ?")
            args.add(hints.maxSizeBytes.toString())
        }
        if (hints.modifiedAfterMillis != null) {
            where.append(" AND f.last_modified_millis >= ?")
            args.add(hints.modifiedAfterMillis.toString())
        }
        if (hints.modifiedBeforeMillis != null) {
            where.append(" AND f.last_modified_millis <= ?")
            args.add(hints.modifiedBeforeMillis.toString())
        }
        for (pathFragment in hints.pathContains) {
            val escaped = escapeSqlLike(pathFragment)
            where.append(" AND LOWER(f.path) LIKE ? ESCAPE '\\'")
            args.add("%$escaped%")
        }
    }
}
