package com.amresalehin.emre.files.explorer

import androidx.compose.runtime.Immutable

enum class FileCategory(val label: String) {
    ALL("All"),
    IMAGES("Images"),
    VIDEOS("Videos"),
    AUDIO("Audio"),
    DOCUMENTS("Docs"),
    ARCHIVES("Archives"),
    APKS("APKs"),
    LARGE_FILES("Large"),
    RECENT("Recent")
}

enum class FileExplorerToolScreen(val title: String) {
    DUPLICATES("Duplicate Finder"),
    ALIKE("Alike"),
    CLEANER("Cleaner"),
    BIN("Recycle Bin"),
    SAF("Storage Access & SAF"),
    APP_MANAGER("App Manager"),
    TREE("Tree"),
    CONVERT("Convert"),
    RCLONE("Rclone"),
    TELEGRAM_DRIVE("Telegram Drive")
}

enum class FileSortField(val label: String) {
    NAME("Name"),
    DATE_MODIFIED("Date modified"),
    SIZE("Size"),
    TYPE("Type")
}

@Immutable
data class FileSortOrder(
    val field: FileSortField = FileSortField.NAME,
    val ascending: Boolean = true,
    val foldersFirst: Boolean = true
)

enum class FileGroupBy(val label: String) {
    NONE("None"),
    FOLDER("Folder"),
    TYPE("Type"),
    DATE("Date"),
    SIZE("Size"),
    INITIAL("Initial")
}

@Immutable
data class FileEntryGroup(
    val key: String,
    val title: String?,
    val entries: List<FileEntry>
)

enum class FileViewMode {
    LIST,
    COMPACT,
    GRID
}

@Immutable
data class FolderDisplayOverride(
    val viewMode: FileViewMode? = null,
    val gridColumns: Int? = null,
    val sortOrder: FileSortOrder? = null,
    val groupBy: FileGroupBy? = null,
    val showHidden: Boolean? = null,
    val showFolderSizes: Boolean? = null
)

enum class ClipboardOperation {
    COPY,
    MOVE
}

@Immutable
data class FileClipboard(
    val operation: ClipboardOperation,
    val sourcePaths: List<String>
)

enum class ConflictPolicy {
    ASK,
    OVERWRITE,
    SKIP,
    RENAME,
    MERGE
}

@Immutable
data class ConflictDecision(
    val policy: ConflictPolicy,
    val applyToAll: Boolean = false
)

@Immutable
data class FileConflictInfo(
    val sourcePath: String,
    val sourceName: String,
    val sourceSizeBytes: Long,
    val sourceModifiedMillis: Long,
    val sourceIsDirectory: Boolean,
    val destinationPath: String,
    val destinationSizeBytes: Long,
    val destinationModifiedMillis: Long,
    val destinationIsDirectory: Boolean
)

@Immutable
data class FileSearchFilter(
    val useRegex: Boolean = false,
    val minSizeBytes: Long? = null,
    val maxSizeBytes: Long? = null,
    val modifiedAfterMillis: Long? = null,
    val modifiedBeforeMillis: Long? = null,
    val category: FileCategory? = null,
    val foldersOnly: Boolean = false,
    val includeSubfolders: Boolean = true,
    val showHidden: Boolean = false,
    val searchContent: Boolean = false,
    val searchFullStorage: Boolean = false
) {
    val hasActiveConstraints: Boolean
        get() = useRegex ||
            foldersOnly ||
            minSizeBytes != null ||
            maxSizeBytes != null ||
            modifiedAfterMillis != null ||
            modifiedBeforeMillis != null ||
            (category != null && category != FileCategory.ALL)
}

enum class FileTransferKind(val label: String) {
    COPY("Copying"),
    MOVE("Moving"),
    DELETE("Deleting"),
    TRASH("Moving to Recycle Bin"),
    COMPRESS("Compressing"),
    EXTRACT("Extracting")
}

@Immutable
data class FileTransferProgress(
    val jobId: String,
    val kind: FileTransferKind,
    val label: String,
    val currentItemName: String = "",
    val completedItems: Int = 0,
    val totalItems: Int = 0,
    val bytesTransferred: Long = 0L,
    val totalBytes: Long = 0L,
    val isCancellable: Boolean = true
) {
    val fraction: Float
        get() = when {
            totalBytes > 0L -> (bytesTransferred.toDouble() / totalBytes.toDouble()).toFloat().coerceIn(0f, 1f)
            totalItems > 0 -> (completedItems.toFloat() / totalItems.toFloat()).coerceIn(0f, 1f)
            else -> 0f
        }
}

@Immutable
data class TransferQueueState(
    val activeJob: FileTransferProgress? = null,
    val queuedCount: Int = 0,
    val pendingConflict: FileConflictInfo? = null,
    val lastCompletedResult: FileOperationResult? = null
)

@Immutable
data class StorageVolumeInfo(
    val name: String,
    val rootPath: String,
    val totalBytes: Long,
    val freeBytes: Long,
    val isRemovable: Boolean = false,
    val safTreeUri: String? = null
) {
    val usedBytes: Long
        get() = (totalBytes - freeBytes).coerceAtLeast(0L)

    val usedFraction: Float
        get() = if (totalBytes > 0L) (usedBytes.toDouble() / totalBytes.toDouble()).toFloat().coerceIn(0f, 1f) else 0f

    val isSafVolume: Boolean
        get() = !safTreeUri.isNullOrBlank()
}

@Immutable
data class FileEntry(
    val path: String,
    val name: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val lastModifiedMillis: Long,
    val extension: String,
    val mimeType: String,
    val childCount: Int = -1,
    val isHidden: Boolean = false,
    val canRead: Boolean = true,
    val canWrite: Boolean = true,
    val category: FileCategory = FileCategory.ALL
) {
    val isImage: Boolean
        get() = !isDirectory && category == FileCategory.IMAGES

    val isVideo: Boolean
        get() = !isDirectory && category == FileCategory.VIDEOS

    val isAudio: Boolean
        get() = !isDirectory && category == FileCategory.AUDIO

    val isZipArchive: Boolean
        get() = !isDirectory && extension.equals("zip", ignoreCase = true)

    val isTextEditable: Boolean
        get() = !isDirectory && extension.lowercase() in TEXT_EDITABLE_EXTENSIONS

    companion object {
        val TEXT_EDITABLE_EXTENSIONS = setOf(
            "txt", "md", "markdown", "json", "xml", "yml", "yaml", "toml", "ini", "cfg", "conf",
            "properties", "log", "csv", "tsv", "html", "htm", "css", "js", "ts", "jsx", "tsx",
            "kt", "kts", "java", "py", "c", "cpp", "h", "hpp", "cs", "go", "rs", "rb", "php",
            "sh", "bash", "zsh", "bat", "ps1", "sql", "gradle", "env", "gitignore", "rtf"
        )
    }
}

@Immutable
data class FilePropertiesInfo(
    val entry: FileEntry,
    val parentPath: String,
    val recursiveSizeBytes: Long,
    val fileCount: Int,
    val folderCount: Int,
    val permissionsSummary: String,
    val sha256: String? = null
)

@Immutable
data class FileOperationResult(
    val successCount: Int,
    val failureCount: Int,
    val message: String,
    val affectedPaths: List<String> = emptyList()
)

@Immutable
data class QuickBookmark(
    val label: String,
    val path: String,
    val isCustom: Boolean = false,
    val isDirectory: Boolean = true
)

@Immutable
data class TextFileChunk(
    val text: String,
    val startOffset: Long,
    val endOffset: Long,
    val totalBytes: Long,
    val hasMore: Boolean,
    val isFullFile: Boolean
)
