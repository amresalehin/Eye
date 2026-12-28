package com.amresalehin.emregallery.studio.batchorganizer

import android.content.Context
import com.amresalehin.emregallery.files.explorer.FileExplorerEngine
import com.amresalehin.emregallery.files.rclone.RcloneEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext
import kotlin.math.abs

/**
 * Executes local batch presets (two-phase collision-safe renames/moves and parallel
 * EXIF/date/GPX/thumbnail/image-optimization mutations), multi-step workflows,
 * manual review batches, and undo reversals.
 */
object BatchLocalExecutor {

    private data class PlannedPathOp(
        val source: File,
        val target: File,
        val overwrite: Boolean,
        val copyInsteadOfMove: Boolean,
        val pruneParent: File? = null,
        val failVerb: String
    )

    suspend fun executePreset(
        context: Context,
        preset: BatchPreset,
        overrideFolders: List<String> = emptyList(),
        explicitFilePaths: List<String> = emptyList(),
        trigger: String = "Manual",
        onProgress: ((completed: Int, total: Int, currentName: String) -> Unit)? = null
    ): BatchExecutionResult = withContext(Dispatchers.IO) {
        if (preset.sourceType == BatchSourceType.SMB_REMOTE && explicitFilePaths.isEmpty() && overrideFolders.isEmpty()) {
            return@withContext BatchRemoteExecutor.executeRemotePreset(context, preset, trigger, onProgress)
        }
        val startMs = System.currentTimeMillis()
        val folders = overrideFolders.ifEmpty { preset.sourceFolders }
        val candidates = BatchFileDiscovery.collectCandidateFiles(folders, explicitFilePaths, preset.filter)
        val needsExif = BatchMetadataExtractor.needsExifExtraction(preset)
        val needsGeo = needsExif && (
            preset.actionType == BatchActionType.ORGANIZE && BatchMetadataExtractor.templateUsesLocation(preset.organizeConfig.folderTemplate) ||
            preset.actionType == BatchActionType.RENAME && BatchMetadataExtractor.templateUsesLocation(preset.renameConfig.formatTemplate)
        )

        val metaMap = ConcurrentHashMap<String, BatchFileMetadata>(if (needsExif) candidates.size else 1)
        val filtered: List<File> = if (!needsExif) {
            candidates
        } else {
            val matchedFlags = BooleanArray(candidates.size)
            BatchParallelExecutor.parallelForEachIndexed(candidates) { idx, file ->
                val meta = BatchMetadataExtractor.extractMetadata(context, file, needLocationNames = needsGeo)
                if (BatchFileDiscovery.matchesExifConditions(meta, preset.filter.exifConditions)) {
                    metaMap[file.absolutePath] = meta
                    matchedFlags[idx] = true
                }
            }
            candidates.filterIndexed { idx, _ -> matchedFlags[idx] }
        }

        val sortOrder = when (preset.actionType) {
            BatchActionType.RENAME -> preset.renameConfig.sortOrder
            BatchActionType.DATE_SET_INCREMENT -> preset.dateSetIncrementConfig.sortOrder
            else -> BatchSortOrder.NAME_ASC
        }
        val sorted = BatchFileDiscovery.sortFiles(filtered, sortOrder, metaMap)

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
        val affectedPaths = Collections.synchronizedList(ArrayList<String>())
        val undoOps = Collections.synchronizedList(ArrayList<BatchUndoOperation>())
        val sourceDirsToPrune = Collections.newSetFromMap(ConcurrentHashMap<File, Boolean>())

        val isLocalPathPlanOp = preset.actionType == BatchActionType.RENAME ||
            preset.actionType == BatchActionType.ORGANIZE ||
            (preset.actionType == BatchActionType.MOVE_COPY && preset.moveConfig.destinationType == DestinationStorageType.LOCAL_OR_SD)

        if (isLocalPathPlanOp) {
            // Phase 1: Resolve all target paths & collisions in O(N) memory and pre-create unique dirs once
            val claimedTargets = HashSet<String>(sorted.size * 2)
            val createdDirs = HashSet<String>()
            val plannedOps = ArrayList<PlannedPathOp>(sorted.size)

            sorted.forEachIndexed { index, file ->
                coroutineContext.ensureActive()
                val meta = metaMap[file.absolutePath] ?: BatchFileMetadata()
                when (preset.actionType) {
                    BatchActionType.RENAME -> {
                        val cfg = preset.renameConfig
                        val counter = cfg.counterStart + (index * cfg.counterStep)
                        val parent = file.parentFile ?: File("/")
                        val targetName = BatchTokenFormatter.formatRenameTarget(file.name, parent.name, file.lastModified(), meta, cfg, counter)
                        val target = BatchMediaMutator.resolveCollision(File(parent, targetName), file, cfg.collisionPolicy, claimedTargets)
                        if (target == null || target.absolutePath == file.absolutePath) {
                            skippedCount.incrementAndGet()
                            reportProgress(file.name)
                        } else {
                            plannedOps += PlannedPathOp(
                                source = file,
                                target = target,
                                overwrite = cfg.collisionPolicy == CollisionPolicy.OVERWRITE,
                                copyInsteadOfMove = false,
                                failVerb = "rename"
                            )
                        }
                    }
                    BatchActionType.ORGANIZE -> {
                        val cfg = preset.organizeConfig
                        val parent = file.parentFile ?: File("/")
                        val relDir = BatchTokenFormatter.formatFolderPath(cfg.folderTemplate, file.name, parent.name, file.lastModified(), meta, cfg.missingMetadataFallback)
                        val baseRoot = if (cfg.destinationRoot.isNotBlank()) File(cfg.destinationRoot) else parent
                        val targetDir = File(baseRoot, relDir)
                        if (createdDirs.add(targetDir.absolutePath)) targetDir.mkdirs()
                        val target = BatchMediaMutator.resolveCollision(File(targetDir, file.name), file, cfg.collisionPolicy, claimedTargets)
                        if (target == null || target.absolutePath == file.absolutePath) {
                            skippedCount.incrementAndGet()
                            reportProgress(file.name)
                        } else {
                            plannedOps += PlannedPathOp(
                                source = file,
                                target = target,
                                overwrite = cfg.collisionPolicy == CollisionPolicy.OVERWRITE,
                                copyInsteadOfMove = cfg.copyInsteadOfMove,
                                pruneParent = if (cfg.deleteEmptyFolders && !cfg.copyInsteadOfMove) parent else null,
                                failVerb = "organize"
                            )
                        }
                    }
                    else -> {
                        val cfg = preset.moveConfig
                        if (cfg.localDestinationPath.isBlank()) {
                            skippedCount.incrementAndGet()
                            reportProgress(file.name)
                        } else {
                            val dstRoot = File(cfg.localDestinationPath)
                            if (createdDirs.add(dstRoot.absolutePath)) dstRoot.mkdirs()
                            val target = BatchMediaMutator.resolveCollision(File(dstRoot, file.name), file, cfg.collisionPolicy, claimedTargets)
                            if (target == null || target.absolutePath == file.absolutePath) {
                                skippedCount.incrementAndGet()
                                reportProgress(file.name)
                            } else {
                                plannedOps += PlannedPathOp(
                                    source = file,
                                    target = target,
                                    overwrite = cfg.collisionPolicy == CollisionPolicy.OVERWRITE,
                                    copyInsteadOfMove = cfg.copyInsteadOfMove,
                                    pruneParent = if (cfg.deleteEmptyFolders && !cfg.copyInsteadOfMove) file.parentFile else null,
                                    failVerb = "move"
                                )
                            }
                        }
                    }
                }
            }

            // Phase 2: Execute planned renames/moves in parallel whenever paths are disjoint (safe against chains/swaps)
            val sourceSet = HashSet<String>(plannedOps.size * 2)
            plannedOps.forEach { sourceSet += it.source.absolutePath.lowercase(Locale.ROOT) }
            val hasOverlap = plannedOps.any { it.target.absolutePath.lowercase(Locale.ROOT) in sourceSet }
            val execConcurrency = if (hasOverlap) 1 else BatchParallelExecutor.workerConcurrency

            BatchParallelExecutor.parallelForEachIndexed(plannedOps, concurrency = execConcurrency) { _, op ->
                try {
                    val ok = if (op.copyInsteadOfMove) {
                        BatchMediaMutator.safeCopy(op.source, op.target, overwrite = op.overwrite)
                    } else {
                        BatchMediaMutator.safeRenameOrMove(op.source, op.target, overwrite = op.overwrite)
                    }
                    if (ok) {
                        processedCount.incrementAndGet()
                        BatchMetadataExtractor.invalidateMetadataCache(op.source.absolutePath)
                        affectedPaths += op.source.absolutePath
                        affectedPaths += op.target.absolutePath
                        undoOps += BatchUndoOperation(op.source.absolutePath, op.target.absolutePath, wasCopy = op.copyInsteadOfMove)
                        op.pruneParent?.let { sourceDirsToPrune += it }
                    } else {
                        failedCount.incrementAndGet()
                        errors += "Failed to ${op.failVerb} ${op.source.name}"
                    }
                } catch (t: Throwable) {
                    failedCount.incrementAndGet()
                    errors += "${op.source.name}: ${t.message ?: "error"}"
                } finally {
                    reportProgress(op.source.name)
                }
            }
        } else {
            // Independent per-file mutations & SMB transfers run across the bounded parallel worker pool
            val execConcurrency = if (preset.actionType == BatchActionType.MOVE_COPY) 4 else BatchParallelExecutor.workerConcurrency
            BatchParallelExecutor.parallelForEachIndexed(sorted, concurrency = execConcurrency) { index, file ->
                val meta = metaMap[file.absolutePath] ?: BatchFileMetadata()
                try {
                    when (preset.actionType) {
                        BatchActionType.MOVE_COPY -> {
                            val cfg = preset.moveConfig
                            val remoteName = cfg.smbRemoteName.trim()
                            if (remoteName.isBlank()) {
                                skippedCount.incrementAndGet()
                            } else {
                                val dstFs = RcloneEngine.normalizeRemoteFs(remoteName)
                                val sub = cfg.smbRemotePath.trim('/')
                                val dstRemote = if (sub.isEmpty()) file.name else "$sub/${file.name}"
                                val srcFs = file.parentFile?.absolutePath ?: "/"
                                val transferResult = if (cfg.copyInsteadOfMove) {
                                    RcloneEngine.copyFile(context, srcFs, file.name, dstFs, dstRemote, async = false)
                                        .map { Unit }
                                } else {
                                    RcloneEngine.moveFile(context, srcFs, file.name, dstFs, dstRemote)
                                }
                                if (transferResult.isSuccess) {
                                    processedCount.incrementAndGet()
                                    if (!cfg.copyInsteadOfMove) BatchMetadataExtractor.invalidateMetadataCache(file.absolutePath)
                                    affectedPaths += file.absolutePath
                                    if (cfg.deleteEmptyFolders && !cfg.copyInsteadOfMove) {
                                        file.parentFile?.let { sourceDirsToPrune += it }
                                    }
                                } else {
                                    failedCount.incrementAndGet()
                                    errors += "SMB ${file.name}: ${transferResult.exceptionOrNull()?.message ?: "transfer failed"}"
                                }
                            }
                        }

                        BatchActionType.EXIF_EDIT -> {
                            if (BatchMediaMutator.applyExifEditToFile(file, preset.exifEditConfig)) {
                                processedCount.incrementAndGet()
                                BatchMetadataExtractor.invalidateMetadataCache(file.absolutePath)
                                affectedPaths += file.absolutePath
                            } else {
                                skippedCount.incrementAndGet()
                            }
                        }

                        BatchActionType.DATE_SHIFT -> {
                            val delta = preset.dateShiftConfig.totalDeltaMillis
                            if (delta == 0L) {
                                skippedCount.incrementAndGet()
                            } else {
                                val baseMs = meta.captureDateMillis ?: file.lastModified()
                                val newMs = (baseMs + delta).coerceAtLeast(0L)
                                if (BatchMediaMutator.writeDateToFile(file, newMs, writeExif = true, writeMtime = preset.dateShiftConfig.syncFileModifiedDate)) {
                                    processedCount.incrementAndGet()
                                    BatchMetadataExtractor.invalidateMetadataCache(file.absolutePath)
                                    affectedPaths += file.absolutePath
                                } else {
                                    failedCount.incrementAndGet()
                                    errors += "Date shift failed: ${file.name}"
                                }
                            }
                        }

                        BatchActionType.DATE_SET_INCREMENT -> {
                            val cfg = preset.dateSetIncrementConfig
                            val newMs = cfg.baseEpochMillis + (index.toLong() * cfg.stepMillis)
                            if (BatchMediaMutator.writeDateToFile(file, newMs, writeExif = true, writeMtime = cfg.syncFileModifiedDate)) {
                                processedCount.incrementAndGet()
                                BatchMetadataExtractor.invalidateMetadataCache(file.absolutePath)
                                affectedPaths += file.absolutePath
                            } else {
                                failedCount.incrementAndGet()
                                errors += "Set date failed: ${file.name}"
                            }
                        }

                        BatchActionType.PARSE_DATE_FROM_FILENAME -> {
                            val cfg = preset.filenameDateConfig
                            if (cfg.onlyIfExifMissing && meta.captureDateMillis != null) {
                                skippedCount.incrementAndGet()
                            } else {
                                val parsed = BatchFilenameDateParser.parse(file.name, cfg.customRegex, cfg.customDateFormat)
                                if (parsed == null) {
                                    skippedCount.incrementAndGet()
                                } else if (BatchMediaMutator.writeDateToFile(file, parsed.epochMillis, cfg.writeExifDate, cfg.writeFileModifiedDate)) {
                                    processedCount.incrementAndGet()
                                    BatchMetadataExtractor.invalidateMetadataCache(file.absolutePath)
                                    affectedPaths += file.absolutePath
                                } else {
                                    failedCount.incrementAndGet()
                                    errors += "Filename date write failed: ${file.name}"
                                }
                            }
                        }

                        BatchActionType.FIX_FILE_MODIFIED_DATE -> {
                            val exifMs = meta.captureDateMillis
                            if (exifMs == null || abs(file.lastModified() - exifMs) <= 2_000L) {
                                skippedCount.incrementAndGet()
                            } else if (file.setLastModified(exifMs)) {
                                processedCount.incrementAndGet()
                                BatchMetadataExtractor.invalidateMetadataCache(file.absolutePath)
                                affectedPaths += file.absolutePath
                            } else {
                                failedCount.incrementAndGet()
                                errors += "Could not set mtime: ${file.name}"
                            }
                        }

                        BatchActionType.GPX_GEOTAG -> {
                            val cfg = preset.gpxConfig
                            val hasGps = meta.latitude != null && meta.longitude != null
                            if (gpxPoints.isEmpty() || (hasGps && !cfg.overwriteExistingGps)) {
                                skippedCount.incrementAndGet()
                            } else {
                                val photoMs = meta.captureDateMillis ?: file.lastModified()
                                val match = BatchGpxEngine.matchTimestamp(
                                    points = gpxPoints,
                                    photoEpochMillis = photoMs,
                                    maxTimeGapSeconds = cfg.maxTimeGapSeconds,
                                    cameraTimezoneOffsetSeconds = cfg.cameraTimezoneOffsetSeconds,
                                    interpolate = cfg.interpolateTrackpoints
                                )
                                if (match == null) {
                                    skippedCount.incrementAndGet()
                                } else if (BatchMediaMutator.writeGpsToFile(file, match.latitude, match.longitude, match.altitudeMeters)) {
                                    processedCount.incrementAndGet()
                                    BatchMetadataExtractor.invalidateMetadataCache(file.absolutePath)
                                    affectedPaths += file.absolutePath
                                } else {
                                    failedCount.incrementAndGet()
                                    errors += "GPX write failed: ${file.name}"
                                }
                            }
                        }

                        BatchActionType.ADD_EXIF_THUMBNAILS -> {
                            when (BatchExifThumbnailInjector.addMissingThumbnail(context, file, preset.thumbnailConfig)) {
                                BatchExifThumbnailInjector.Outcome.ADDED -> {
                                    processedCount.incrementAndGet()
                                    BatchMetadataExtractor.invalidateMetadataCache(file.absolutePath)
                                    affectedPaths += file.absolutePath
                                }
                                BatchExifThumbnailInjector.Outcome.ALREADY_PRESENT,
                                BatchExifThumbnailInjector.Outcome.UNSUPPORTED_FORMAT -> skippedCount.incrementAndGet()
                                BatchExifThumbnailInjector.Outcome.FAILED -> {
                                    failedCount.incrementAndGet()
                                    errors += "Thumbnail embed failed: ${file.name}"
                                }
                            }
                        }

                        BatchActionType.OPTIMIZE_IMAGES -> {
                            val opt = BatchMediaMutator.optimizeImageFile(file, preset.optimizeConfig)
                            if (opt.succeeded) {
                                processedCount.incrementAndGet()
                                bytesSavedTotal.addAndGet(opt.bytesSaved)
                                affectedPaths += opt.outputPath
                                if (preset.optimizeConfig.replaceOriginal) {
                                    BatchMetadataExtractor.invalidateMetadataCache(file.absolutePath)
                                    affectedPaths += file.absolutePath
                                }
                            } else if (opt.skipped) {
                                skippedCount.incrementAndGet()
                            } else {
                                failedCount.incrementAndGet()
                                errors += "Optimize failed: ${file.name}"
                            }
                        }

                        else -> skippedCount.incrementAndGet()
                    }
                } catch (t: Throwable) {
                    failedCount.incrementAndGet()
                    errors += "${file.name}: ${t.message ?: "error"}"
                } finally {
                    reportProgress(file.name)
                }
            }
        }

        val processed = processedCount.get()
        val skipped = skippedCount.get()
        val failed = failedCount.get()
        val bytesSaved = bytesSavedTotal.get()

        // Delete empty source folders if requested
        sourceDirsToPrune.forEach { dir ->
            runCatching {
                if (dir.isDirectory && dir.listFiles()?.isEmpty() == true) {
                    dir.delete()
                }
            }
        }

        // Push undo batch if any file renames/moves occurred
        val undoBatchId = if (undoOps.isNotEmpty()) {
            val batch = BatchUndoBatch(label = preset.name, operations = undoOps.toList())
            BatchOrganizerStore.pushUndoBatch(context, batch)
            batch.id
        } else null

        val distinctAffected = affectedPaths.distinct()
        if (distinctAffected.isNotEmpty()) {
            FileExplorerEngine.notifyMediaScanner(context, distinctAffected)
        }

        val duration = System.currentTimeMillis() - startMs
        val result = BatchExecutionResult(
            title = preset.name,
            actionType = preset.actionType,
            totalScanned = candidates.size,
            processed = processed,
            skipped = skipped,
            failed = failed,
            bytesSaved = bytesSaved,
            undoBatchId = undoBatchId,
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
                summary = "${preset.actionType.shortLabel}: $processed done, $skipped skipped, $failed failed"
            )
        )

