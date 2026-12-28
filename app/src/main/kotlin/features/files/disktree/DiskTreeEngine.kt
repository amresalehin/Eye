package com.amresalehin.emre.files.disktree

import android.content.Context
import com.amresalehin.emre.files.explorer.FileOperationResult
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * High-speed WizTree-inspired disk space analyzer facade.
 *
 * Delegates scanning, bottom-up snapshot assembly, filtering/CSV export, and squarified treemap
 * layout to focused internal modules while preserving 100% API compatibility for callers.
 */
object DiskTreeEngine {

    private val snapshotCache = ConcurrentHashMap<String, DiskTreeSnapshot>()

    fun getCachedSnapshot(rootPath: String, showHidden: Boolean): DiskTreeSnapshot? =
        snapshotCache[DiskTreePathUtils.cacheKey(rootPath, showHidden)]

    fun invalidateCache(rootPath: String? = null) {
        if (rootPath == null) {
            snapshotCache.clear()
        } else {
            val normalized = DiskTreePathUtils.normalizePath(rootPath)
            snapshotCache.keys.removeIf { it.startsWith("$normalized|") }
        }
    }

    /**
     * Instant warm-start from `FileExplorerDatabase` (`indexed_files` table).
     * Returns null if the root has not been indexed yet.
     */
    fun buildFromDatabaseIndex(
        context: Context,
        rootPath: String,
        showHidden: Boolean
    ): DiskTreeSnapshot? = DiskTreeScanner.buildFromDatabaseIndex(context, rootPath, showHidden)

    /**
     * Live high-speed parallel work-stealing filesystem scan using `Os.lstat()`.
     */
    suspend fun scanLive(
        rootPath: String,
        showHidden: Boolean = true,
        useCache: Boolean = false,
        onProgress: ((DiskTreeScanProgress) -> Unit)? = null
    ): DiskTreeSnapshot {
        val normalizedRoot = DiskTreePathUtils.normalizePath(rootPath)
        val key = DiskTreePathUtils.cacheKey(normalizedRoot, showHidden)
        if (useCache) {
            snapshotCache[key]?.let { return it }
        }
        val snapshot = DiskTreeScanner.scanLive(
            rootPath = normalizedRoot,
            showHidden = showHidden,
            onProgress = onProgress
        )
        if (File(normalizedRoot).let { it.exists() && it.isDirectory }) {
            snapshotCache[key] = snapshot
        }
        return snapshot
    }

    /**
     * Immediately removes deleted paths from an in-memory [DiskTreeSnapshot] and updates
     * totals without requiring a full filesystem rescan.
     */
    fun removePathsFromSnapshot(
        snapshot: DiskTreeSnapshot,
        removedPaths: Set<String>
    ): DiskTreeSnapshot {
        if (removedPaths.isEmpty()) return snapshot
        val updated = DiskTreeSnapshotAssembler.removePathsFromSnapshot(snapshot, removedPaths)
        invalidateCache(snapshot.rootPath)
        return updated
    }

    /**
     * Sorts a list of [DiskTreeNode] items by the chosen [DiskTreeSortField].
     */
    fun sortNodes(
        nodes: List<DiskTreeNode>,
        field: DiskTreeSortField,
        ascending: Boolean
    ): List<DiskTreeNode> = DiskTreeQueryAndExport.sortNodes(nodes, field, ascending)

    /**
     * WizTree-style File View filter supporting plain substring, wildcards, regex, extension,
     * minimum size, duplicates-only, and folder scope.
     */
    fun filterFiles(
        snapshot: DiskTreeSnapshot,
        query: String = "",
        useRegex: Boolean = false,
        extensionFilter: String? = null,
        minSizeBytes: Long = 0L,
        duplicatesOnly: Boolean = false,
        scopePath: String? = null
    ): List<DiskTreeNode> = DiskTreeQueryAndExport.filterFiles(
        snapshot = snapshot,
        query = query,
        useRegex = useRegex,
        extensionFilter = extensionFilter,
        minSizeBytes = minSizeBytes,
        duplicatesOnly = duplicatesOnly,
        scopePath = scopePath
    )

    internal fun wildcardToRegex(pattern: String): Regex =
        DiskTreeQueryAndExport.wildcardToRegex(pattern)

    /**
     * Bruls-Huizing-van Wijk Squarified Treemap layout algorithm.
     */
    fun computeSquarifiedTreemap(
        nodes: List<DiskTreeNode>,
        width: Float,
        height: Float,
        maxBlocks: Int = 64
    ): List<TreemapRect> = DiskTreeTreemapLayout.computeSquarifiedTreemap(
        nodes = nodes,
        width = width,
        height = height,
        maxBlocks = maxBlocks
    )

    /**
     * Recursive WizTree-style nested squarified treemap.
     */
    fun computeNestedSquarifiedTreemap(
        nodes: List<DiskTreeNode>,
        width: Float,
        height: Float,
        maxDepth: Int = 3,
        headerHeightPx: Float = 24f,
        maxBlocksPerLevel: Int = 36,
        minSubdivideWidthPx: Float = 64f,
        minSubdivideHeightPx: Float = 52f,
        syntheticPaths: Set<String> = emptySet()
    ): List<TreemapRect> = DiskTreeTreemapLayout.computeNestedSquarifiedTreemap(
        nodes = nodes,
        width = width,
        height = height,
        maxDepth = maxDepth,
        headerHeightPx = headerHeightPx,
        maxBlocksPerLevel = maxBlocksPerLevel,
        minSubdivideWidthPx = minSubdivideWidthPx,
        minSubdivideHeightPx = minSubdivideHeightPx,
        syntheticPaths = syntheticPaths
    )

    /**
     * Exports a WizTree-compatible CSV report.
     */
    fun exportToCsv(
        snapshot: DiskTreeSnapshot,
        destinationDir: File,
        scopeNode: DiskTreeNode = snapshot.rootNode
    ): FileOperationResult = DiskTreeQueryAndExport.exportToCsv(snapshot, destinationDir, scopeNode)

    /**
     * Returns breadcrumb chain from [snapshot.rootNode] down to [targetPath].
     */
    fun breadcrumbsFor(snapshot: DiskTreeSnapshot, targetPath: String): List<DiskTreeNode> =
        DiskTreeQueryAndExport.breadcrumbsFor(snapshot, targetPath)
}
