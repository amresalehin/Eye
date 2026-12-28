package com.amresalehin.emregallery.files.explorer

import android.database.sqlite.SQLiteOpenHelper
import com.amresalehin.emregallery.files.explorer.FileExplorerSqlHelpers.toFileEntry

/**
 * DAO for SQLite-pushed filename/path search (`indexed_files_fts` + B-tree range scans),
 * streaming fuzzy/diacritic search, and content-search candidate selection.
 */
class IndexedFileSearchDao internal constructor(
    private val dbProvider: SQLiteOpenHelper,
    private val schema: FileExplorerSchema
) {

    private class ScoredHit(val entry: FileEntry, val score: Int)

    /**
     * High-speed SQLite-pushed search using FTS4 (`indexed_files_fts`) and B-tree index range scans
     * (`path >= ? AND path < ?` or `parent_path = ?`), avoiding full-table JVM deserialization.
     */
    fun searchIndexedFiles(
        rootPath: String,
        scopePath: String,
        includeSubfolders: Boolean,
        hints: FileSearchSqlHints,
        largeFileThresholdBytes: Long,
        recentCutoffMillis: Long,
        useFts: Boolean = true,
        useLikePreFilter: Boolean = false,
        limit: Int = Int.MAX_VALUE,
        skipSqlSort: Boolean = false
    ): List<FileEntry> {
        val db = dbProvider.readableDatabase
        val ftsExpr = if (useFts && hints.canUseFtsFastPath && schema.hasSearchFtsTable(db)) {
            hints.ftsMatchExpression
        } else {
            null
        }
        val cleanScope = scopePath.trimEnd('/').ifEmpty { "/" }
        val cleanRoot = rootPath.trimEnd('/').ifEmpty { "/" }

        val fromClause = if (ftsExpr != null) {
            "indexed_files_fts INNER JOIN indexed_files f ON f.rowid = indexed_files_fts.rowid"
        } else {
            "indexed_files f"
        }

        val where = StringBuilder("f.root_path = ?")
        val args = ArrayList<String>(12).apply { add(rootPath) }

        if (ftsExpr != null) {
            where.append(" AND indexed_files_fts MATCH ?")
            args.add(ftsExpr)
        }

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
        if (hints.foldersOnly) {
            where.append(" AND f.is_directory = 1")
        } else if (hints.filesOnly) {
            where.append(" AND f.is_directory = 0")
        }

        if (hints.extensions.isNotEmpty()) {
            where.append(" AND f.is_directory = 0 AND f.extension IN (")
            hints.extensions.forEachIndexed { idx, ext ->
                if (idx > 0) where.append(',')
                where.append('?')
                args.add(ext)
            }
            where.append(')')
        }

        val cat = hints.category
        if (cat != null && cat != FileCategory.ALL) {
            where.append(" AND f.is_directory = 0")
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
            where.append(" AND f.is_directory = 0 AND f.size_bytes >= ?")
            args.add(hints.minSizeBytes.toString())
        }
        if (hints.maxSizeBytes != null) {
            where.append(" AND f.is_directory = 0 AND f.size_bytes <= ?")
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
            val escaped = FileExplorerSqlHelpers.escapeSqlLike(pathFragment)
            where.append(" AND LOWER(f.path) LIKE ? ESCAPE '\\'")
            args.add("%$escaped%")
        }

        if (ftsExpr == null && useLikePreFilter && hints.likeTokens.isNotEmpty()) {
            for (token in hints.likeTokens) {
                val escaped = FileExplorerSqlHelpers.escapeSqlLike(token)
                where.append(" AND (LOWER(f.name) LIKE ? ESCAPE '\\' OR LOWER(f.parent_path) LIKE ? ESCAPE '\\')")
                args.add("%$escaped%")
                args.add("%$escaped%")
            }
        }

        val hasBoundedLimit = limit > 0 && limit < Int.MAX_VALUE
        val orderClause = if (skipSqlSort && !hasBoundedLimit) {
            ""
        } else {
            " ORDER BY f.is_directory DESC, f.last_modified_millis DESC"
        }
        val limitClause = if (hasBoundedLimit) " LIMIT $limit" else ""
        val sql = """
            SELECT f.path, f.name, f.is_directory, f.size_bytes, f.last_modified_millis,
                   f.extension, f.mime_type, f.is_hidden, f.category
            FROM $fromClause
            WHERE $where$orderClause$limitClause
        """.trimIndent()

        return runCatching {
            db.rawQuery(sql, args.toTypedArray()).use { cursor ->
                val list = ArrayList<FileEntry>(256)
                while (cursor.moveToNext()) {
                    list.add(cursor.toFileEntry())
                }
                list
            }
        }.getOrElse {
            if (ftsExpr != null) {
                // Graceful fallback if FTS4 syntax or table encounters an unexpected issue
                searchIndexedFiles(
                    rootPath = rootPath,
                    scopePath = scopePath,
                    includeSubfolders = includeSubfolders,
                    hints = hints,
                    largeFileThresholdBytes = largeFileThresholdBytes,
                    recentCutoffMillis = recentCutoffMillis,
                    useFts = false,
                    useLikePreFilter = true,
                    limit = limit,
                    skipSqlSort = skipSqlSort
                )
            } else {
                emptyList()
            }
        }
    }

    /**
     * Uncapped, zero-ORDER-BY streaming SQLite scan for typo/diacritic fuzzy fallback across
     * the entire storage root. Evaluates [FileExplorerSearchEngine.scoreRawRow] directly on raw
     * cursor columns and only materializes [FileEntry] objects for rows that actually match.
     */
    fun streamFuzzySearchIndexedFiles(
        rootPath: String,
        scopePath: String,
        includeSubfolders: Boolean,
        compiled: FileExplorerSearchEngine.CompiledFileSearch,
        largeFileThresholdBytes: Long,
        recentCutoffMillis: Long,
        maxResults: Int = Int.MAX_VALUE,
        isCancelled: () -> Boolean = { false }
    ): List<FileEntry> {
        val db = dbProvider.readableDatabase
        val hints = compiled.sqlHints
        val cleanScope = scopePath.trimEnd('/').ifEmpty { "/" }
        val cleanRoot = rootPath.trimEnd('/').ifEmpty { "/" }

        val where = StringBuilder("f.root_path = ?")
        val args = ArrayList<String>(12).apply { add(rootPath) }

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
        if (hints.foldersOnly) {
            where.append(" AND f.is_directory = 1")
        } else if (hints.filesOnly) {
            where.append(" AND f.is_directory = 0")
        }

        if (hints.extensions.isNotEmpty()) {
            where.append(" AND f.is_directory = 0 AND f.extension IN (")
            hints.extensions.forEachIndexed { idx, ext ->
                if (idx > 0) where.append(',')
                where.append('?')
                args.add(ext)
            }
            where.append(')')
        }

        val cat = hints.category
        if (cat != null && cat != FileCategory.ALL) {
            where.append(" AND f.is_directory = 0")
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
            where.append(" AND f.is_directory = 0 AND f.size_bytes >= ?")
            args.add(hints.minSizeBytes.toString())
        }
        if (hints.maxSizeBytes != null) {
            where.append(" AND f.is_directory = 0 AND f.size_bytes <= ?")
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
            val escaped = FileExplorerSqlHelpers.escapeSqlLike(pathFragment)
            where.append(" AND LOWER(f.path) LIKE ? ESCAPE '\\'")
            args.add("%$escaped%")
        }

        val sql = """
            SELECT f.path, f.name, f.is_directory, f.size_bytes, f.last_modified_millis,
                   f.extension, f.mime_type, f.is_hidden, f.category
            FROM indexed_files f
            WHERE $where
        """.trimIndent()

        val scored = ArrayList<ScoredHit>(64)
        var scanned = 0
        runCatching {
            db.rawQuery(sql, args.toTypedArray()).use { cursor ->
                while (cursor.moveToNext()) {
                    if ((scanned++ and 255) == 0 && isCancelled()) return emptyList()
                    val path = cursor.getString(0) ?: continue
                    val name = cursor.getString(1) ?: continue
                    val isDir = cursor.getInt(2) != 0
                    val ext = cursor.getString(5) ?: ""
                    val score = FileExplorerSearchEngine.scoreRawRow(
                        path = path,
                        name = name,
                        isDirectory = isDir,
                        extension = ext,
                        compiled = compiled,
                        cleanScopeRoot = cleanScope
                    )
                    if (score > 0) {
                        scored.add(ScoredHit(cursor.toFileEntry(), score))
                    }
                }
            }
        }
        if (scored.isEmpty()) return emptyList()
        if (compiled.hasTextQuery) {
            scored.sortWith(
                compareByDescending<ScoredHit> { it.score }
                    .thenBy { it.entry.name.length }
                    .thenByDescending { it.entry.isDirectory }
                    .thenByDescending { it.entry.lastModifiedMillis }
            )
        } else {
            scored.sortWith(
                compareByDescending<ScoredHit> { it.entry.isDirectory }
                    .thenByDescending { it.entry.lastModifiedMillis }
            )
        }
        val outLimit = if (maxResults <= 0 || maxResults == Int.MAX_VALUE) scored.size else minOf(maxResults, scored.size)
        val out = ArrayList<FileEntry>(outLimit)
        for (i in 0 until outLimit) {
            out.add(scored[i].entry)
        }
        return out
    }

    /**
     * Fast SQLite candidate query for in-file content search: returns non-directory files
     * matching structural filters and content-searchable extensions within [maxFileSizeBytes],
     * ordered by most recently modified first.
     */
    fun queryContentSearchCandidates(
        rootPath: String,
        scopePath: String,
        includeSubfolders: Boolean,
        hints: FileSearchSqlHints,
        searchableExtensions: Set<String>,
        maxFileSizeBytes: Long,
        largeFileThresholdBytes: Long,
        recentCutoffMillis: Long,
        limit: Int = Int.MAX_VALUE
    ): List<FileEntry> {
        if (hints.foldersOnly || searchableExtensions.isEmpty()) return emptyList()
        val effectiveExts = if (hints.extensions.isNotEmpty()) {
            hints.extensions.intersect(searchableExtensions)
        } else {
            searchableExtensions
        }
        if (effectiveExts.isEmpty()) return emptyList()

        val db = dbProvider.readableDatabase
        val cleanScope = scopePath.trimEnd('/').ifEmpty { "/" }
        val cleanRoot = rootPath.trimEnd('/').ifEmpty { "/" }

        val where = StringBuilder("f.root_path = ? AND f.is_directory = 0 AND f.size_bytes > 0 AND f.size_bytes <= ?")
        val args = ArrayList<String>(effectiveExts.size + 12).apply {
            add(rootPath)
            add(maxFileSizeBytes.toString())
        }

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

        where.append(" AND f.extension IN (")
        effectiveExts.forEachIndexed { idx, ext ->
            if (idx > 0) where.append(',')
            where.append('?')
            args.add(ext)
        }
        where.append(')')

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
            val escaped = FileExplorerSqlHelpers.escapeSqlLike(pathFragment)
            where.append(" AND LOWER(f.path) LIKE ? ESCAPE '\\'")
            args.add("%$escaped%")
        }

        val limitClause = if (limit > 0 && limit < Int.MAX_VALUE) " LIMIT $limit" else ""
        val sql = """
            SELECT f.path, f.name, f.is_directory, f.size_bytes, f.last_modified_millis,
                   f.extension, f.mime_type, f.is_hidden, f.category
            FROM indexed_files f
            WHERE $where
            ORDER BY f.last_modified_millis DESC$limitClause
        """.trimIndent()

        return runCatching {
            db.rawQuery(sql, args.toTypedArray()).use { cursor ->
                val list = ArrayList<FileEntry>(256)
                while (cursor.moveToNext()) {
                    list.add(cursor.toFileEntry())
                }
                list
            }
        }.getOrDefault(emptyList())
    }
}
