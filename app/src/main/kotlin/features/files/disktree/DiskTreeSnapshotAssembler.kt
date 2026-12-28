package com.amresalehin.emre.files.disktree

import java.io.File
import java.util.Locale
import kotlin.math.max

/**
 * Bottom-up O(N) snapshot assembly and in-memory path pruning for [DiskTreeEngine].
 */
internal object DiskTreeSnapshotAssembler {

    private class MutableAgg(
        val path: String,
        val parentPath: String,
        val name: String,
        val isDirectory: Boolean,
        val extension: String,
        var sizeBytes: Long,
        var allocatedBytes: Long,
        var fileCount: Int,
        var folderCount: Int,
        var lastModifiedMillis: Long,
        val childAggs: MutableList<MutableAgg> = ArrayList()
    )

    fun assembleSnapshot(
        rootPath: String,
        rawEntries: List<RawDiskTreeEntry>,
        scanDurationMs: Long,
        isFromIndexCache: Boolean,
        skippedSymlinks: Int,
        dedupedHardlinks: Int
    ): DiskTreeSnapshot {
        val childrenByParent = HashMap<String, MutableList<RawDiskTreeEntry>>(max(16, rawEntries.size / 6))
        val dirMeta = HashMap<String, RawDiskTreeEntry>(max(16, rawEntries.size / 10))

        for (entry in rawEntries) {
            childrenByParent.getOrPut(entry.parentPath) { ArrayList(8) }.add(entry)
            if (entry.isDirectory) {
                dirMeta[entry.path] = entry
            }
        }

        val allFiles = ArrayList<DiskTreeNode>(rawEntries.size)
        val extSizeMap = HashMap<String, Long>(64)
        val extAllocMap = HashMap<String, Long>(64)
        val extCountMap = HashMap<String, Int>(64)
        val nodeByPath = HashMap<String, DiskTreeNode>(rawEntries.size + 1)

        fun buildAgg(dirPath: String, parentPath: String, name: String, mtime: Long): MutableAgg {
            val agg = MutableAgg(
                path = dirPath,
                parentPath = parentPath,
                name = name,
                isDirectory = true,
                extension = "",
                sizeBytes = 0L,
                allocatedBytes = 0L,
                fileCount = 0,
                folderCount = 0,
                lastModifiedMillis = mtime
            )
            val directChildren = childrenByParent[dirPath] ?: return agg
            for (raw in directChildren) {
                if (raw.isDirectory) {
                    val sub = buildAgg(raw.path, dirPath, raw.name, raw.lastModifiedMillis)
                    agg.childAggs.add(sub)
                    agg.sizeBytes += sub.sizeBytes
                    agg.allocatedBytes += sub.allocatedBytes
                    agg.fileCount += sub.fileCount
                    agg.folderCount += sub.folderCount + 1
                    if (sub.lastModifiedMillis > agg.lastModifiedMillis) {
                        agg.lastModifiedMillis = sub.lastModifiedMillis
                    }
                } else {
                    val fileAgg = MutableAgg(
                        path = raw.path,
                        parentPath = dirPath,
                        name = raw.name,
                        isDirectory = false,
                        extension = raw.extension,
                        sizeBytes = raw.sizeBytes,
                        allocatedBytes = raw.allocatedBytes,
                        fileCount = 1,
                        folderCount = 0,
                        lastModifiedMillis = raw.lastModifiedMillis
                    )
                    agg.childAggs.add(fileAgg)
                    agg.sizeBytes += raw.sizeBytes
                    agg.allocatedBytes += raw.allocatedBytes
                    agg.fileCount += 1
                    if (raw.lastModifiedMillis > agg.lastModifiedMillis) {
                        agg.lastModifiedMillis = raw.lastModifiedMillis
                    }

                    extSizeMap[raw.extension] = (extSizeMap[raw.extension] ?: 0L) + raw.sizeBytes
                    extAllocMap[raw.extension] = (extAllocMap[raw.extension] ?: 0L) + raw.allocatedBytes
                    extCountMap[raw.extension] = (extCountMap[raw.extension] ?: 0) + 1
                }
            }
            return agg
        }

        val rootFile = File(rootPath)
        val rootAgg = buildAgg(
            dirPath = rootPath,
            parentPath = rootFile.parent ?: "",
            name = rootFile.name.ifBlank { rootPath },
            mtime = rootFile.lastModified()
        )
        val grandTotalBytes = rootAgg.sizeBytes.coerceAtLeast(1L)

        fun freeze(agg: MutableAgg, parentTotalBytes: Long): DiskTreeNode {
            val safeParentTotal = parentTotalBytes.coerceAtLeast(1L)
            val frozenChildren = if (agg.isDirectory && agg.childAggs.isNotEmpty()) {
                agg.childAggs.sortWith(
                    compareByDescending<MutableAgg> { it.sizeBytes }
                        .thenByDescending { it.isDirectory }
                        .thenBy { it.name.lowercase(Locale.ROOT) }
                )
                val thisTotal = agg.sizeBytes.coerceAtLeast(1L)
                agg.childAggs.map { freeze(it, thisTotal) }
            } else {
                emptyList()
            }

            val node = DiskTreeNode(
                path = agg.path,
                parentPath = agg.parentPath,
                name = agg.name,
                isDirectory = agg.isDirectory,
                extension = agg.extension,
                sizeBytes = agg.sizeBytes,
                allocatedBytes = agg.allocatedBytes,
                fileCount = agg.fileCount,
                folderCount = agg.folderCount,
                lastModifiedMillis = agg.lastModifiedMillis,
                children = frozenChildren,
                percentOfParent = if (agg.path == rootPath) 1f else (agg.sizeBytes.toDouble() / safeParentTotal.toDouble()).toFloat().coerceIn(0f, 1f),
                percentOfRoot = if (agg.path == rootPath) 1f else (agg.sizeBytes.toDouble() / grandTotalBytes.toDouble()).toFloat().coerceIn(0f, 1f)
            )
            nodeByPath[node.path] = node
            if (!node.isDirectory) {
                allFiles.add(node)
            }
            return node
        }

        val rootNode = freeze(rootAgg, grandTotalBytes)
        allFiles.sortByDescending { it.sizeBytes }

        val extensionStats = extSizeMap.entries
            .map { (ext, bytes) ->
                ExtensionStat(
                    extension = ext,
                    totalSizeBytes = bytes,
                    allocatedBytes = extAllocMap[ext] ?: bytes,
                    fileCount = extCountMap[ext] ?: 0,
                    percentOfTotal = (bytes.toDouble() / grandTotalBytes.toDouble()).toFloat().coerceIn(0f, 1f)
                )
            }
            .sortedByDescending { it.totalSizeBytes }

        val dupBuckets = HashMap<String, MutableList<DiskTreeNode>>()
        for (file in allFiles) {
            if (file.sizeBytes <= 0L) continue
            val key = "${file.name.lowercase(Locale.ROOT)}|${file.sizeBytes}"
            dupBuckets.getOrPut(key) { ArrayList(2) }.add(file)
        }
        val duplicateGroups = dupBuckets.entries
            .asSequence()
            .filter { it.value.size >= 2 }
            .map { (key, files) ->
                val sample = files.first()
                DiskTreeDuplicateGroup(
                    key = key,
                    name = sample.name,
                    sizeBytes = sample.sizeBytes,
                    reclaimableBytes = sample.sizeBytes * (files.size - 1L),
                    files = files
                )
            }
            .sortedByDescending { it.reclaimableBytes }
            .toList()

        return DiskTreeSnapshot(
            rootPath = rootPath,
            rootNode = rootNode,
            allFilesBySize = allFiles,
            extensionStats = extensionStats,
            nodeByPath = nodeByPath,
            duplicateGroups = duplicateGroups,
            scanDurationMs = scanDurationMs,
            scannedAtMillis = System.currentTimeMillis(),
            isFromIndexCache = isFromIndexCache,
            skippedSymlinks = skippedSymlinks,
            dedupedHardlinks = dedupedHardlinks
        )
    }

