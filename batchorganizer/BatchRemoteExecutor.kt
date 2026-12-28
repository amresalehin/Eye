package com.amresalehin.emregallery.studio.batchorganizer

import android.content.Context
import com.amresalehin.emregallery.files.explorer.FileExplorerEngine
import com.amresalehin.emregallery.files.rclone.RcloneEngine
import com.amresalehin.emregallery.files.rclone.RcloneEntry
import kotlinx.coroutines.ensureActive
import java.io.File
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext

/**
 * Handles SMB / Rclone remote source discovery, ISO timestamp parsing, sorting,
 * dry-run previews, and remote preset execution (including stage-mutate-upload flows).
 */
object BatchRemoteExecutor {

    private suspend fun collectRemoteCandidateEntries(
        context: Context,
        remoteName: String,
        remotePath: String,
        filter: BatchFileFilter
    ): List<RcloneEntry> {
        val cleanRemote = remoteName.trim()
        if (cleanRemote.isBlank()) return emptyList()
        val compiled = BatchFileDiscovery.CompiledBasicFilter(filter)
        val out = ArrayList<RcloneEntry>()
        val queue = ArrayDeque<String>()
        queue.add(RcloneEngine.normalizeSubPath(remotePath))
        val visited = HashSet<String>()

        while (queue.isNotEmpty()) {
            coroutineContext.ensureActive()
            val dir = queue.removeFirst()
            if (!visited.add(dir)) continue
            val entries = RcloneEngine.listEntries(
                context = context,
                remoteName = cleanRemote,
                remotePath = dir,
                forceRefresh = false,
                includeModTime = true
            ).getOrNull().orEmpty()
            for (entry in entries) {
                if (!filter.includeHidden && entry.name.startsWith(".")) continue
                val fullPath = entry.path.takeIf { it.isNotBlank() }
                    ?: if (dir.isEmpty()) entry.name else "$dir/${entry.name}"
                if (entry.isDir) {
                    if (filter.recursive) queue.add(RcloneEngine.normalizeSubPath(fullPath))
                } else if (compiled.matchesRemote(entry.name, entry.size)) {
                    out += entry.copy(path = RcloneEngine.normalizeSubPath(fullPath))
                }
            }
        }
        return out
    }

    internal fun parseIsoModTimeMillis(modTime: String): Long {
        val raw = modTime.trim()
        if (raw.isEmpty()) return 0L
        // Normalize fractional seconds and trailing Z / timezone offset for SimpleDateFormat
        val cleaned = raw.replace(Regex("\\.\\d+"), "")
        val patterns = listOf(
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ss",
            "yyyy-MM-dd HH:mm:ss"
        )
        for (pat in patterns) {
            val parsed = runCatching {
                SimpleDateFormat(pat, Locale.US).apply {
                    if (pat.endsWith("'Z'")) timeZone = TimeZone.getTimeZone("UTC")
                }.parse(cleaned)?.time
            }.getOrNull()
            if (parsed != null && parsed > 0L) return parsed
        }
        return 0L
    }

    private fun sortRemoteEntries(entries: List<RcloneEntry>, order: BatchSortOrder): List<RcloneEntry> = when (order) {
        BatchSortOrder.NAME_ASC -> entries.sortedBy { it.name.lowercase(Locale.ROOT) }
        BatchSortOrder.NAME_DESC -> entries.sortedByDescending { it.name.lowercase(Locale.ROOT) }
        BatchSortOrder.EXIF_DATE_ASC, BatchSortOrder.MODIFIED_ASC -> entries.sortedBy { parseIsoModTimeMillis(it.modTime) }
        BatchSortOrder.EXIF_DATE_DESC, BatchSortOrder.MODIFIED_DESC -> entries.sortedByDescending { parseIsoModTimeMillis(it.modTime) }
        BatchSortOrder.SIZE_ASC -> entries.sortedBy { it.size }
        BatchSortOrder.SIZE_DESC -> entries.sortedByDescending { it.size }
    }