        BatchOrganizerConstants.sendFinishedBroadcast(
            context = context,
            actionType = preset.actionType.name,
            presetName = preset.name,
            processed = processed,
            failed = failed
        )

        result
    }

    suspend fun executeWorkflow(
        context: Context,
        workflow: BatchWorkflow,
        overrideFolders: List<String> = emptyList(),
        trigger: String = "Manual",
        onStepProgress: ((stepIndex: Int, totalSteps: Int, stepName: String) -> Unit)? = null
    ): BatchExecutionResult = withContext(Dispatchers.IO) {
        BatchOrganizerStore.ensureLoaded(context)
        val presets = workflow.presetIds.mapNotNull { id ->
            BatchOrganizerStore.presets.value.firstOrNull { it.id == id }
        }
        val startMs = System.currentTimeMillis()
        var totalScanned = 0
        var totalProcessed = 0
        var totalSkipped = 0
        var totalFailed = 0
        var totalSaved = 0L
        val allErrors = ArrayList<String>()
        val allAffected = ArrayList<String>()

        presets.forEachIndexed { idx, preset ->
            coroutineContext.ensureActive()
            onStepProgress?.invoke(idx + 1, presets.size, preset.name)
            val stepRes = executePreset(
                context = context,
                preset = preset,
                overrideFolders = overrideFolders,
                trigger = "$trigger (${workflow.name})"
            )
            totalScanned += stepRes.totalScanned
            totalProcessed += stepRes.processed
            totalSkipped += stepRes.skipped
            totalFailed += stepRes.failed
            totalSaved += stepRes.bytesSaved
            allErrors += stepRes.errors
            allAffected += stepRes.affectedPaths
        }

        BatchOrganizerStore.markWorkflowRun(context, workflow.id)
        BatchOrganizerConstants.sendFinishedBroadcast(
            context = context,
            actionType = "WORKFLOW",
            presetName = workflow.name,
            processed = totalProcessed,
            failed = totalFailed
        )

        BatchExecutionResult(
            title = workflow.name,
            actionType = null,
            totalScanned = totalScanned,
            processed = totalProcessed,
            skipped = totalSkipped,
            failed = totalFailed,
            bytesSaved = totalSaved,
            errors = allErrors.toList(),
            affectedPaths = allAffected.distinct(),
            durationMillis = System.currentTimeMillis() - startMs
        )
    }

    suspend fun executeManualReview(
        context: Context,
        items: List<BatchPreviewItem>
    ): BatchExecutionResult = withContext(Dispatchers.IO) {
        val startMs = System.currentTimeMillis()
        var processed = 0
        var skipped = 0
        var failed = 0
        val errors = ArrayList<String>()
        val affected = ArrayList<String>()
        val undoOps = ArrayList<BatchUndoOperation>()

        for (item in items) {
            coroutineContext.ensureActive()
            val src = File(item.sourcePath)
            if (!src.exists()) {
                skipped++
                continue
            }
            if (item.markedForDelete) {
                if (src.delete()) {
                    processed++
                    affected += src.absolutePath
                } else {
                    failed++
                    errors += "Delete failed: ${src.name}"
                }
            } else if (item.targetName.isNotBlank() && item.targetName != src.name) {
                val safeName = BatchTokenFormatter.sanitizeFileNamePart(item.targetName)
                val dst = File(src.parentFile ?: File("/"), safeName)
                if (dst.exists() && dst.absolutePath != src.absolutePath) {
                    failed++
                    errors += "Already exists: $safeName"
                } else if (BatchMediaMutator.safeRenameOrMove(src, dst, overwrite = false)) {
                    processed++
                    affected += src.absolutePath
                    affected += dst.absolutePath
                    undoOps += BatchUndoOperation(src.absolutePath, dst.absolutePath)
                } else {
                    failed++
                    errors += "Rename failed: ${src.name}"
                }
            } else {
                skipped++
            }
        }

        val undoId = if (undoOps.isNotEmpty()) {
            val batch = BatchUndoBatch(label = "Manual Review", operations = undoOps)
            BatchOrganizerStore.pushUndoBatch(context, batch)
            batch.id
        } else null

        if (affected.isNotEmpty()) {
            FileExplorerEngine.notifyMediaScanner(context, affected.distinct())
        }

        val res = BatchExecutionResult(
            title = "Manual Review",
            actionType = BatchActionType.MANUAL_REVIEW,
            totalScanned = items.size,
            processed = processed,
            skipped = skipped,
            failed = failed,
            undoBatchId = undoId,
            errors = errors,
            affectedPaths = affected.distinct(),
            durationMillis = System.currentTimeMillis() - startMs
        )
        BatchOrganizerStore.appendRunLog(
            context,
            BatchRunLogEntry(
                trigger = "Manual",
                title = "Manual Rename & Delete",
                processed = processed,
                skipped = skipped,
                failed = failed,
                summary = "$processed applied, $skipped unchanged, $failed failed"
            )
        )
        res
    }

    suspend fun undoBatch(context: Context, batch: BatchUndoBatch): BatchExecutionResult = withContext(Dispatchers.IO) {
        var restored = 0
        var failed = 0
        val affected = ArrayList<String>()
        val errors = ArrayList<String>()

        for (op in batch.operations.asReversed()) {
            val current = File(op.toPath)
            val original = File(op.fromPath)
            if (op.wasCopy) {
                if (current.exists() && current.delete()) {
                    restored++
                    affected += current.absolutePath
                } else {
                    failed++
                }
            } else {
                original.parentFile?.mkdirs()
                if (current.exists() && !original.exists() && BatchMediaMutator.safeRenameOrMove(current, original, overwrite = false)) {
                    restored++
                    affected += current.absolutePath
                    affected += original.absolutePath
                } else {
                    failed++
                    errors += "Could not restore ${original.name}"
                }
            }
        }

        BatchOrganizerStore.removeUndoBatch(context, batch.id)
        if (affected.isNotEmpty()) {
            FileExplorerEngine.notifyMediaScanner(context, affected.distinct())
        }
        BatchExecutionResult(
            title = "Undo: ${batch.label}",
            actionType = null,
            totalScanned = batch.operations.size,
            processed = restored,
            skipped = 0,
            failed = failed,
            errors = errors,
            affectedPaths = affected.distinct()
        )
    }
}
