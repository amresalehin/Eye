package com.amresalehin.emregallery.files.explorer

import android.database.sqlite.SQLiteOpenHelper
import com.amresalehin.emregallery.files.explorer.FileExplorerSqlHelpers.toFileEntry

/**
 * DAO for the persistent full-storage FTS4 content index (`file_content_meta` + `file_content_fts`):
 * pending-file discovery, batched content upserts, stale pruning, stats, FTS4 match, and streaming scans.
 */
class FileContentIndexDao internal constructor(
    private val dbProvider: SQLiteOpenHelper,
    private val schema: FileExplorerSchema
) {

    /**
     * Returns the next batch of unindexed or modified content-searchable files across the
     * ENTIRE storage root (no global cap — callers loop until this returns empty).
     */
    fun queryPendingContentIndexFiles(
        rootPath: String,
        searchableExtensions: Set<String>,
        maxFileSizeBytes: Long,
        batchSize: Int = 64
    ): List<FileEntry> {
        if (searchableExtensions.isEmpty() || batchSize <= 0) return emptyList()
        val db = dbProvider.readableDatabase
        val args = ArrayList<String>(searchableExtensions.size + 3).apply {
            add(rootPath)
            add(maxFileSizeBytes.toString())
        }
        val extPlaceholders = StringBuilder()
        searchableExtensions.forEachIndexed { idx, ext ->
            if (idx > 0) extPlaceholders.append(',')
            extPlaceholders.append('?')
            args.add(ext)
        }
        val sql = """
            SELECT f.path, f.name, f.is_directory, f.size_bytes, f.last_modified_millis,
                   f.extension, f.mime_type, f.is_hidden, f.category
            FROM indexed_files f
            LEFT JOIN file_content_meta cm ON cm.path = f.path
            WHERE f.root_path = ?
              AND f.is_directory = 0
              AND f.size_bytes > 0
              AND f.size_bytes <= ?
              AND f.extension IN ($extPlaceholders)
              AND (cm.path IS NULL OR cm.last_modified_millis != f.last_modified_millis OR cm.size_bytes != f.size_bytes)
            ORDER BY f.last_modified_millis DESC
            LIMIT $batchSize
        """.trimIndent()
        return runCatching {
            db.rawQuery(sql, args.toTypedArray()).use { cursor ->
                val list = ArrayList<FileEntry>(cursor.count.coerceAtLeast(0))
                while (cursor.moveToNext()) {
                    list.add(cursor.toFileEntry())
                }
                list
            }
        }.getOrDefault(emptyList())
    }

    /**
     * Upserts a batch of extracted file contents into `file_content_meta` + `file_content_fts`
     * in a single fast WAL transaction. Empty bodies are still recorded in `file_content_meta`
     * so unchanged binary/image-only files are never re-read on future syncs.
     */
    fun upsertIndexedContents(rootPath: String, items: List<IndexedContentEntry>) {
        if (items.isEmpty()) return
        val db = dbProvider.writableDatabase
        val hasFts = schema.hasContentFtsTable(db)
        val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
            val lookupStmt = db.compileStatement("SELECT rowid FROM file_content_meta WHERE path = ?")
            val deleteFtsStmt = if (hasFts) {
                db.compileStatement("DELETE FROM file_content_fts WHERE rowid = ?")
            } else null
            val upsertMetaStmt = db.compileStatement(
                """
                INSERT OR REPLACE INTO file_content_meta(path, root_path, last_modified_millis, size_bytes, indexed_at_millis)
                VALUES (?, ?, ?, ?, ?)
                """.trimIndent()
            )
            val insertFtsStmt = if (hasFts) {
                db.compileStatement("INSERT INTO file_content_fts(rowid, body) VALUES (?, ?)")
            } else null
            try {
                for (item in items) {
                    if (deleteFtsStmt != null) {
                        val existingRowId = runCatching {
                            lookupStmt.clearBindings()
                            lookupStmt.bindString(1, item.path)
                            lookupStmt.simpleQueryForLong()
                        }.getOrNull()
                        if (existingRowId != null) {
                            deleteFtsStmt.clearBindings()
                            deleteFtsStmt.bindLong(1, existingRowId)
                            deleteFtsStmt.executeUpdateDelete()
                        }
                    }
                    upsertMetaStmt.clearBindings()
                    upsertMetaStmt.bindString(1, item.path)
                    upsertMetaStmt.bindString(2, rootPath)
                    upsertMetaStmt.bindLong(3, item.lastModifiedMillis)
                    upsertMetaStmt.bindLong(4, item.sizeBytes)
                    upsertMetaStmt.bindLong(5, now)
                    val newRowId = upsertMetaStmt.executeInsert()

                    if (insertFtsStmt != null && newRowId > 0L && item.body.isNotBlank()) {
                        insertFtsStmt.clearBindings()
                        insertFtsStmt.bindLong(1, newRowId)
                        insertFtsStmt.bindString(2, item.body)
                        insertFtsStmt.executeInsert()
                    }
                }
            } finally {
                lookupStmt.close()
                deleteFtsStmt?.close()
                upsertMetaStmt.close()
                insertFtsStmt?.close()
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /**
     * Removes content-index rows for files that have been deleted from `indexed_files`.
     */
    fun pruneStaleContentIndex(rootPath: String) {
        val db = dbProvider.writableDatabase
        val hasFts = schema.hasContentFtsTable(db)
        db.beginTransaction()
        try {
            if (hasFts) {
                db.execSQL(
                    """
                    DELETE FROM file_content_fts
                    WHERE rowid IN (
                        SELECT cm.rowid FROM file_content_meta cm
                        LEFT JOIN indexed_files f ON f.path = cm.path
                        WHERE cm.root_path = ? AND f.path IS NULL
                    )
                    """.trimIndent(),
                    arrayOf(rootPath)
                )
            }
            db.execSQL(
                """
                DELETE FROM file_content_meta
                WHERE root_path = ?
                  AND NOT EXISTS (SELECT 1 FROM indexed_files f WHERE f.path = file_content_meta.path)
                """.trimIndent(),
                arrayOf(rootPath)
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun getContentIndexStats(
        rootPath: String,
        searchableExtensions: Set<String>,
        maxFileSizeBytes: Long
    ): ContentIndexStats {
        if (searchableExtensions.isEmpty()) return ContentIndexStats(0, 0)
        val db = dbProvider.readableDatabase
        val args = ArrayList<String>(searchableExtensions.size + 2).apply {
            add(rootPath)
            add(maxFileSizeBytes.toString())
        }
        val extPlaceholders = StringBuilder()
        searchableExtensions.forEachIndexed { idx, ext ->
            if (idx > 0) extPlaceholders.append(',')
            extPlaceholders.append('?')
            args.add(ext)
        }
        val sql = """
            SELECT COUNT(*),
                   SUM(CASE WHEN cm.path IS NOT NULL AND cm.last_modified_millis = f.last_modified_millis AND cm.size_bytes = f.size_bytes THEN 1 ELSE 0 END)
            FROM indexed_files f
            LEFT JOIN file_content_meta cm ON cm.path = f.path
            WHERE f.root_path = ?
              AND f.is_directory = 0
              AND f.size_bytes > 0
              AND f.size_bytes <= ?
              AND f.extension IN ($extPlaceholders)
        """.trimIndent()
        return runCatching {
            db.rawQuery(sql, args.toTypedArray()).use { c ->
                if (c.moveToFirst()) {
                    val total = c.getInt(0)
                    val indexed = if (c.isNull(1)) 0 else c.getInt(1)
                    ContentIndexStats(indexedCount = indexed, totalSearchableCount = total)
                } else {
                    ContentIndexStats(0, 0)
                }
            }
        }.getOrDefault(ContentIndexStats(0, 0))
    }

    /**
     * O(log N) full-storage SQLite FTS4 content search across ALL indexed files on the device
     * (no candidate cap), returning matched [FileEntry] rows with SQLite-generated snippets.
     */
    fun searchIndexedContentsFts(
        rootPath: String,
        scopePath: String,
        includeSubfolders: Boolean,
        hints: FileSearchSqlHints,
        ftsExpression: String,
        largeFileThresholdBytes: Long,
        recentCutoffMillis: Long,
        limit: Int = Int.MAX_VALUE
    ): List<FileContentMatch> {
        val db = dbProvider.readableDatabase
        if (!schema.hasContentFtsTable(db) || ftsExpression.isBlank()) return emptyList()
        val cleanScope = scopePath.trimEnd('/').ifEmpty { "/" }
        val cleanRoot = rootPath.trimEnd('/').ifEmpty { "/" }

        val where = StringBuilder("cf.body MATCH ? AND f.root_path = ? AND f.is_directory = 0")
        val args = ArrayList<String>(16).apply {
            add(ftsExpression)
            add(rootPath)
        }
        FileExplorerSqlHelpers.appendContentStructuralWhere(
            where = where,
            args = args,
            cleanRoot = cleanRoot,
            cleanScope = cleanScope,
            includeSubfolders = includeSubfolders,
            hints = hints,
            largeFileThresholdBytes = largeFileThresholdBytes,
            recentCutoffMillis = recentCutoffMillis
        )

        val limitClause = if (limit > 0 && limit < Int.MAX_VALUE) " LIMIT $limit" else ""
        val sql = """
            SELECT f.path, f.name, f.is_directory, f.size_bytes, f.last_modified_millis,
                   f.extension, f.mime_type, f.is_hidden, f.category,
                   snippet(file_content_fts, '', '', '…', 0, -18)
            FROM file_content_fts cf
            INNER JOIN file_content_meta cm ON cm.rowid = cf.rowid
            INNER JOIN indexed_files f ON f.path = cm.path
            WHERE $where
            ORDER BY f.last_modified_millis DESC$limitClause
        """.trimIndent()

        return runCatching {
            db.rawQuery(sql, args.toTypedArray()).use { cursor ->
                val list = ArrayList<FileContentMatch>(64)
                while (cursor.moveToNext()) {
                    val entry = cursor.toFileEntry()
                    val rawSnippet = FileExplorerSqlHelpers.WHITESPACE_REGEX.replace(cursor.getString(9).orEmpty(), " ").trim()
                    list.add(FileContentMatch(entry = entry, score = 700, snippet = rawSnippet))
                }
                list
            }
        }.getOrDefault(emptyList())
    }

    /**
     * Streaming SQLite content scan for regex, wildcard (`*`, `?`), or complex queries that
     * cannot be expressed directly in FTS4 `MATCH`, still avoiding disk I/O and ZIP/PDF re-parsing.
     */
    fun scanIndexedContentsInDb(
        rootPath: String,
        scopePath: String,
        includeSubfolders: Boolean,
        hints: FileSearchSqlHints,
        compiled: FileExplorerSearchEngine.CompiledFileSearch,
        largeFileThresholdBytes: Long,
        recentCutoffMillis: Long,
        limit: Int = Int.MAX_VALUE,
        isCancelled: () -> Boolean = { false }
    ): List<FileContentMatch> {
        val db = dbProvider.readableDatabase
        if (!schema.hasContentFtsTable(db)) return emptyList()
        val cleanScope = scopePath.trimEnd('/').ifEmpty { "/" }
        val cleanRoot = rootPath.trimEnd('/').ifEmpty { "/" }

        val where = StringBuilder("f.root_path = ? AND f.is_directory = 0")
        val args = ArrayList<String>(16).apply { add(rootPath) }
        FileExplorerSqlHelpers.appendContentStructuralWhere(
            where = where,
            args = args,
            cleanRoot = cleanRoot,
            cleanScope = cleanScope,
            includeSubfolders = includeSubfolders,
            hints = hints,
            largeFileThresholdBytes = largeFileThresholdBytes,
            recentCutoffMillis = recentCutoffMillis
        )

        val sql = """
            SELECT f.path, f.name, f.is_directory, f.size_bytes, f.last_modified_millis,
                   f.extension, f.mime_type, f.is_hidden, f.category, cf.body
            FROM file_content_fts cf
            INNER JOIN file_content_meta cm ON cm.rowid = cf.rowid
            INNER JOIN indexed_files f ON f.path = cm.path
            WHERE $where
            ORDER BY f.last_modified_millis DESC
        """.trimIndent()

        return runCatching {
            db.rawQuery(sql, args.toTypedArray()).use { cursor ->
                val matches = ArrayList<FileContentMatch>(64)
                val hasBoundedLimit = limit > 0 && limit < Int.MAX_VALUE
                var scanned = 0
                while (cursor.moveToNext()) {
                    if ((scanned++ and 63) == 0 && isCancelled()) return emptyList()
                    val body = cursor.getString(9) ?: continue
                    val hit = FileExplorerSearchEngine.matchContentText(body, compiled) ?: continue
                    val entry = cursor.toFileEntry()
                    val snippet = FileContentSearchEngine.buildSnippet(body, hit.matchStart, hit.matchLength)
                    matches.add(FileContentMatch(entry = entry, score = hit.score, snippet = snippet))
                    if (hasBoundedLimit && matches.size >= limit) break
                }
                matches
            }
        }.getOrDefault(emptyList())
    }
}
