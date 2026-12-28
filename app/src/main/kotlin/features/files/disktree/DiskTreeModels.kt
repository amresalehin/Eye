package com.amresalehin.emre.files.disktree

import androidx.compose.runtime.Immutable
import java.util.Locale

enum class DiskTreeViewMode(val label: String) {
    TREE("Tree"),
    FILES("Files"),
    EXTENSIONS("Types"),
    TREEMAP("Map")
}

enum class DiskTreeSortField(val label: String) {
    SIZE("Size"),
    ALLOCATED("Allocated"),
    FILES("Files"),
    MODIFIED("Modified"),
    NAME("Name")
}

@Immutable
data class DiskTreeNode(
    val path: String,
    val parentPath: String,
    val name: String,
    val isDirectory: Boolean,
    val extension: String,
    val sizeBytes: Long,
    val allocatedBytes: Long,
    val fileCount: Int,
    val folderCount: Int,
    val lastModifiedMillis: Long,
    val children: List<DiskTreeNode> = emptyList(),
    val percentOfParent: Float = 0f,
    val percentOfRoot: Float = 0f
) {
    val totalItems: Int get() = fileCount + folderCount
}

@Immutable
data class ExtensionStat(
    val extension: String,
    val totalSizeBytes: Long,
    val allocatedBytes: Long,
    val fileCount: Int,
    val percentOfTotal: Float
)

@Immutable
data class DiskTreeDuplicateGroup(
    val key: String,
    val name: String,
    val sizeBytes: Long,
    val reclaimableBytes: Long,
    val files: List<DiskTreeNode>
)

@Immutable
data class DiskTreeScanProgress(
    val scannedFiles: Int = 0,
    val scannedFolders: Int = 0,
    val totalBytes: Long = 0L,
    val elapsedMs: Long = 0L,
    val filesPerSecond: Int = 0,
    val currentPath: String = "",
    val isWarmCache: Boolean = false
)

@Immutable
data class DiskTreeSnapshot(
    val rootPath: String,
    val rootNode: DiskTreeNode,
    val allFilesBySize: List<DiskTreeNode>,
    val extensionStats: List<ExtensionStat>,
    val nodeByPath: Map<String, DiskTreeNode>,
    val duplicateGroups: List<DiskTreeDuplicateGroup>,
    val scanDurationMs: Long,
    val scannedAtMillis: Long,
    val isFromIndexCache: Boolean = false,
    val skippedSymlinks: Int = 0,
    val dedupedHardlinks: Int = 0
)

@Immutable
data class TreemapRect(
    val node: DiskTreeNode,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val isGroupedOther: Boolean = false,
    val depth: Int = 0,
    val isSyntheticVolumeSlice: Boolean = false,
    val hasNestedChildren: Boolean = false
) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)
    val area: Float get() = width * height
}

internal data class RawDiskTreeEntry(
    val path: String,
    val parentPath: String,
    val name: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val allocatedBytes: Long,
    val lastModifiedMillis: Long,
    val extension: String
)

internal data class FastStatResult(
    val isDirectory: Boolean,
    val isSymlink: Boolean,
    val sizeBytes: Long,
    val allocatedBytes: Long,
    val lastModifiedMillis: Long,
    val devInoKey: Long,
    val hasMultipleHardlinks: Boolean
)

internal object DiskTreePathUtils {
    const val BLOCK_SIZE_FALLBACK = 4096L

    fun cacheKey(rootPath: String, showHidden: Boolean): String =
        "${normalizePath(rootPath)}|$showHidden"

    fun normalizePath(path: String): String {
        val trimmed = path.trim()
        return if (trimmed.length > 1 && trimmed.endsWith('/')) trimmed.trimEnd('/') else trimmed
    }

    fun alignBlock(sizeBytes: Long): Long {
        if (sizeBytes <= 0L) return 0L
        return ((sizeBytes + BLOCK_SIZE_FALLBACK - 1L) / BLOCK_SIZE_FALLBACK) * BLOCK_SIZE_FALLBACK
    }

    fun extractExtension(name: String): String {
        val dot = name.lastIndexOf('.')
        if (dot <= 0 || dot >= name.length - 1) return "(no ext)"
        val ext = name.substring(dot + 1).lowercase(Locale.ROOT)
        return if (ext.length <= 16) ext else "(no ext)"
    }
}
