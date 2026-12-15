package com.amresalehin.emregallery.files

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
    GRID
}

enum class ClipboardOperation {
    COPY,
    MOVE
}

@Immutable
data class FileClipboard(
    val operation: ClipboardOperation,
    val sourcePaths: List<String>
)

@Immutable
data class StorageVolumeInfo(
    val name: String,
    val rootPath: String,
    val totalBytes: Long,
    val freeBytes: Long,
    val isRemovable: Boolean = false
) {
    val usedBytes: Long
        get() = (totalBytes - freeBytes).coerceAtLeast(0L)

    val usedFraction: Float
        get() = if (totalBytes > 0L) (usedBytes.toDouble() / totalBytes.toDouble()).toFloat().coerceIn(0f, 1f) else 0f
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
    val childCount: Int = 0,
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
    val isCustom: Boolean = false
)
