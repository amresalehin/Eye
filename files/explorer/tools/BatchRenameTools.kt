package com.amresalehin.emregallery.files.explorer

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Two-phase atomic batch rename engine with regex, numbering, case transforms,
 * date tokens, and conflict detection.
 */
internal object FileBatchRenameTools {

    // -------------------------------------------------------------------------
    // Batch Rename
    // -------------------------------------------------------------------------

    fun previewBatchRename(
        entries: List<FileEntry>,
        options: BatchRenameOptions
    ): List<BatchRenamePreviewItem> {
        if (entries.isEmpty()) return emptyList()

        val digits = options.padDigits.coerceIn(1, 10)
        val sourcePathsLower = entries.map { it.path.lowercase(Locale.ROOT) }.toSet()

        val dateFmt = SimpleDateFormat("yyyyMMdd", Locale.US)
        val compiledRegex = if (options.useRegex && options.findText.isNotEmpty()) {
            runCatching { Regex(options.findText) }.getOrNull()
        } else {
            null
        }
        val cleanExtOverride = options.customExtension.trim().trimStart('.')

        val rawCandidates = entries.mapIndexed { index, entry ->
            val (baseName, originalExtWithDot) = splitNameAndExtension(entry.name, entry.isDirectory)
            val dateToken = dateFmt.format(Date(entry.lastModifiedMillis.takeIf { it > 0L } ?: System.currentTimeMillis()))
            val resolvedPrefix = options.prefix.replace("{date}", dateToken)
            val resolvedSuffix = options.suffix.replace("{date}", dateToken)
            val resolvedReplace = options.replaceText.replace("{date}", dateToken)

            val replaced = when {
                options.findText.isEmpty() -> baseName
                options.useRegex -> if (compiledRegex != null) {
                    runCatching { baseName.replace(compiledRegex, resolvedReplace) }.getOrDefault(baseName)
                } else {
                    baseName
                }
                else -> baseName.replace(options.findText, resolvedReplace)
            }
            val withAffixes = "$resolvedPrefix$replaced$resolvedSuffix"
            val withNumbering = if (options.useNumbering) {
                val num = (options.startNumber + index).toString().padStart(digits, '0')
                if (withAffixes.isEmpty()) num else "${withAffixes}_$num"
            } else {
                withAffixes
            }
            val caseAdjusted = when (options.caseTransform) {
                BatchRenameCase.NONE -> withNumbering
                BatchRenameCase.LOWER -> withNumbering.lowercase(Locale.ROOT)
                BatchRenameCase.UPPER -> withNumbering.uppercase(Locale.ROOT)
                BatchRenameCase.TITLE -> withNumbering.split(Regex("(?<=[\\s_\\-.])")).joinToString("") { part ->
                    part.replaceFirstChar { ch -> if (ch.isLowerCase()) ch.titlecase(Locale.ROOT) else ch.toString() }
                }
            }
            val finalExtWithDot = if (!entry.isDirectory && cleanExtOverride.isNotEmpty()) {
                ".$cleanExtOverride"
            } else {
                originalExtWithDot
            }
            val sanitizedBase = sanitizeName(caseAdjusted)
            val candidateName = "$sanitizedBase$finalExtWithDot".trim()
            val parentPath = File(entry.path).parent ?: ""
            Triple(entry, candidateName, parentPath)
        }

        val targetKeyCounts = HashMap<String, Int>()
        for ((_, newName, parentPath) in rawCandidates) {
            val key = "${parentPath.lowercase(Locale.ROOT)}/${newName.lowercase(Locale.ROOT)}"
            targetKeyCounts[key] = (targetKeyCounts[key] ?: 0) + 1
        }

        return rawCandidates.map { (entry, newName, parentPath) ->
            val key = "${parentPath.lowercase(Locale.ROOT)}/${newName.lowercase(Locale.ROOT)}"
            val isInvalid = newName.isBlank() || newName == "." || newName == ".."
            val duplicateInBatch = (targetKeyCounts[key] ?: 0) > 1
            val targetFile = File(parentPath, newName)
            val targetPathLower = targetFile.absolutePath.lowercase(Locale.ROOT)
            val collidesOnDisk = !isInvalid &&
                targetFile.exists() &&
                targetPathLower !in sourcePathsLower

            BatchRenamePreviewItem(
                originalEntry = entry,
                newName = newName,
                hasConflict = isInvalid || duplicateInBatch || collidesOnDisk
            )
        }
    }

    fun executeBatchRename(previews: List<BatchRenamePreviewItem>): FileOperationResult {
        if (previews.isEmpty()) {
            return FileOperationResult(0, 0, "No items to rename")
        }

        var failureCount = 0
        var successCount = 0
        val affectedPaths = mutableListOf<String>()

        data class PendingRename(
            val source: File,
            val temp: File,
            val target: File
        )

        val staged = mutableListOf<PendingRename>()
        val batchToken = UUID.randomUUID().toString().take(8)

        // Phase 1: Stage valid renames to temporary names to support swap/chain renames safely
        for ((index, item) in previews.withIndex()) {
            if (item.hasConflict || item.newName.isBlank()) {
                failureCount++
                continue
            }
            val source = File(item.originalEntry.path)
            if (!source.exists()) {
                failureCount++
                continue
            }
            if (source.name == item.newName) {
                successCount++
                continue
            }
            val parent = source.parentFile
            if (parent == null) {
                failureCount++
                continue
            }
            val target = File(parent, sanitizeName(item.newName))
            val temp = File(parent, ".eye_rename_${batchToken}_$index")
            if (source.renameTo(temp)) {
                staged.add(PendingRename(source = source, temp = temp, target = target))
            } else {
                failureCount++
            }
        }

        // Phase 2: Move staged temp files to their final destinations
        for (pending in staged) {
            if (pending.temp.renameTo(pending.target)) {
                successCount++
                affectedPaths.add(pending.source.absolutePath)
                affectedPaths.add(pending.target.absolutePath)
            } else {
                // Roll back to original name if final rename fails
                runCatching { pending.temp.renameTo(pending.source) }
                failureCount++
            }
        }

        val message = when {
            failureCount == 0 -> "Renamed $successCount ${if (successCount == 1) "item" else "items"}"
            successCount == 0 -> "Batch rename failed ($failureCount ${if (failureCount == 1) "conflict" else "conflicts"})"
            else -> "Renamed $successCount, skipped/failed $failureCount"
        }
        return FileOperationResult(successCount, failureCount, message, affectedPaths)
    }

    private fun splitNameAndExtension(name: String, isDirectory: Boolean): Pair<String, String> {
        if (isDirectory) return name to ""
        val dotIndex = name.lastIndexOf('.')
        return if (dotIndex > 0) {
            name.substring(0, dotIndex) to name.substring(dotIndex)
        } else {
            name to ""
        }
    }

    internal fun sanitizeName(raw: String): String =
        raw.trim().replace("/", "").replace("\\", "")
}
