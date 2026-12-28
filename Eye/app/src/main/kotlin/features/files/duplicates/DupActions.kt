package com.amresalehin.emregallery.files.duplicates

import android.system.Os
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.amresalehin.emregallery.files.explorer.DuplicateGroup
import com.amresalehin.emregallery.files.explorer.FileOperationResult
import com.amresalehin.emregallery.files.converter.*
import com.amresalehin.emregallery.files.disktree.*

/** Bad-extension repair, duplicate move, POSIX hardlink replacement, and JSON/CSV/TXT report export. */
internal object DuplicateActionsAndExport {

    fun fixBadExtensions(
        items: List<KrokietFlatItem>,
        selectedPaths: Set<String>
    ): FileOperationResult {
        val targets = items.filter { it.entry.path in selectedPaths && !it.suggestedExtension.isNullOrBlank() }
        if (targets.isEmpty()) return FileOperationResult(0, 0, "No fixable extensions selected")

        var success = 0
        var failed = 0
        val affected = ArrayList<String>()

        for (item in targets) {
            val src = File(item.entry.path)
            val parent = src.parentFile
            val newExt = item.suggestedExtension ?: continue
            if (!src.exists() || parent == null) {
                failed++
                continue
            }
            val name = src.name
            val dot = name.lastIndexOf('.')
            val base = if (dot > 0) name.substring(0, dot) else name
            val target = DuplicateFinderConstants.uniqueDestinationFile(parent, "$base.$newExt")
            if (src.renameTo(target)) {
                success++
                affected += src.absolutePath
                affected += target.absolutePath
            } else {
                failed++
            }
        }

        val msg = if (failed == 0) {
            "Fixed $success ${if (success == 1) "extension" else "extensions"}"
        } else {
            "Fixed $success, failed $failed"
        }
        return FileOperationResult(success, failed, msg, affected)
    }

    fun moveDuplicatesToFolder(
        paths: List<String>,
        destinationDirPath: String
    ): FileOperationResult {
        if (paths.isEmpty()) return FileOperationResult(0, 0, "No files selected")
        val destDir = File(destinationDirPath)
        if (!destDir.exists() && !destDir.mkdirs()) {
            return FileOperationResult(0, paths.size, "Could not create destination folder")
        }
        if (!destDir.isDirectory) {
            return FileOperationResult(0, paths.size, "Destination is not a folder")
        }

        var success = 0
        var failed = 0
        val affected = ArrayList<String>()

        for (path in paths) {
            val src = File(path)
            if (!src.exists() || !src.isFile) {
                failed++
                continue
            }
            val target = DuplicateFinderConstants.uniqueDestinationFile(destDir, src.name)
            val moved = runCatching {
                if (src.renameTo(target)) {
                    true
                } else {
                    src.copyTo(target, overwrite = false)
                    if (src.delete()) true else {
                        target.delete()
                        false
                    }
                }
            }.getOrDefault(false)

            if (moved) {
                success++
                affected += src.absolutePath
                affected += target.absolutePath
            } else {
                failed++
            }
        }

        val msg = if (failed == 0) {
            "Moved $success ${if (success == 1) "file" else "files"} to ${destDir.name}"
        } else {
            "Moved $success, failed $failed"
        }
        return FileOperationResult(success, failed, msg, affected)
    }

    fun replaceWithHardlinks(
        groups: List<DuplicateGroup>,
        selectedPaths: Set<String>
    ): FileOperationResult {
        if (selectedPaths.isEmpty()) return FileOperationResult(0, 0, "No files selected")
        var success = 0
        var failed = 0
        val affected = ArrayList<String>()

        for (group in groups) {
            val keeper = group.files.firstOrNull { it.path in group.referencePaths }
                ?: group.files.firstOrNull { it.path !in selectedPaths }
                ?: continue
            val keeperFile = File(keeper.path)
            if (!keeperFile.exists() || !keeperFile.isFile) continue

            val targets = group.files.filter { it.path in selectedPaths && it.path != keeper.path }
            for (targetEntry in targets) {
                val targetFile = File(targetEntry.path)
                val parentDir = targetFile.parentFile
                if (!targetFile.exists() || parentDir == null) {
                    failed++
                    continue
                }
                val tempLink = File(parentDir, ".eye_hl_${System.nanoTime()}_${targetFile.name}")
                val linked = runCatching {
                    Os.link(keeperFile.absolutePath, tempLink.absolutePath)
                    Os.rename(tempLink.absolutePath, targetFile.absolutePath)
                    true
                }.getOrElse {
                    tempLink.delete()
                    false
                }
                if (linked) {
                    success++
                    affected += targetFile.absolutePath
                } else {
                    failed++
                }
            }
        }

        val msg = when {
            success > 0 && failed == 0 -> "Hardlinked $success ${if (success == 1) "file" else "files"}"
            success > 0 -> "Hardlinked $success, $failed unsupported on this filesystem"
            else -> "Hardlinking is not supported on this storage volume"
        }
        return FileOperationResult(success, failed, msg, affected)
    }

