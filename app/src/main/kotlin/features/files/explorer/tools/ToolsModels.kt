package com.amresalehin.emregallery.files.explorer

import androidx.compose.runtime.Immutable
import java.util.Locale

@Immutable
data class ZipEntryInfo(
    val name: String,
    val isDirectory: Boolean,
    val compressedSize: Long,
    val uncompressedSize: Long,
    val lastModifiedMillis: Long
)

@Immutable
data class DuplicateGroup(
    val sha256: String,
    val sizeBytes: Long,
    val files: List<FileEntry>,
    val matchLabel: String = "SHA-256",
    val referencePaths: Set<String> = emptySet(),
    val similarityPercent: Int? = null
) {
    val reclaimableBytes: Long
        get() = if (files.size > 1) {
            val total = files.sumOf { it.sizeBytes.coerceAtLeast(0L) }
            val keepOne = files.maxOfOrNull { it.sizeBytes.coerceAtLeast(0L) } ?: sizeBytes
            (total - keepOne).coerceAtLeast(0L)
        } else 0L
}

enum class BatchRenameCase(val label: String) {
    NONE("Keep case"),
    LOWER("lowercase"),
    UPPER("UPPERCASE"),
    TITLE("Title Case")
}

@Immutable
data class BatchRenameOptions(
    val prefix: String = "",
    val suffix: String = "",
    val findText: String = "",
    val replaceText: String = "",
    val useNumbering: Boolean = false,
    val startNumber: Int = 1,
    val padDigits: Int = 3,
    val useRegex: Boolean = false,
    val caseTransform: BatchRenameCase = BatchRenameCase.NONE,
    val customExtension: String = ""
)

@Immutable
data class InstalledAppItem(
    val appName: String,
    val packageName: String,
    val versionName: String,
    val isSystemApp: Boolean,
    val apkSizeBytes: Long,
    val sourceApkPath: String,
    val splitApkPaths: List<String> = emptyList()
)

@Immutable
data class BatchRenamePreviewItem(
    val originalEntry: FileEntry,
    val newName: String,
    val hasConflict: Boolean
)

@Immutable
data class MultiHashResult(
    val md5: String,
    val sha1: String,
    val sha256: String,
    val sha512: String,
    val crc32: String = ""
) {
    fun matchesChecksum(rawInput: String): String? {
        val clean = rawInput.trim().lowercase(Locale.ROOT)
        if (clean.isEmpty()) return null
        return when (clean) {
            md5.lowercase(Locale.ROOT) -> "MD5"
            sha1.lowercase(Locale.ROOT) -> "SHA-1"
            sha256.lowercase(Locale.ROOT) -> "SHA-256"
            sha512.lowercase(Locale.ROOT) -> "SHA-512"
            crc32.lowercase(Locale.ROOT) -> if (crc32.isNotEmpty()) "CRC32" else null
            else -> null
        }
    }
}

@Immutable
data class ApkInfo(
    val appName: String,
    val packageName: String,
    val versionName: String,
    val versionCode: Long,
    val minSdk: Int,
    val targetSdk: Int,
    val permissions: List<String>,
    val fileSizeBytes: Long
)

@Immutable
data class TrashedFileItem(
    val id: String,
    val originalPath: String,
    val originalName: String,
    val trashedPath: String,
    val deletedAtMillis: Long,
    val sizeBytes: Long,
    val isDirectory: Boolean
)
