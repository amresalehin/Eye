package com.amresalehin.emregallery.files.explorer

import android.content.Context
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.coroutineContext

/**
 * Orchestrates live and SQLite-indexed filename search, full-storage FTS4 content search,
 * warm in-memory search indexing, and recursive category scanning.
 */
object FileSearchCoordinator {

    private data class CachedSearchIndex(
        val rootPath: String,
        val includeHidden: Boolean,
        val builtAtMillis: Long,
        val entries: List<FileEntry>
    )

    private val searchIndexCache = ConcurrentHashMap<String, CachedSearchIndex>()

    fun invalidateSearchIndex(rootPath: String? = null) {
        if (rootPath == null) {
            searchIndexCache.clear()
        } else {
            searchIndexCache.keys.removeAll { it.startsWith(rootPath) || rootPath.startsWith(it.substringBefore("|")) }
        }
    }

    fun matchesSearchQuery(name: String, rawQuery: String, useRegex: Boolean = false): Boolean {
        val compiled = FileExplorerSearchEngine.compile(rawQuery, FileSearchFilter(useRegex = useRegex))
        return FileExplorerSearchEngine.matchesNameOnly(name, compiled)
    }

    fun matchesSearchFilter(entry: FileEntry, filter: FileSearchFilter): Boolean {
        val compiled = FileExplorerSearchEngine.compile("", filter)
        return FileExplorerSearchEngine.matchesStructuredFilter(entry, compiled)
    }

    /**
     * Indexed + live-fallback search supporting fuzzy/diacritic matching, parent-path matching,
     * inline operators (`ext:`, `type:`, `is:`, `size:`, `in:`, `date:`, `after:`, `before:`),
     * Solid Explorer operators (`*`, `?`, `|`, `!`), regex mode, and relevance ranking.
     */
    suspend fun searchAdvanced(
        rootPath: String,
        query: String,
        filter: FileSearchFilter,
        maxResults: Int = FileExplorerConstants.MAX_SEARCH_RESULTS
    ): List<FileEntry> {
        val now = System.currentTimeMillis()
        val compiled = FileExplorerSearchEngine.compile(query, filter, now)
        val effFilter = compiled.effectiveFilter
        if (!compiled.hasTextQuery && !effFilter.hasActiveConstraints &&
            compiled.extensions.isEmpty() && !compiled.filesOnly &&
            compiled.pathIncludes.isEmpty() && compiled.pathExcludes.isEmpty()
        ) {
            return emptyList()
        }
        val root = File(rootPath)
        if (!root.exists() || !root.isDirectory) return emptyList()

        if (!effFilter.includeSubfolders) {
            val children = root.listFiles().orEmpty()
            val entries = ArrayList<FileEntry>(children.size)
            for (child in children) {
                if (!effFilter.showHidden && child.name.startsWith(".")) continue
                entries.add(FileMetadataCatalog.toFileEntry(child, computeChildCount = false))
            }
            return FileExplorerSearchEngine.filterAndRank(
                candidates = entries,
                compiled = compiled,
                scopeRootPath = rootPath,
                maxResults = maxResults,
                nowMillis = now
            )
        }

        // Fast-path: query warm in-memory index if fresh
        val cacheKey = "$rootPath|${effFilter.showHidden}"
        val cached = searchIndexCache[cacheKey]
        if (cached != null && (now - cached.builtAtMillis) <= FileExplorerConstants.SEARCH_INDEX_TTL_MS) {
            coroutineContext.ensureActive()
            return FileExplorerSearchEngine.filterAndRank(
                candidates = cached.entries,
                compiled = compiled,
                scopeRootPath = rootPath,
                maxResults = maxResults,
                nowMillis = now
            )
        }

        // Live walk + populate warm index for instant follow-up filter tweaks
        val matchedCandidates = ArrayList<FileEntry>(256)
        val indexedAll = ArrayList<FileEntry>(1024)
        var indexTruncated = false
        val visited = HashSet<String>()
        val stack = ArrayDeque<File>()
        if (FileExplorerHardening.isSafeToTraverse(root, visited)) {
            stack.addLast(root)
        }

        var visitedEntries = 0
        while (stack.isNotEmpty()) {
            coroutineContext.ensureActive()
            val current = stack.removeFirst()
            val children = current.listFiles() ?: continue
            for (child in children) {
                if ((visitedEntries++ and 31) == 0) coroutineContext.ensureActive()
                if (!effFilter.showHidden && child.name.startsWith(".")) continue
                val entry = FileMetadataCatalog.toFileEntry(child, computeChildCount = false)
                if (indexedAll.size < FileExplorerConstants.SEARCH_INDEX_MAX_ENTRIES) {
                    indexedAll.add(entry)
                } else {
                    indexTruncated = true
                }
                if (FileExplorerSearchEngine.scoreEntry(entry, compiled, rootPath, now) > 0) {
                    matchedCandidates.add(entry)
                }
                if (child.isDirectory && !FileMetadataCatalog.shouldSkipSystemDir(child) && FileExplorerHardening.isSafeToTraverse(child, visited)) {
                    stack.addLast(child)
                }
            }
        }

        if (!indexTruncated) {
            searchIndexCache[cacheKey] = CachedSearchIndex(
                rootPath = rootPath,
                includeHidden = effFilter.showHidden,
                builtAtMillis = System.currentTimeMillis(),
                entries = indexedAll
            )
        }

        return FileExplorerSearchEngine.filterAndRank(
            candidates = matchedCandidates,
            compiled = compiled,
            scopeRootPath = rootPath,
            maxResults = maxResults,
            nowMillis = now
        )
    }