    fun exportReport(
        summary: DuplicateScanSummary,
        destinationDirPath: String,
        asJson: Boolean
    ): Result<File> = runCatching {
        val dir = File(destinationDirPath)
        if (!dir.exists() && !dir.mkdirs()) {
            error("Could not create export folder: $destinationDirPath")
        }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val ext = if (asJson) "json" else "txt"
        val outFile = File(dir, "krokiet_${summary.mode.name.lowercase(Locale.ROOT)}_$stamp.$ext")

        if (asJson) {
            val root = JSONObject().apply {
                put("mode", summary.mode.label)
                put("generatedAt", SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).format(Date()))
                put("totalScannedFiles", summary.totalScannedFiles)
                put("totalGroups", summary.groups.size)
                put("totalItems", summary.flatItems.size)
                put("totalReclaimableBytes", summary.totalReclaimableBytes)
                put("elapsedMillis", summary.elapsedMillis)
                put("workerThreads", summary.workerThreads)
                put("groups", JSONArray().apply {
                    summary.groups.forEach { group ->
                        put(JSONObject().apply {
                            put("match", group.matchLabel)
                            put("key", group.sha256)
                            put("sizeBytes", group.sizeBytes)
                            put("reclaimableBytes", group.reclaimableBytes)
                            put("files", JSONArray().apply {
                                group.files.forEach { f ->
                                    put(JSONObject().apply {
                                        put("path", f.path)
                                        put("sizeBytes", f.sizeBytes)
                                        put("lastModifiedMillis", f.lastModifiedMillis)
                                        put("isReference", f.path in group.referencePaths)
                                    })
                                }
                            })
                        })
                    }
                })
                put("items", JSONArray().apply {
                    summary.flatItems.forEach { item ->
                        put(JSONObject().apply {
                            put("path", item.entry.path)
                            put("sizeBytes", item.entry.sizeBytes)
                            put("badge", item.badge)
                            put("suggestedExtension", item.suggestedExtension)
                        })
                    }
                })
            }
            outFile.writeText(root.toString(2), Charsets.UTF_8)
        } else {
            val sb = StringBuilder()
            sb.appendLine("Duplicate Finder Report (${summary.mode.label})")
            sb.appendLine("Scanned files: ${summary.totalScannedFiles} (${summary.elapsedMillis} ms, ${summary.workerThreads} threads)")
            sb.appendLine("Reclaimable bytes: ${summary.totalReclaimableBytes}")
            sb.appendLine()
            if (summary.groups.isNotEmpty()) {
                summary.groups.forEachIndexed { idx, group ->
                    sb.appendLine("Group #${idx + 1} [${group.matchLabel}] - ${group.files.size} files, save ${group.reclaimableBytes} B")
                    group.files.forEach { f ->
                        val tag = if (f.path in group.referencePaths) "[REF] " else "      "
                        sb.appendLine("  $tag${f.path} (${f.sizeBytes} B)")
                    }
                    sb.appendLine()
                }
            }
            if (summary.flatItems.isNotEmpty()) {
                summary.flatItems.forEach { item ->
                    sb.appendLine("[${item.badge}] ${item.entry.path} (${item.entry.sizeBytes} B)")
                }
            }
            outFile.writeText(sb.toString(), Charsets.UTF_8)
        }
        outFile
    }
}
