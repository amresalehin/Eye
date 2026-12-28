package com.amresalehin.emregallery.studio.batchorganizer

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.coroutineContext
import kotlin.math.abs

/**
 * Generates dry-run preview lists for local and remote batch presets without mutating files.
 */
object BatchPreviewPlanner {

    suspend fun previewPreset(
        context: Context,
        preset: BatchPreset,
        overrideFolders: List<String> = emptyList(),
        explicitFilePaths: List<String> = emptyList(),
        maxPreviewItems: Int = 500
    ): List<BatchPreviewItem> = withContext(Dispatchers.IO) {
        if (preset.sourceType == BatchSourceType.SMB_REMOTE && explicitFilePaths.isEmpty() && overrideFolders.isEmpty()) {
            return@withContext BatchRemoteExecutor.previewRemotePreset(context, preset, maxPreviewItems)
        }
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

        val claimedTargets = HashSet<String>()
        val previews = ArrayList<BatchPreviewItem>(minOf(sorted.size, maxPreviewItems))

        sorted.take(maxPreviewItems).forEachIndexed { index, file ->
            coroutineContext.ensureActive()
            val meta = metaMap[file.absolutePath] ?: BatchFileMetadata()
            val item = buildPreviewItem(
                file = file,
                index = index,
                preset = preset,
                meta = meta,
                gpxPoints = gpxPoints,
                claimedTargets = claimedTargets
            )
            previews += item
        }
        previews
    }