    fun removePathsFromSnapshot(
        snapshot: DiskTreeSnapshot,
        removedPaths: Set<String>
    ): DiskTreeSnapshot {
        if (removedPaths.isEmpty()) return snapshot
        val normalizedRemoved = removedPaths.map { DiskTreePathUtils.normalizePath(it) }.toSet()

        fun isRemoved(path: String): Boolean {
            if (path in normalizedRemoved) return true
            return normalizedRemoved.any { removed ->
                path.length > removed.length && path.startsWith(removed) && path[removed.length] == '/'
            }
        }

        val remainingRaw = ArrayList<RawDiskTreeEntry>(snapshot.nodeByPath.size)
        for (node in snapshot.nodeByPath.values) {
            if (node.path == snapshot.rootPath) continue
            if (isRemoved(node.path)) continue
            remainingRaw.add(
                RawDiskTreeEntry(
                    path = node.path,
                    parentPath = node.parentPath,
                    name = node.name,
                    isDirectory = node.isDirectory,
                    sizeBytes = if (node.isDirectory) 0L else node.sizeBytes,
                    allocatedBytes = if (node.isDirectory) 0L else node.allocatedBytes,
                    lastModifiedMillis = node.lastModifiedMillis,
                    extension = node.extension
                )
            )
        }

        return assembleSnapshot(
            rootPath = snapshot.rootPath,
            rawEntries = remainingRaw,
            scanDurationMs = snapshot.scanDurationMs,
            isFromIndexCache = snapshot.isFromIndexCache,
            skippedSymlinks = snapshot.skippedSymlinks,
            dedupedHardlinks = snapshot.dedupedHardlinks
        )
    }
}