    internal suspend fun previewRemotePreset(
        context: Context,
        preset: BatchPreset,
        maxPreviewItems: Int
    ): List<BatchPreviewItem> {
        val remoteName = preset.smbSourceRemoteName.trim()
        if (remoteName.isBlank()) return emptyList()
        val entries = collectRemoteCandidateEntries(context, remoteName, preset.smbSourceRemotePath, preset.filter)
        val sortOrder = when (preset.actionType) {
            BatchActionType.RENAME -> preset.renameConfig.sortOrder
            BatchActionType.DATE_SET_INCREMENT -> preset.dateSetIncrementConfig.sortOrder
            else -> BatchSortOrder.NAME_ASC
        }
        val sorted = sortRemoteEntries(entries, sortOrder)
        val srcFs = RcloneEngine.normalizeRemoteFs(remoteName)

        return sorted.take(maxPreviewItems).mapIndexed { index, entry ->
            coroutineContext.ensureActive()
            val modMs = parseIsoModTimeMillis(entry.modTime)
            val parentDir = entry.path.substringBeforeLast('/', "")
            val parentName = parentDir.substringAfterLast('/').ifBlank { remoteName }
            val meta = BatchFileMetadata(captureDateMillis = modMs.takeIf { it > 0L })
            val srcLabel = "$srcFs${entry.path}"

            when (preset.actionType) {
                BatchActionType.RENAME -> {
                    val cfg = preset.renameConfig
                    val counter = cfg.counterStart + (index * cfg.counterStep)
                    val newName = BatchTokenFormatter.formatRenameTarget(entry.name, parentName, modMs, meta, cfg, counter)
                    val changed = newName != entry.name
                    BatchPreviewItem(
                        sourcePath = srcLabel,
                        sourceName = entry.name,
                        targetPath = if (parentDir.isEmpty()) "$srcFs$newName" else "$srcFs$parentDir/$newName",
                        targetName = newName,
                        actionSummary = if (changed) "SMB Rename" else "Unchanged",
                        willChange = changed
                    )
                }
                BatchActionType.ORGANIZE -> {
                    val cfg = preset.organizeConfig
                    val relDir = BatchTokenFormatter.formatFolderPath(cfg.folderTemplate, entry.name, parentName, modMs, meta, cfg.missingMetadataFallback)
                    val destLabel = if (cfg.destinationRoot.isNotBlank()) {
                        "${cfg.destinationRoot.trimEnd('/')}/$relDir/${entry.name}"
                    } else {
                        "$srcFs$relDir/${entry.name}"
                    }
                    BatchPreviewItem(
                        sourcePath = srcLabel,
                        sourceName = entry.name,
                        targetPath = destLabel,
                        targetName = "$relDir/${entry.name}",
                        actionSummary = if (cfg.destinationRoot.isNotBlank()) {
                            if (cfg.copyInsteadOfMove) "Pull → $relDir" else "Move → $relDir"
                        } else {
                            if (cfg.copyInsteadOfMove) "SMB Copy → $relDir" else "SMB Move → $relDir"
                        },
                        willChange = true
                    )
                }
                BatchActionType.MOVE_COPY -> {
                    val cfg = preset.moveConfig
                    if (cfg.destinationType == DestinationStorageType.SMB_REMOTE) {
                        val dstName = cfg.smbRemoteName.trim()
                        val sub = cfg.smbRemotePath.trim('/')
                        val dstLabel = if (sub.isEmpty()) "$dstName:${entry.name}" else "$dstName:$sub/${entry.name}"
                        BatchPreviewItem(
                            sourcePath = srcLabel,
                            sourceName = entry.name,
                            targetPath = dstLabel,
                            targetName = dstLabel,
                            actionSummary = if (cfg.copyInsteadOfMove) "SMB → SMB Copy" else "SMB → SMB Move",
                            willChange = dstName.isNotBlank(),
                            warning = if (dstName.isBlank()) "Select destination remote" else null
                        )
                    } else {
                        val localDest = cfg.localDestinationPath.trim()
                        val targetPath = if (localDest.isNotBlank()) File(localDest, entry.name).absolutePath else entry.name
                        BatchPreviewItem(
                            sourcePath = srcLabel,
                            sourceName = entry.name,
                            targetPath = targetPath,
                            targetName = targetPath,
                            actionSummary = if (cfg.copyInsteadOfMove) "Pull from SMB" else "Move from SMB",
                            willChange = localDest.isNotBlank(),
                            warning = if (localDest.isBlank()) "Select local folder" else null
                        )
                    }
                }
                else -> BatchPreviewItem(
                    sourcePath = srcLabel,
                    sourceName = entry.name,
                    targetPath = srcLabel,
                    targetName = entry.name,
                    actionSummary = "${preset.actionType.shortLabel} (SMB)",
                    willChange = true
                )
            }
        }
    }