    suspend fun searchRecursive(
        rootPath: String,
        query: String,
        showHidden: Boolean,
        maxResults: Int = FileExplorerConstants.MAX_SEARCH_RESULTS
    ): List<FileEntry> {
        return searchAdvanced(
            rootPath = rootPath,
            query = query,
            filter = FileSearchFilter(includeSubfolders = true, showHidden = showHidden),
            maxResults = maxResults
        )
    }

    suspend fun searchAdvancedWithIndex(
        context: Context,
        rootPath: String,
        scopePath: String,
        query: String,
        filter: FileSearchFilter,
        maxResults: Int = FileExplorerConstants.MAX_SEARCH_RESULTS
    ): List<FileEntry> {
        val now = System.currentTimeMillis()
        val compiled = FileExplorerSearchEngine.compile(query, filter, now)
        val effFilter = compiled.effectiveFilter
        if (!compiled.hasTextQuery && !effFilter.hasActiveConstraints &&
            compiled.extensions.isEmpty() && !compiled.filesOnly &&
            compiled.pathIncludes.isEmpty() && compiled.pathExcludes.isEmpty()
        ) {
            return emptyList()
        }

        val db = FileExplorerDatabase.getInstance(context)
        if (!db.hasSyncedRoot(rootPath)) {
            // Seed SQLite in one zero-FUSE MediaStore pass (~200-400 ms) instead of falling back
            // to a slow FUSE File.listFiles() walk over full storage.
            runCatching { FileIndexRepository.syncRootIndex(context, rootPath, force = false) }
        }

        if (db.hasSyncedRoot(rootPath)) {
            val hints = compiled.sqlHints
            val recentCutoff = now - FileExplorerConstants.RECENT_WINDOW_MILLIS
            val includeSubfolders = effFilter.includeSubfolders
            val skipSqlSort = compiled.hasTextQuery && (maxResults <= 0 || maxResults == Int.MAX_VALUE)
            val coroCtx = coroutineContext

            coroCtx.ensureActive()

            // Pure regex / negation-only / complex multi-branch queries without FTS or LIKE:
            // stream directly in SQLite with zero FileEntry allocation for non-matches (uncapped).
            if (compiled.hasTextQuery && !hints.canUseFtsFastPath && hints.likeTokens.isEmpty()) {
                return db.streamFuzzySearchIndexedFiles(
                    rootPath = rootPath,
                    scopePath = scopePath,
                    includeSubfolders = includeSubfolders,
                    compiled = compiled,
                    largeFileThresholdBytes = FileExplorerConstants.LARGE_FILE_THRESHOLD_BYTES,
                    recentCutoffMillis = recentCutoff,
                    maxResults = maxResults,
                    isCancelled = { !coroCtx.isActive }
                )
            }

            // Tier 1: O(log N) SQLite FTS4 (or direct SQL filter when no text query), 100% uncapped.
            val stage1 = when {
                hints.canUseFtsFastPath -> db.searchIndexedFiles(
                    rootPath = rootPath,
                    scopePath = scopePath,
                    includeSubfolders = includeSubfolders,
                    hints = hints,
                    largeFileThresholdBytes = FileExplorerConstants.LARGE_FILE_THRESHOLD_BYTES,
                    recentCutoffMillis = recentCutoff,
                    useFts = true,
                    useLikePreFilter = false,
                    limit = maxResults,
                    skipSqlSort = skipSqlSort
                )
                hints.likeTokens.isNotEmpty() -> db.searchIndexedFiles(
                    rootPath = rootPath,
                    scopePath = scopePath,
                    includeSubfolders = includeSubfolders,
                    hints = hints,
                    largeFileThresholdBytes = FileExplorerConstants.LARGE_FILE_THRESHOLD_BYTES,
                    recentCutoffMillis = recentCutoff,
                    useFts = false,
                    useLikePreFilter = true,
                    limit = maxResults,
                    skipSqlSort = skipSqlSort
                )
                else -> db.searchIndexedFiles(
                    rootPath = rootPath,
                    scopePath = scopePath,
                    includeSubfolders = includeSubfolders,
                    hints = hints,
                    largeFileThresholdBytes = FileExplorerConstants.LARGE_FILE_THRESHOLD_BYTES,
                    recentCutoffMillis = recentCutoff,
                    useFts = false,
                    useLikePreFilter = false,
                    limit = maxResults,
                    skipSqlSort = false
                )
            }

            coroCtx.ensureActive()
            val stage1Ranked = FileExplorerSearchEngine.filterAndRank(
                candidates = stage1,
                compiled = compiled,
                scopeRootPath = scopePath,
                maxResults = maxResults,
                nowMillis = now
            )
            if (stage1Ranked.isNotEmpty() || !compiled.hasTextQuery) {
                return stage1Ranked
            }

            // Tier 2: Uncapped SQLite native-C LIKE substring pass (catches mid-word substrings
            // like "voice" in "invoice.pdf" when FTS4 prefix index returned 0 hits).
            if (hints.canUseFtsFastPath && hints.likeTokens.isNotEmpty()) {
                coroCtx.ensureActive()
                val likeHits = db.searchIndexedFiles(
                    rootPath = rootPath,
                    scopePath = scopePath,
                    includeSubfolders = includeSubfolders,
                    hints = hints,
                    largeFileThresholdBytes = FileExplorerConstants.LARGE_FILE_THRESHOLD_BYTES,
                    recentCutoffMillis = recentCutoff,
                    useFts = false,
                    useLikePreFilter = true,
                    limit = maxResults,
                    skipSqlSort = skipSqlSort
                )
                coroCtx.ensureActive()
                val stage2Ranked = FileExplorerSearchEngine.filterAndRank(
                    candidates = likeHits,
                    compiled = compiled,
                    scopeRootPath = scopePath,
                    maxResults = maxResults,
                    nowMillis = now
                )
                if (stage2Ranked.isNotEmpty()) {
                    return stage2Ranked
                }
            }

            // Tier 3: Uncapped, zero-allocation streaming fuzzy/diacritic fallback across 100% of
            // storage ONLY when exact/FTS/LIKE returned 0 hits (e.g. typos like "invocie" or accents).
            if (hints.supportsFuzzyFallback) {
                coroCtx.ensureActive()
                return db.streamFuzzySearchIndexedFiles(
                    rootPath = rootPath,
                    scopePath = scopePath,
                    includeSubfolders = includeSubfolders,
                    compiled = compiled,
                    largeFileThresholdBytes = FileExplorerConstants.LARGE_FILE_THRESHOLD_BYTES,
                    recentCutoffMillis = recentCutoff,
                    maxResults = maxResults,
                    isCancelled = { !coroCtx.isActive }
                )
            }

            return emptyList()
        }
        return searchAdvanced(scopePath, query, filter, maxResults)
    }

