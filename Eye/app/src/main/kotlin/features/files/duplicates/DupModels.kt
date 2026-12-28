package com.amresalehin.emregallery.files.duplicates

import android.system.Os
import androidx.compose.runtime.Immutable
import java.io.File
import java.util.Locale
import com.amresalehin.emregallery.files.explorer.DuplicateGroup
import com.amresalehin.emregallery.files.explorer.FileCategory
import com.amresalehin.emregallery.files.explorer.FileEntry
import com.amresalehin.emregallery.files.converter.*
import com.amresalehin.emregallery.files.disktree.*

enum class KrokietScanMode(val label: String, val isGrouped: Boolean) {
    DUPLICATES("Duplicates", true),
    SIMILAR_IMAGES("Similar Images", true),
    SIMILAR_VIDEOS("Similar Videos", true),
    SAME_MUSIC("Same Music", true),
    BIG_FILES("Big Files", false),
    EMPTY_FILES("Empty Files", false),
    TEMPORARY_FILES("Temp Files", false),
    BAD_EXTENSIONS("Bad Extensions", false),
    BROKEN_FILES("Broken Files", false)
}

enum class DuplicateCheckMethod(val label: String) {
    HASH("Hash"),
    NAME("Name"),
    SIZE("Size"),
    SIZE_AND_NAME("Size + Name")
}

enum class DuplicateHashAlgorithm(val label: String) {
    BLAKE3("BLAKE3"),
    XXH64("XXH64 (Fastest)"),
    CRC32("CRC32"),
    MD5("MD5"),
    SHA1("SHA-1"),
    SHA256("SHA-256")
}

enum class ImageHashAlgorithm(val label: String) {
    GRADIENT("Gradient"),
    DOUBLE_GRADIENT("Double Gradient"),
    MEAN("Mean"),
    VERT_GRADIENT("Vertical Gradient")
}

enum class ImageSimilarityPreset(val label: String, val maxHammingDistance: Int) {
    EXACT("Exact", 0),
    VERY_HIGH("Very High", 4),
    HIGH("High", 8),
    MEDIUM("Medium", 12),
    LOW("Low", 16)
}

enum class DuplicateSortOption(val label: String) {
    RECLAIMABLE_DESC("Reclaimable"),
    SIZE_DESC("Size"),
    COUNT_DESC("Copies"),
    NAME_ASC("Name"),
    NEWEST_DESC("Newest"),
    OLDEST_ASC("Oldest")
}

enum class DuplicateSelectionRule(val label: String) {
    KEEP_OLDEST("Keep Oldest"),
    KEEP_NEWEST("Keep Newest"),
    KEEP_SHORTEST_PATH("Shortest Path"),
    KEEP_LONGEST_PATH("Longest Path"),
    KEEP_SHORTEST_NAME("Shortest Name"),
    KEEP_LARGEST("Keep Largest"),
    KEEP_SMALLEST("Keep Smallest")
}

enum class DuplicateScanPhase(val label: String) {
    WALKING("Scanning folders…"),
    PREHASHING("Prehashing candidates…"),
    HASHING("Computing full hashes…"),
    SIMILARITY("Indexing perceptual hashes…"),
    INSPECTING("Analyzing files…"),
    DONE("Done")
}

@Immutable
data class DuplicateScanProgress(
    val phase: DuplicateScanPhase,
    val scannedFiles: Int = 0,
    val processedCandidates: Int = 0,
    val totalCandidates: Int = 0,
    val detail: String = ""
) {
    val fraction: Float?
        get() = if (totalCandidates > 0) {
            (processedCandidates.toFloat() / totalCandidates.toFloat()).coerceIn(0f, 1f)
        } else {
            null
        }
}

@Immutable
data class KrokietFlatItem(
    val entry: FileEntry,
    val badge: String,
    val detail: String,
    val isReference: Boolean = false,
    val suggestedExtension: String? = null
)

@Immutable
data class DuplicateScanConfig(
    val includedDirectories: List<String>,
    val excludedDirectories: List<String> = emptyList(),
    val referenceDirectories: List<String> = emptyList(),
    val excludedNamePatterns: List<String> = emptyList(),
    val allowedExtensions: Set<String> = emptySet(),
    val categoryFilter: FileCategory? = null,
    val mode: KrokietScanMode = KrokietScanMode.DUPLICATES,
    val checkMethod: DuplicateCheckMethod = DuplicateCheckMethod.HASH,
    val hashAlgorithm: DuplicateHashAlgorithm = DuplicateHashAlgorithm.BLAKE3,
    val imageHashAlgorithm: ImageHashAlgorithm = ImageHashAlgorithm.GRADIENT,
    val imageSimilarityPreset: ImageSimilarityPreset = ImageSimilarityPreset.HIGH,
    val bigFilesLimit: Int = 100,
    val minSizeBytes: Long = 1024L,
    val maxSizeBytes: Long? = null,
    val recursive: Boolean = true,
    val includeHidden: Boolean = false,
    val caseSensitiveName: Boolean = false,
    val ignoreHardlinks: Boolean = true,
    val usePersistentCache: Boolean = true,
    val onlyGroupsWithReference: Boolean = false
)