    internal suspend fun executeRemotePreset(
        context: Context,
        preset: BatchPreset,
        trigger: String,
        onProgress: ((completed: Int, total: Int, currentName: String) -> Unit)?
    ): BatchExecutionResult {
        val startMs = System.currentTimeMillis()
        val remoteName = preset.smbSourceRemoteName.trim()
        val entries = collectRemoteCandidateEntries(context, remoteName, preset.smbSourceRemotePath, preset.filter)
        val sortOrder = when (preset.actionType) {
            BatchActionType.RENAME -> preset.renameConfig.sortOrder
            BatchActionType.DATE_SET_INCREMENT -> preset.dateSetIncrementConfig.sortOrder
            else -> BatchSortOrder.NAME_ASC
        }
        val sorted = sortRemoteEntries(entries, sortOrder)
        val srcFs = RcloneEngine.normalizeRemoteFs(remoteName)

        val gpxPoints = if (preset.actionType == BatchActionType.GPX_GEOTAG && preset.gpxConfig.gpxFilePath.isNotBlank()) {
            BatchGpxEngine.parseFile(File(preset.gpxConfig.gpxFilePath))
        } else emptyList()

        val processedCount = AtomicInteger(0)
        val skippedCount = AtomicInteger(0)
        val failedCount = AtomicInteger(0)
        val bytesSavedTotal = AtomicLong(0L)
        val completedCount = AtomicInteger(0)
        val lastProgressEmitMs = AtomicLong(0L)
        val totalFiles = sorted.size

        fun reportProgress(name: String) {
            val done = completedCount.incrementAndGet()
            if (onProgress == null) return
            val now = System.currentTimeMillis()
            val prev = lastProgressEmitMs.get()
            if (done >= totalFiles || now - prev >= 60L) {
                if (done >= totalFiles || lastProgressEmitMs.compareAndSet(prev, now)) {
                    onProgress.invoke(done, totalFiles, name)
                }
            }
        }

        val errors = Collections.synchronizedList(ArrayList<String>())
        val affectedLocalPaths = Collections.synchronizedList(ArrayList<String>())
        val stageDir = File(context.cacheDir, "batch_smb_stage_${System.currentTimeMillis()}")

        BatchParallelExecutor.parallelForEachIndexed(sorted, concurrency = 4) { index, entry ->
            val modMs = parseIsoModTimeMillis(entry.modTime)
            val parentDir = entry.path.substringBeforeLast('/', "")
            val parentName = parentDir.substringAfterLast('/').ifBlank { remoteName }
            val baseMeta = BatchFileMetadata(captureDateMillis = modMs.takeIf { it > 0L })

            try {
                when (preset.actionType) {
                    BatchActionType.RENAME -> {
                        val cfg = preset.renameConfig
                        val counter = cfg.counterStart + (index * cfg.counterStep)
                        val newName = BatchTokenFormatter.formatRenameTarget(entry.name, parentName, modMs, baseMeta, cfg, counter)
                        if (newName == entry.name) {
                            skippedCount.incrementAndGet()
                        } else {
                            val dstRemote = if (parentDir.isEmpty()) newName else "$parentDir/$newName"
                            val res = RcloneEngine.moveFile(context, srcFs, entry.path, srcFs, dstRemote)
                            if (res.isSuccess) {
                                processedCount.incrementAndGet()
                            } else {
                                failedCount.incrementAndGet()
                                errors += "SMB rename ${entry.name}: ${res.exceptionOrNull()?.message ?: "failed"}"
                            }
                        }
                    }

                    BatchActionType.ORGANIZE -> {
                        val cfg = preset.organizeConfig
                        val relDir = BatchTokenFormatter.formatFolderPath(cfg.folderTemplate, entry.name, parentName, modMs, baseMeta, cfg.missingMetadataFallback)
                        if (cfg.destinationRoot.isNotBlank()) {
                            val targetDir = File(cfg.destinationRoot, relDir).apply { mkdirs() }
                            val res = if (cfg.copyInsteadOfMove) {
                                RcloneEngine.copyFile(context, srcFs, entry.path, targetDir.absolutePath, entry.name, async = false).map { Unit }
                            } else {
                                RcloneEngine.moveFile(context, srcFs, entry.path, targetDir.absolutePath, entry.name)
                            }
                            if (res.isSuccess) {
                                processedCount.incrementAndGet()
                                affectedLocalPaths += File(targetDir, entry.name).absolutePath
                            } else {
                                failedCount.incrementAndGet()
                                errors += "Pull organize ${entry.name}: ${res.exceptionOrNull()?.message ?: "failed"}"
                            }
                        } else {
                            val baseSub = RcloneEngine.normalizeSubPath(preset.smbSourceRemotePath)
                            val dstRemote = listOf(baseSub, relDir, entry.name).filter { it.isNotEmpty() }.joinToString("/")
                            if (dstRemote == entry.path) {
                                skippedCount.incrementAndGet()
                            } else {
                                val res = if (cfg.copyInsteadOfMove) {
                                    RcloneEngine.copyFile(context, srcFs, entry.path, srcFs, dstRemote, async = false).map { Unit }
                                } else {
                                    RcloneEngine.moveFile(context, srcFs, entry.path, srcFs, dstRemote)
                                }
                                if (res.isSuccess) {
                                    processedCount.incrementAndGet()
                                } else {
                                    failedCount.incrementAndGet()
                                    errors += "SMB organize ${entry.name}: ${res.exceptionOrNull()?.message ?: "failed"}"
                                }
                            }
                        }
                    }

                    BatchActionType.MOVE_COPY -> {
                        val cfg = preset.moveConfig
                        if (cfg.destinationType == DestinationStorageType.SMB_REMOTE) {
                            val dstRemoteName = cfg.smbRemoteName.trim()
                            if (dstRemoteName.isBlank()) {
                                skippedCount.incrementAndGet()
                            } else {
                                val dstFs = RcloneEngine.normalizeRemoteFs(dstRemoteName)
                                val sub = cfg.smbRemotePath.trim('/')
                                val dstRemote = if (sub.isEmpty()) entry.name else "$sub/${entry.name}"
                                val res = if (cfg.copyInsteadOfMove) {
                                    RcloneEngine.copyFile(context, srcFs, entry.path, dstFs, dstRemote, async = false).map { Unit }
                                } else {
                                    RcloneEngine.moveFile(context, srcFs, entry.path, dstFs, dstRemote)
                                }
                                if (res.isSuccess) {
                                    processedCount.incrementAndGet()
                                } else {
                                    failedCount.incrementAndGet()
                                    errors += "SMB transfer ${entry.name}: ${res.exceptionOrNull()?.message ?: "failed"}"
                                }
                            }
                        } else {
                            val localDest = cfg.localDestinationPath.trim()
                            if (localDest.isBlank()) {
                                skippedCount.incrementAndGet()
                            } else {
                                val dstDir = File(localDest).apply { mkdirs() }
                                val targetFile = File(dstDir, entry.name)
                                if (targetFile.exists() && cfg.collisionPolicy == CollisionPolicy.SKIP) {
                                    skippedCount.incrementAndGet()
                                } else {
                                    val finalTarget = if (cfg.collisionPolicy == CollisionPolicy.APPEND_NUMBER) {
                                        BatchMediaMutator.resolveUniqueFile(targetFile)
                                    } else targetFile
                                    val res = if (cfg.copyInsteadOfMove) {
                                        RcloneEngine.copyFile(context, srcFs, entry.path, dstDir.absolutePath, finalTarget.name, async = false).map { Unit }
                                    } else {
                                        RcloneEngine.moveFile(context, srcFs, entry.path, dstDir.absolutePath, finalTarget.name)
                                    }
                                    if (res.isSuccess) {
                                        processedCount.incrementAndGet()
                                        affectedLocalPaths += finalTarget.absolutePath
                                    } else {
                                        failedCount.incrementAndGet()
                                        errors += "Pull ${entry.name}: ${res.exceptionOrNull()?.message ?: "failed"}"
                                    }
                                }
                            }
                        }
                    }

                    BatchActionType.EXIF_EDIT,
                    BatchActionType.DATE_SHIFT,
                    BatchActionType.DATE_SET_INCREMENT,
                    BatchActionType.PARSE_DATE_FROM_FILENAME,
                    BatchActionType.GPX_GEOTAG,
                    BatchActionType.ADD_EXIF_THUMBNAILS,
                    BatchActionType.OPTIMIZE_IMAGES -> {
                        // Stage remotely -> mutate locally -> upload back to SMB
                        val workSubDir = File(stageDir, "f_$index").apply { mkdirs() }
                        val staged = File(workSubDir, entry.name)
                        try {
                            val pullRes = RcloneEngine.copyFile(context, srcFs, entry.path, workSubDir.absolutePath, entry.name, async = false)
                            if (pullRes.isFailure || !staged.isFile) {
                                failedCount.incrementAndGet()
                                errors += "Stage ${entry.name}: ${pullRes.exceptionOrNull()?.message ?: "pull failed"}"
                            } else {
                                val meta = BatchMetadataExtractor.extractMetadata(context, staged, needLocationNames = false)
                                if (!BatchFileDiscovery.matchesExifConditions(meta, preset.filter.exifConditions)) {
                                    skippedCount.incrementAndGet()
                                } else {
                                    var uploadFile: File? = null
                                    var targetRemotePath = entry.path
                                    when (preset.actionType) {
                                        BatchActionType.EXIF_EDIT -> {
                                            if (BatchMediaMutator.applyExifEditToFile(staged, preset.exifEditConfig)) uploadFile = staged
                                        }
                                        BatchActionType.DATE_SHIFT -> {
                                            val delta = preset.dateShiftConfig.totalDeltaMillis
                                            if (delta != 0L) {
                                                val baseMs = meta.captureDateMillis ?: modMs.takeIf { it > 0L } ?: staged.lastModified()
                                                if (BatchMediaMutator.writeDateToFile(staged, (baseMs + delta).coerceAtLeast(0L), true, preset.dateShiftConfig.syncFileModifiedDate)) {
                                                    uploadFile = staged
                                                }
                                            }
                                        }
                                        BatchActionType.DATE_SET_INCREMENT -> {
                                            val cfg = preset.dateSetIncrementConfig
                                            val newMs = cfg.baseEpochMillis + (index.toLong() * cfg.stepMillis)
                                            if (BatchMediaMutator.writeDateToFile(staged, newMs, true, cfg.syncFileModifiedDate)) uploadFile = staged
                                        }
                                        BatchActionType.PARSE_DATE_FROM_FILENAME -> {
                                            val cfg = preset.filenameDateConfig
                                            if (!(cfg.onlyIfExifMissing && meta.captureDateMillis != null)) {
                                                val parsed = BatchFilenameDateParser.parse(entry.name, cfg.customRegex, cfg.customDateFormat)
                                                if (parsed != null && BatchMediaMutator.writeDateToFile(staged, parsed.epochMillis, cfg.writeExifDate, cfg.writeFileModifiedDate)) {
                                                    uploadFile = staged
                                                }
                                            }
                                        }
                                        BatchActionType.GPX_GEOTAG -> {
                                            val cfg = preset.gpxConfig
                                            val hasGps = meta.latitude != null && meta.longitude != null
                                            if (gpxPoints.isNotEmpty() && (cfg.overwriteExistingGps || !hasGps)) {
                                                val photoMs = meta.captureDateMillis ?: modMs.takeIf { it > 0L } ?: staged.lastModified()
                                                val match = BatchGpxEngine.matchTimestamp(gpxPoints, photoMs, cfg.maxTimeGapSeconds, cfg.cameraTimezoneOffsetSeconds, cfg.interpolateTrackpoints)
                                                if (match != null && BatchMediaMutator.writeGpsToFile(staged, match.latitude, match.longitude, match.altitudeMeters)) {
                                                    uploadFile = staged
                                                }
                                            }
                                        }
                                        BatchActionType.ADD_EXIF_THUMBNAILS -> {
                                            if (BatchExifThumbnailInjector.addMissingThumbnail(context, staged, preset.thumbnailConfig) == BatchExifThumbnailInjector.Outcome.ADDED) {
                                                uploadFile = staged
                                            }
                                        }
                                        BatchActionType.OPTIMIZE_IMAGES -> {
                                            val opt = BatchMediaMutator.optimizeImageFile(staged, preset.optimizeConfig.copy(outputFolderPath = workSubDir.absolutePath))
                                            if (opt.succeeded) {
                                                bytesSavedTotal.addAndGet(opt.bytesSaved)
                                                val outF = File(opt.outputPath)
                                                uploadFile = outF
                                                targetRemotePath = if (parentDir.isEmpty()) outF.name else "$parentDir/${outF.name}"
                                            }
                                        }
                                        else -> Unit
                                    }

                                    val fileToUpload = uploadFile
                                    if (fileToUpload != null && fileToUpload.isFile) {
                                        val pushRes = RcloneEngine.copyFile(context, fileToUpload.parentFile!!.absolutePath, fileToUpload.name, srcFs, targetRemotePath, async = false)
                                        if (pushRes.isSuccess) {
                                            if (preset.actionType == BatchActionType.OPTIMIZE_IMAGES && preset.optimizeConfig.replaceOriginal && targetRemotePath != entry.path) {
                                                RcloneEngine.deleteFile(context, remoteName, entry.path)
                                            }
                                            processedCount.incrementAndGet()
                                        } else {
                                            failedCount.incrementAndGet()
                                            errors += "Upload ${entry.name}: ${pushRes.exceptionOrNull()?.message ?: "push failed"}"
                                        }
                                    } else {
                                        skippedCount.incrementAndGet()
                                    }
                                }
                            }
                        } finally {
                            workSubDir.deleteRecursively()
                        }
                    }

                    else -> skippedCount.incrementAndGet()
                }
            } catch (t: Throwable) {
                failedCount.incrementAndGet()
                errors += "${entry.name}: ${t.message ?: "error"}"
            } finally {
                reportProgress(entry.name)
            }
        }

        stageDir.deleteRecursively()

        val processed = processedCount.get()
        val skipped = skippedCount.get()
        val failed = failedCount.get()
        val bytesSaved = bytesSavedTotal.get()
        val distinctAffected = affectedLocalPaths.distinct()
        if (distinctAffected.isNotEmpty()) {
            FileExplorerEngine.notifyMediaScanner(context, distinctAffected)
        }

        val duration = System.currentTimeMillis() - startMs
        val result = BatchExecutionResult(
            title = preset.name,
            actionType = preset.actionType,
            totalScanned = entries.size,
            processed = processed,
            skipped = skipped,
            failed = failed,
            bytesSaved = bytesSaved,
            errors = errors.toList(),
            affectedPaths = distinctAffected,
            durationMillis = duration
        )

        BatchOrganizerStore.appendRunLog(
            context,
            BatchRunLogEntry(
                trigger = trigger,
                title = preset.name,
                processed = processed,
                skipped = skipped,
                failed = failed,
                bytesSaved = bytesSaved,
                summary = "${preset.actionType.shortLabel} (SMB): $processed done, $skipped skipped, $failed failed"
            )
        )

        BatchOrganizerConstants.sendFinishedBroadcast(context, preset.actionType.name, preset.name, processed, failed)
        return result
    }
}