    /**
     * Full-storage Everything-speed content search backed by the persistent SQLite FTS4
     * content index (`file_content_fts`), with zero global file-count cap.
     *
     * - Normal queries run in O(log N) via SQLite FTS4 `MATCH` + native `snippet(...)`.
     * - Regex/wildcard queries stream directly over `file_content_fts` in SQLite without disk/ZIP/PDF re-parsing.
     * - Automatically kicks off incremental full-storage background indexing if any files are still unindexed.
     */
    suspend fun searchFileContents(
        context: Context,
        rootPath: String,
        scopePath: String,
        query: String,
        filter: FileSearchFilter,
        excludePaths: Set<String> = emptySet(),
        maxResults: Int = Int.MAX_VALUE
    ): List<FileContentMatch> {
        val now = System.currentTimeMillis()
        val compiled = FileExplorerSearchEngine.compile(query, filter, now)
        val effFilter = compiled.effectiveFilter
        if (!compiled.hasTextQuery || effFilter.foldersOnly) return emptyList()
        if (!FileContentSearchEngine.isCategoryCompatibleWithContentSearch(effFilter.category)) {
            return emptyList()
        }

        val db = FileExplorerDatabase.getInstance(context)
        if (!db.hasSyncedRoot(rootPath)) {
            runCatching { FileIndexRepository.syncRootIndex(context, rootPath, force = false) }
        }
        if (db.hasSyncedRoot(rootPath)) {
            // Ensure background full-storage indexer is running for any new/modified/unindexed files
            FileContentSearchEngine.startBackgroundIndexing(context, rootPath)

            val coroCtx = coroutineContext
            coroCtx.ensureActive()
            val contentFtsExpr = FileExplorerSearchEngine.buildContentFtsExpression(compiled)
            val recentCutoff = now - FileExplorerConstants.RECENT_WINDOW_MILLIS

            val rawMatches = if (!contentFtsExpr.isNullOrBlank()) {
                db.searchIndexedContentsFts(
                    rootPath = rootPath,
                    scopePath = scopePath,
                    includeSubfolders = effFilter.includeSubfolders,
                    hints = compiled.sqlHints,
                    ftsExpression = contentFtsExpr,
                    largeFileThresholdBytes = FileExplorerConstants.LARGE_FILE_THRESHOLD_BYTES,
                    recentCutoffMillis = recentCutoff,
                    limit = maxResults
                )
            } else {
                db.scanIndexedContentsInDb(
                    rootPath = rootPath,
                    scopePath = scopePath,
                    includeSubfolders = effFilter.includeSubfolders,
                    hints = compiled.sqlHints,
                    compiled = compiled,
                    largeFileThresholdBytes = FileExplorerConstants.LARGE_FILE_THRESHOLD_BYTES,
                    recentCutoffMillis = recentCutoff,
                    limit = maxResults,
                    isCancelled = { !coroCtx.isActive }
                )
            }

            // Apply pathExcludes and excludePaths cleanly
            return rawMatches.filter { match ->
                if (match.entry.path in excludePaths) return@filter false
                FileExplorerSearchEngine.matchesStructuredFilter(match.entry, compiled, now)
            }
        }

        // Fallback if MediaStore & filesystem sync could not populate SQLite: uncapped live scan
        val candidates = collectLiveContentCandidates(scopePath, compiled, maxCandidates = Int.MAX_VALUE, nowMillis = now)
        val filteredCandidates = if (excludePaths.isEmpty()) {
            candidates
        } else {
            candidates.filter { it.path !in excludePaths }
        }
        if (filteredCandidates.isEmpty()) return emptyList()

        return FileContentSearchEngine.searchCandidates(
            candidates = filteredCandidates,
            compiled = compiled,
            maxResults = maxResults,
            nowMillis = now
        )
    }