    private fun buildPreviewItem(
        file: File,
        index: Int,
        preset: BatchPreset,
        meta: BatchFileMetadata,
        gpxPoints: List<BatchGpxEngine.GpxPoint>,
        claimedTargets: MutableSet<String>
    ): BatchPreviewItem {
        val parent = file.parentFile ?: File("/")
        return when (preset.actionType) {
            BatchActionType.RENAME -> {
                val cfg = preset.renameConfig
                val counter = cfg.counterStart + (index * cfg.counterStep)
                val targetName = BatchTokenFormatter.formatRenameTarget(
                    originalName = file.name,
                    parentFolderName = parent.name,
                    fileLastModifiedMillis = file.lastModified(),
                    metadata = meta,
                    config = cfg,
                    counterValue = counter
                )
                val resolvedTarget = BatchMediaMutator.resolveCollision(File(parent, targetName), file, cfg.collisionPolicy, claimedTargets)
                val changed = resolvedTarget != null && resolvedTarget.absolutePath != file.absolutePath
                BatchPreviewItem(
                    sourcePath = file.absolutePath,
                    sourceName = file.name,
                    targetPath = resolvedTarget?.absolutePath ?: file.absolutePath,
                    targetName = resolvedTarget?.name ?: file.name,
                    actionSummary = if (changed) "Rename" else "Unchanged",
                    willChange = changed,
                    hasConflict = resolvedTarget == null,
                    warning = if (resolvedTarget == null) "Skipped (collision)" else null
                )
            }

            BatchActionType.ORGANIZE -> {
                val cfg = preset.organizeConfig
                val relDir = BatchTokenFormatter.formatFolderPath(
                    template = cfg.folderTemplate,
                    originalName = file.name,
                    parentFolderName = parent.name,
                    fileLastModifiedMillis = file.lastModified(),
                    metadata = meta,
                    fallbackFolder = cfg.missingMetadataFallback
                )
                val baseRoot = if (cfg.destinationRoot.isNotBlank()) File(cfg.destinationRoot) else parent
                val targetDir = File(baseRoot, relDir)
                val resolved = BatchMediaMutator.resolveCollision(File(targetDir, file.name), file, cfg.collisionPolicy, claimedTargets)
                val changed = resolved != null && resolved.absolutePath != file.absolutePath
                BatchPreviewItem(
                    sourcePath = file.absolutePath,
                    sourceName = file.name,
                    targetPath = resolved?.absolutePath ?: file.absolutePath,
                    targetName = "$relDir/${resolved?.name ?: file.name}",
                    actionSummary = if (cfg.copyInsteadOfMove) "Copy to $relDir" else "Move to $relDir",
                    willChange = changed,
                    hasConflict = resolved == null
                )
            }

            BatchActionType.MOVE_COPY -> {
                val cfg = preset.moveConfig
                if (cfg.destinationType == DestinationStorageType.SMB_REMOTE) {
                    val destLabel = "${cfg.smbRemoteName}:${cfg.smbRemotePath.trim('/')}/${file.name}"
                    BatchPreviewItem(
                        sourcePath = file.absolutePath,
                        sourceName = file.name,
                        targetPath = destLabel,
                        targetName = destLabel,
                        actionSummary = if (cfg.copyInsteadOfMove) "Copy to SMB" else "Move to SMB",
                        willChange = cfg.smbRemoteName.isNotBlank(),
                        warning = if (cfg.smbRemoteName.isBlank()) "Select an SMB remote" else null
                    )
                } else {
                    val dstDir = File(cfg.localDestinationPath)
                    val resolved = if (cfg.localDestinationPath.isNotBlank()) {
                        BatchMediaMutator.resolveCollision(File(dstDir, file.name), file, cfg.collisionPolicy, claimedTargets)
                    } else null
                    val changed = resolved != null && resolved.absolutePath != file.absolutePath
                    BatchPreviewItem(
                        sourcePath = file.absolutePath,
                        sourceName = file.name,
                        targetPath = resolved?.absolutePath ?: file.absolutePath,
                        targetName = resolved?.absolutePath ?: file.name,
                        actionSummary = if (cfg.copyInsteadOfMove) "Copy" else "Move",
                        willChange = changed,
                        warning = if (cfg.localDestinationPath.isBlank()) "Select destination folder" else null
                    )
                }
            }

            BatchActionType.EXIF_EDIT -> {
                val editable = file.extension.lowercase(Locale.ROOT) in BatchOrganizerConstants.EXIF_WRITABLE_EXTENSIONS
                BatchPreviewItem(
                    sourcePath = file.absolutePath,
                    sourceName = file.name,
                    targetPath = file.absolutePath,
                    targetName = file.name,
                    actionSummary = if (editable) "Update EXIF" else "Unsupported format",
                    willChange = editable
                )
            }

            BatchActionType.DATE_SHIFT -> {
                val baseMs = meta.captureDateMillis ?: file.lastModified()
                val shiftedMs = baseMs + preset.dateShiftConfig.totalDeltaMillis
                val label = BatchMetadataExtractor.formatDisplayDate(shiftedMs)
                BatchPreviewItem(
                    sourcePath = file.absolutePath,
                    sourceName = file.name,
                    targetPath = file.absolutePath,
                    targetName = label,
                    actionSummary = "Shift → $label",
                    willChange = preset.dateShiftConfig.totalDeltaMillis != 0L
                )
            }

            BatchActionType.DATE_SET_INCREMENT -> {
                val cfg = preset.dateSetIncrementConfig
                val targetMs = cfg.baseEpochMillis + (index.toLong() * cfg.stepMillis)
                val label = BatchMetadataExtractor.formatDisplayDate(targetMs)
                BatchPreviewItem(
                    sourcePath = file.absolutePath,
                    sourceName = file.name,
                    targetPath = file.absolutePath,
                    targetName = label,
                    actionSummary = "Set → $label",
                    willChange = true
                )
            }

            BatchActionType.PARSE_DATE_FROM_FILENAME -> {
                val cfg = preset.filenameDateConfig
                val parsed = BatchFilenameDateParser.parse(file.name, cfg.customRegex, cfg.customDateFormat)
                val skipExisting = cfg.onlyIfExifMissing && meta.captureDateMillis != null
                val willChange = parsed != null && !skipExisting
                BatchPreviewItem(
                    sourcePath = file.absolutePath,
                    sourceName = file.name,
                    targetPath = file.absolutePath,
                    targetName = parsed?.let { BatchMetadataExtractor.formatDisplayDate(it.epochMillis) } ?: "No date in filename",
                    actionSummary = when {
                        skipExisting -> "Has EXIF date (skip)"
                        parsed != null -> "${parsed.matchedPattern} → ${BatchMetadataExtractor.formatDisplayDate(parsed.epochMillis)}"
                        else -> "No pattern matched"
                    },
                    willChange = willChange
                )
            }

            BatchActionType.FIX_FILE_MODIFIED_DATE -> {
                val exifMs = meta.captureDateMillis
                val diffMs = if (exifMs != null) abs(file.lastModified() - exifMs) else 0L
                val needsFix = exifMs != null && diffMs > 2_000L
                BatchPreviewItem(
                    sourcePath = file.absolutePath,
                    sourceName = file.name,
                    targetPath = file.absolutePath,
                    targetName = exifMs?.let(BatchMetadataExtractor::formatDisplayDate) ?: "No EXIF date",
                    actionSummary = when {
                        exifMs == null -> "No EXIF date"
                        needsFix -> "Fix mtime → ${BatchMetadataExtractor.formatDisplayDate(exifMs)}"
                        else -> "Already synced"
                    },
                    willChange = needsFix
                )
            }

            BatchActionType.GPX_GEOTAG -> {
                val cfg = preset.gpxConfig
                val hasGps = meta.latitude != null && meta.longitude != null
                val photoMs = meta.captureDateMillis ?: file.lastModified()
                val match = if (gpxPoints.isNotEmpty() && (cfg.overwriteExistingGps || !hasGps)) {
                    BatchGpxEngine.matchTimestamp(
                        points = gpxPoints,
                        photoEpochMillis = photoMs,
                        maxTimeGapSeconds = cfg.maxTimeGapSeconds,
                        cameraTimezoneOffsetSeconds = cfg.cameraTimezoneOffsetSeconds,
                        interpolate = cfg.interpolateTrackpoints
                    )
                } else null
                BatchPreviewItem(
                    sourcePath = file.absolutePath,
                    sourceName = file.name,
                    targetPath = file.absolutePath,
                    targetName = match?.let { String.format(Locale.US, "%.5f, %.5f", it.latitude, it.longitude) } ?: "No GPX match",
                    actionSummary = when {
                        hasGps && !cfg.overwriteExistingGps -> "Already has GPS"
                        match != null -> String.format(Locale.US, "GPS %.4f, %.4f", match.latitude, match.longitude)
                        gpxPoints.isEmpty() -> "Select a .gpx file"
                        else -> "Outside GPX time window"
                    },
                    willChange = match != null
                )
            }

            BatchActionType.ADD_EXIF_THUMBNAILS -> {
                val isJpg = BatchExifThumbnailInjector.isJpegFile(file)
                val needsThumb = isJpg && (!preset.thumbnailConfig.onlyWhenMissing || !meta.hasThumbnail)
                BatchPreviewItem(
                    sourcePath = file.absolutePath,
                    sourceName = file.name,
                    targetPath = file.absolutePath,
                    targetName = file.name,
                    actionSummary = when {
                        !isJpg -> "JPEG only"
                        needsThumb -> "Embed ${preset.thumbnailConfig.maxDimensionPx}px thumbnail"
                        else -> "Thumbnail present"
                    },
                    willChange = needsThumb
                )
            }

            BatchActionType.OPTIMIZE_IMAGES -> {
                val cfg = preset.optimizeConfig
                val isImg = file.extension.lowercase(Locale.ROOT) in BatchOrganizerConstants.IMAGE_EXTENSIONS
                val outName = "${file.nameWithoutExtension}.${cfg.format.extension}"
                BatchPreviewItem(
                    sourcePath = file.absolutePath,
                    sourceName = file.name,
                    targetPath = file.absolutePath,
                    targetName = outName,
                    actionSummary = if (isImg) "${cfg.format.label} Q${cfg.quality} (${cfg.maxWidthPx}px)" else "Not an image",
                    willChange = isImg
                )
            }

            BatchActionType.MANUAL_REVIEW -> BatchPreviewItem(
                sourcePath = file.absolutePath,
                sourceName = file.name,
                targetPath = file.absolutePath,
                targetName = file.name,
                actionSummary = "Review",
                willChange = false
            )
        }
    }
}