@Immutable
data class DuplicateScanSummary(
    val mode: KrokietScanMode = KrokietScanMode.DUPLICATES,
    val groups: List<DuplicateGroup>,
    val flatItems: List<KrokietFlatItem> = emptyList(),
    val totalScannedFiles: Int,
    val totalDuplicateFiles: Int,
    val totalReclaimableBytes: Long,
    val elapsedMillis: Long,
    val cacheHits: Int = 0,
    val prehashEliminated: Int = 0,
    val workerThreads: Int = 1
)

internal data class ScannedCandidate(
    val file: File,
    val canonicalPath: String,
    val sizeBytes: Long,
    val lastModifiedMillis: Long,
    val isReference: Boolean
)

internal data class CachedHashEntry(
    val sizeBytes: Long,
    val mtimeMillis: Long,
    val prehash: String?,
    val fullHash: String?
)

/** Shared file-extension sets, path filters, wildcard matching, and inode helpers for [DuplicateFinderEngine]. */
internal object DuplicateFinderConstants {

    val IMAGE_EXTENSIONS = setOf(
        "jpg", "jpeg", "png", "webp", "bmp", "gif", "heic", "heif", "avif"
    )

    val VIDEO_EXTENSIONS = setOf(
        "mp4", "mkv", "webm", "mov", "avi", "m4v", "3gp", "ts", "flv"
    )

    val AUDIO_EXTENSIONS = setOf(
        "mp3", "flac", "m4a", "aac", "ogg", "opus", "wav", "wma", "aiff"
    )

    val ARCHIVE_EXTENSIONS = setOf(
        "zip", "apk", "jar", "docx", "xlsx", "pptx", "epub", "cbz"
    )

    val TEMP_EXTENSIONS = setOf(
        "tmp", "temp", "bak", "old", "swp", "swo", "crdownload", "part", "download", "cache", "dmp"
    )

    val TEMP_EXACT_NAMES = setOf(
        "thumbs.db", "desktop.ini", ".ds_store", "ehthumbs.db"
    )

    fun isTemporaryFile(name: String): Boolean {
        val lower = name.lowercase(Locale.ROOT)
        if (lower in TEMP_EXACT_NAMES) return true
        if (lower.endsWith("~") || lower.startsWith("~$")) return true
        val ext = lower.substringAfterLast('.', "")
        return ext in TEMP_EXTENSIONS
    }

    fun readInodeKey(canonicalPath: String): Pair<Long, Long>? = runCatching {
        val st = Os.stat(canonicalPath)
        if (st.st_ino != 0L) st.st_dev to st.st_ino else null
    }.getOrNull()

    fun normalizeDirPath(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val file = File(trimmed)
        return runCatching { file.canonicalPath }.getOrDefault(file.absolutePath).trimEnd(File.separatorChar)
    }

    fun isUnderAny(path: String, prefixes: List<String>): Boolean {
        if (prefixes.isEmpty()) return false
        return prefixes.any { prefix ->
            path == prefix || path.startsWith("$prefix${File.separator}")
        }
    }

    fun shouldSkipSystemDir(dir: File): Boolean {
        val name = dir.name
        return name == ".trash" || name == ".emre_trash" || name == "lost+found"
    }

    fun wildcardToRegex(pattern: String): Regex {
        val sb = StringBuilder("^")
        for (ch in pattern) {
            when (ch) {
                '*' -> sb.append(".*")
                '?' -> sb.append(".")
                '.', '(', ')', '+', '|', '^', '$', '@', '%', '[', ']', '{', '}', '\\' -> {
                    sb.append('\\').append(ch)
                }
                else -> sb.append(ch)
            }
        }
        sb.append('$')
        return Regex(sb.toString(), RegexOption.IGNORE_CASE)
    }

    fun uniqueDestinationFile(destDir: File, fileName: String): File {
        var candidate = File(destDir, fileName)
        if (!candidate.exists()) return candidate
        val dot = fileName.lastIndexOf('.')
        val base = if (dot > 0) fileName.substring(0, dot) else fileName
        val ext = if (dot > 0) fileName.substring(dot) else ""
        var counter = 1
        while (candidate.exists()) {
            candidate = File(destDir, "$base ($counter)$ext")
            counter++
        }
        return candidate
    }
}