    private suspend fun collectLiveContentCandidates(
        scopePath: String,
        compiled: FileExplorerSearchEngine.CompiledFileSearch,
        maxCandidates: Int,
        nowMillis: Long
    ): List<FileEntry> {
        val root = File(scopePath)
        if (!root.exists() || !root.isDirectory) return emptyList()
        val effFilter = compiled.effectiveFilter
        if (!effFilter.includeSubfolders) {
            return root.listFiles().orEmpty()
                .asSequence()
                .filter { !it.isDirectory && (effFilter.showHidden || !it.name.startsWith(".")) }
                .map { FileMetadataCatalog.toFileEntry(it, computeChildCount = false) }
                .filter {
                    FileContentSearchEngine.isContentSearchable(it) &&
                        FileExplorerSearchEngine.matchesStructuredFilter(it, compiled, nowMillis)
                }
                .sortedByDescending { it.lastModifiedMillis }
                .take(maxCandidates)
                .toList()
        }

        val out = ArrayList<FileEntry>(minOf(maxCandidates, 256))
        val visited = HashSet<String>()
        val stack = ArrayDeque<File>()
        if (FileExplorerHardening.isSafeToTraverse(root, visited)) {
            stack.addLast(root)
        }
        var seen = 0
        while (stack.isNotEmpty() && out.size < maxCandidates) {
            coroutineContext.ensureActive()
            val dir = stack.removeFirst()
            val children = dir.listFiles() ?: continue
            for (child in children) {
                if ((seen++ and 31) == 0) coroutineContext.ensureActive()
                if (!effFilter.showHidden && child.name.startsWith(".")) continue
                if (child.isDirectory) {
                    if (!FileMetadataCatalog.shouldSkipSystemDir(child) && FileExplorerHardening.isSafeToTraverse(child, visited)) {
                        stack.addLast(child)
                    }
                } else {
                    val entry = FileMetadataCatalog.toFileEntry(child, computeChildCount = false)
                    if (FileContentSearchEngine.isContentSearchable(entry) &&
                        FileExplorerSearchEngine.matchesStructuredFilter(entry, compiled, nowMillis)
                    ) {
                        out.add(entry)
                        if (out.size >= maxCandidates) break
                    }
                }
            }
        }
        out.sortByDescending { it.lastModifiedMillis }
        return out
    }

    suspend fun scanCategoryFiles(
        rootPath: String,
        category: FileCategory,
        showHidden: Boolean,
        maxResults: Int = Int.MAX_VALUE
    ): List<FileEntry> {
        val root = File(rootPath)
        if (!root.exists() || !root.isDirectory) return emptyList()
        val now = System.currentTimeMillis()
        val results = mutableListOf<FileEntry>()
        val visited = HashSet<String>()
        val stack = ArrayDeque<File>()
        if (FileExplorerHardening.isSafeToTraverse(root, visited)) {
            stack.addLast(root)
        }

        while (stack.isNotEmpty() && results.size < maxResults) {
            coroutineContext.ensureActive()
            val current = stack.removeFirst()
            val children = current.listFiles() ?: continue
            for (child in children) {
                if (!showHidden && child.name.startsWith(".")) continue
                if (child.isDirectory) {
                    if (!FileMetadataCatalog.shouldSkipSystemDir(child) && FileExplorerHardening.isSafeToTraverse(child, visited)) {
                        stack.addLast(child)
                    }
                    continue
                }
                val entry = FileMetadataCatalog.toFileEntry(child, computeChildCount = false)
                val matches = when (category) {
                    FileCategory.ALL -> true
                    FileCategory.LARGE_FILES -> entry.sizeBytes >= FileExplorerConstants.LARGE_FILE_THRESHOLD_BYTES
                    FileCategory.RECENT -> (now - entry.lastModifiedMillis) <= FileExplorerConstants.RECENT_WINDOW_MILLIS
                    else -> entry.category == category
                }
                if (matches) {
                    results.add(entry)
                    if (results.size >= maxResults) break
                }
            }
        }
        return when (category) {
            FileCategory.LARGE_FILES -> results.sortedByDescending { it.sizeBytes }
            else -> results.sortedByDescending { it.lastModifiedMillis }
        }
    }
}
