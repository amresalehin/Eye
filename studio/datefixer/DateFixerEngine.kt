package com.amresalehin.emregallery.studio.datefixer

import android.content.Context
import android.os.Environment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Collections
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

/**
 * High-speed parallel execution, scanning, preview, and undo engine for Emre Date Fixer.
 *
 * Performance architecture:
 * - Parallel bounded coroutine workers (4–8 threads) for scanning, metadata extraction, writes, and undo.
 * - Single-invocation batched Phil Harvey ExifTool reads (250-file chunks) for RAW/video fallbacks.
 * - Zero-copy `FileChannel.transferTo` for Creation Date Order rewrites with zero artificial sleep.
 * - Single batched `ContentResolver.applyBatch` + single `MediaScannerConnection.scanFile` per run.
 */
object DateFixerEngine {

    private val IMAGE_EXTS = setOf(
        "jpg", "jpeg", "png", "webp", "heic", "heif", "gif", "bmp", "tif", "tiff",
        "dng", "arw", "cr2", "cr3", "nef", "orf", "rw2", "raf", "pef", "srw", "avif", "jxl"
    )
    private val VIDEO_EXTS = setOf(
        "mp4", "mov", "m4v", "3gp", "mkv", "avi", "webm", "mts", "m2ts", "flv", "wmv"
    )
    private val PDF_EXTS = setOf("pdf")

    private val displayDateSdf = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
    }

    fun detectWhatsAppFolders(storageRoot: File = defaultStorageRoot()): List<File> {
        val candidates = listOf(
            File(storageRoot, "Android/media/com.whatsapp/WhatsApp/Media"),
            File(storageRoot, "WhatsApp/Media"),
            File(storageRoot, "Android/media/com.whatsapp.w4b/WhatsApp Business/Media"),
            File(storageRoot, "WhatsApp Business/Media")
        )
        return candidates.filter { it.isDirectory && it.canRead() }
    }

    fun defaultStorageRoot(): File {
        return runCatching { Environment.getExternalStorageDirectory() }
            .getOrNull()
            ?: File("/storage/emulated/0")
    }

    /**
     * Collects candidate files from [paths] (folders or individual files) applying [filter].
     */
    fun scanFiles(
        paths: List<String>,
        filter: DateFixerFilterConfig = DateFixerFilterConfig()
    ): List<File> {
        val includeRegex = compileGlobOrRegex(filter.includePattern)
        val excludeRegex = compileGlobOrRegex(filter.excludePattern)
        val excludedDirs = filter.excludeFolderNames.map { it.lowercase(Locale.ROOT) }.toSet()
        val seen = HashSet<String>(512)
        val result = ArrayList<File>(512)

        fun acceptsFile(file: File): Boolean {
            if (!file.isFile || !file.canRead()) return false
            val name = file.name
            if (name.startsWith(".")) return false
            val ext = file.extension.lowercase(Locale.ROOT)
            val typeOk = when {
                ext in IMAGE_EXTS -> filter.includeImages
                ext in VIDEO_EXTS -> filter.includeVideos
                ext in PDF_EXTS -> filter.includePdfs
                else -> filter.includeOtherFiles
            }
            if (!typeOk) return false
            if (includeRegex != null && !includeRegex.containsMatchIn(name)) return false
            if (excludeRegex != null && excludeRegex.containsMatchIn(name)) return false
            return true
        }

        fun visit(node: File, depth: Int) {
            if (!node.exists()) return
            if (node.isFile) {
                if (acceptsFile(node) && seen.add(node.absolutePath)) {
                    result.add(node)
                }
                return
            }
            if (!node.isDirectory) return
            if (depth > 0 && node.name.lowercase(Locale.ROOT) in excludedDirs) return
            val children = node.listFiles() ?: return
            for (child in children) {
                if (child.isDirectory) {
                    if (filter.recursive) visit(child, depth + 1)
                } else if (acceptsFile(child) && seen.add(child.absolutePath)) {
                    result.add(child)
                }
            }
        }

        paths.forEach { p -> visit(File(p), 0) }
        result.sortBy { it.name.lowercase(Locale.ROOT) }
        return result
    }

    /**
     * Guided Date Correction Assistant using parallel batch metadata extraction.
     */
    suspend fun runAssistantScan(
        context: Context,
        paths: List<String>,
        filter: DateFixerFilterConfig = DateFixerFilterConfig(),
        filenameConfig: FilenameParseConfig = FilenameParseConfig(),
        onProgress: ((Int, Int) -> Unit)? = null
    ): AssistantScanReport = withContext(Dispatchers.IO) {
        val files = scanFiles(paths, filter)
        if (files.isEmpty()) {
            onProgress?.invoke(0, 0)
            return@withContext AssistantScanReport()
        }

        val metaMap = DateFixerMetadataEngine.readCaptureDatesBatch(
            context = context,
            files = files,
            useExifTool = filter.useExifTool,
            onProgress = onProgress
        )

        var metadataFixable = 0
        var whatsappFixable = 0
        var filenameFixable = 0
        var alreadyCorrect = 0
        var unresolvable = 0
        val previews = ArrayList<DateFixerPreviewItem>(files.size)
        val minDeltaMs = filter.minDeltaSeconds * 1_000L

        for (file in files) {
            val beforeMs = file.lastModified()

            // Stage 1: Metadata
            val meta = metaMap[file.absolutePath]
            if (meta != null) {
                val delta = abs(meta.epochMillis - beforeMs)
                val needsFix = delta >= minDeltaMs
                if (needsFix) metadataFixable++ else alreadyCorrect++
                previews += DateFixerPreviewItem(
                    filePath = file.absolutePath,
                    displayName = file.name,
                    beforeEpochMillis = beforeMs,
                    afterEpochMillis = meta.epochMillis,
                    sourceKind = meta.sourceKind,
                    matchedDetail = meta.tagName,
                    selected = needsFix,
                    willWriteMetadata = false
                )
                continue
            }

            // Stage 2: WhatsApp
            val wa = DateFixerFilenameParser.parseWhatsApp(file.name)
            if (wa != null) {
                val delta = abs(wa.epochMillis - beforeMs)
                val needsFix = delta >= minDeltaMs || filter.writeMetadataTags
                if (needsFix) whatsappFixable++ else alreadyCorrect++
                previews += DateFixerPreviewItem(
                    filePath = file.absolutePath,
                    displayName = file.name,
                    beforeEpochMillis = beforeMs,
                    afterEpochMillis = wa.epochMillis,
                    sourceKind = DateSourceKind.WHATSAPP,
                    matchedDetail = wa.patternName,
                    selected = needsFix,
                    willWriteMetadata = filter.writeMetadataTags
                )
                continue
            }

            // Stage 3: Multi-format filename
            val parsed = DateFixerFilenameParser.parse(file.name, filenameConfig)
            if (parsed != null) {
                val delta = abs(parsed.epochMillis - beforeMs)
                val needsFix = delta >= minDeltaMs
                if (needsFix) filenameFixable++ else alreadyCorrect++
                previews += DateFixerPreviewItem(
                    filePath = file.absolutePath,
                    displayName = file.name,
                    beforeEpochMillis = beforeMs,
                    afterEpochMillis = parsed.epochMillis,
                    sourceKind = parsed.sourceKind,
                    matchedDetail = parsed.patternName,
                    selected = needsFix,
                    willWriteMetadata = filenameConfig.writeMetadata
                )
                continue
            }

            unresolvable++
            previews += DateFixerPreviewItem(
                filePath = file.absolutePath,
                displayName = file.name,
                beforeEpochMillis = beforeMs,
                afterEpochMillis = null,
                sourceKind = DateSourceKind.NONE,
                matchedDetail = "No metadata or filename date",
                selected = false
            )
        }

        AssistantScanReport(
            totalFiles = files.size,
            metadataFixable = metadataFixable,
            whatsappFixable = whatsappFixable,
            filenameFixable = filenameFixable,
            alreadyCorrect = alreadyCorrect,
            unresolvable = unresolvable,
            previewItems = previews
        )
    }

    /**
     * Mode 1: Parallel batch preview fixing dates using EXIF / QuickTime / XMP / PDF / ExifTool.
     */
    suspend fun previewMetadataFix(
        context: Context,
        paths: List<String>,
        filter: DateFixerFilterConfig = DateFixerFilterConfig(),
        onProgress: ((Int, Int) -> Unit)? = null
    ): List<DateFixerPreviewItem> = withContext(Dispatchers.IO) {
        val files = scanFiles(paths, filter)
        if (files.isEmpty()) return@withContext emptyList()
        val metaMap = DateFixerMetadataEngine.readCaptureDatesBatch(
            context = context,
            files = files,
            useExifTool = filter.useExifTool,
            onProgress = onProgress
        )
        val minDeltaMs = filter.minDeltaSeconds * 1_000L
        files.map { file ->
            val beforeMs = file.lastModified()
            val meta = metaMap[file.absolutePath]
            val needsFix = meta != null && abs(meta.epochMillis - beforeMs) >= minDeltaMs
            DateFixerPreviewItem(
                filePath = file.absolutePath,
                displayName = file.name,
                beforeEpochMillis = beforeMs,
                afterEpochMillis = meta?.epochMillis,
                sourceKind = meta?.sourceKind ?: DateSourceKind.NONE,
                matchedDetail = meta?.tagName ?: "No metadata date",
                selected = needsFix,
                willWriteMetadata = false
            )
        }
    }

    /**
     * Mode 2: Preview parsing dates from filenames (single or multi-format + custom patterns).
     */
    suspend fun previewFilenameFix(
        context: Context,
        paths: List<String>,
        filter: DateFixerFilterConfig = DateFixerFilterConfig(),
        config: FilenameParseConfig = FilenameParseConfig(),
        onProgress: ((Int, Int) -> Unit)? = null
    ): List<DateFixerPreviewItem> = withContext(Dispatchers.IO) {
        val files = scanFiles(paths, filter)
        if (files.isEmpty()) return@withContext emptyList()
        val existingMetaMap = if (filter.onlyMissingExif) {
            DateFixerMetadataEngine.readCaptureDatesBatch(context, files, filter.useExifTool, onProgress)
        } else emptyMap()
        val minDeltaMs = filter.minDeltaSeconds * 1_000L
        val out = files.map { file ->
            val beforeMs = file.lastModified()
            val existingMeta = existingMetaMap[file.absolutePath]
            if (filter.onlyMissingExif && existingMeta != null) {
                return@map DateFixerPreviewItem(
                    filePath = file.absolutePath,
                    displayName = file.name,
                    beforeEpochMillis = beforeMs,
                    afterEpochMillis = null,
                    sourceKind = existingMeta.sourceKind,
                    matchedDetail = "Skipped (has metadata)",
                    selected = false
                )
            }
            val parsed = DateFixerFilenameParser.parse(file.name, config)
            val needsFix = parsed != null && (abs(parsed.epochMillis - beforeMs) >= minDeltaMs || config.writeMetadata)
            DateFixerPreviewItem(
                filePath = file.absolutePath,
                displayName = file.name,
                beforeEpochMillis = beforeMs,
                afterEpochMillis = parsed?.epochMillis,
                sourceKind = parsed?.sourceKind ?: DateSourceKind.NONE,
                matchedDetail = parsed?.patternName ?: "No pattern match",
                selected = needsFix,
                willWriteMetadata = config.writeMetadata && parsed != null
            )
        }
        onProgress?.invoke(files.size, files.size)
        out
    }

    /**
     * Mode 3: WhatsApp one-click fix preview (instant filename scan, injects EXIF/QuickTime on apply).
     */
    suspend fun previewWhatsAppFix(
        paths: List<String>,
        filter: DateFixerFilterConfig = DateFixerFilterConfig(),
        injectMetadata: Boolean = true,
        onProgress: ((Int, Int) -> Unit)? = null
    ): List<DateFixerPreviewItem> = withContext(Dispatchers.IO) {
        val effectivePaths = paths.ifEmpty { detectWhatsAppFolders().map { it.absolutePath } }
        val files = scanFiles(effectivePaths, filter)
        val out = files.mapNotNull { file ->
            val wa = DateFixerFilenameParser.parseWhatsApp(file.name) ?: return@mapNotNull null
            DateFixerPreviewItem(
                filePath = file.absolutePath,
                displayName = file.name,
                beforeEpochMillis = file.lastModified(),
                afterEpochMillis = wa.epochMillis,
                sourceKind = DateSourceKind.WHATSAPP,
                matchedDetail = wa.patternName,
                selected = true,
                willWriteMetadata = injectMetadata
            )
        }
        onProgress?.invoke(files.size, files.size)
        out
    }

    /**
     * Mode 4: Edit dates manually (single date, step-by-step increment, time offset, or one-by-one).
     */
    suspend fun previewManualEdit(
        paths: List<String>,
        filter: DateFixerFilterConfig = DateFixerFilterConfig(),
        config: ManualEditConfig
    ): List<DateFixerPreviewItem> = withContext(Dispatchers.IO) {
        val scanned = scanFiles(paths, filter)
        val sorted = if (config.sortByNameAscending) {
            scanned.sortedBy { it.name.lowercase(Locale.ROOT) }
        } else {
            scanned.sortedBy { it.lastModified() }
        }
        sorted.mapIndexed { index, file ->
            val beforeMs = file.lastModified()
            val afterMs = computeManualTargetEpoch(beforeMs, index, config)
            val detail = when (config.mode) {
                ManualEditMode.SINGLE_DATE -> "Set single date"
                ManualEditMode.INCREMENT_STEP -> "+${index * config.stepAmount} ${config.stepUnit.label.lowercase(Locale.ROOT)}"
                ManualEditMode.TIME_OFFSET -> formatOffsetSummary(config)
                ManualEditMode.ONE_BY_ONE -> "Edit individually"
            }
            DateFixerPreviewItem(
                filePath = file.absolutePath,
                displayName = file.name,
                beforeEpochMillis = beforeMs,
                afterEpochMillis = afterMs,
                sourceKind = DateSourceKind.MANUAL,
                matchedDetail = detail,
                selected = true,
                willWriteMetadata = config.writeMetadata
            )
        }
    }

    fun computeManualTargetEpoch(beforeEpochMillis: Long, index: Int, config: ManualEditConfig): Long {
        return when (config.mode) {
            ManualEditMode.SINGLE_DATE -> config.baseEpochMillis
            ManualEditMode.INCREMENT_STEP -> config.baseEpochMillis + (index.toLong() * config.stepAmount * config.stepUnit.millisPerUnit)
            ManualEditMode.TIME_OFFSET -> {
                val cal = Calendar.getInstance().apply {
                    timeInMillis = beforeEpochMillis
                    add(Calendar.YEAR, config.offsetYears)
                    add(Calendar.MONTH, config.offsetMonths)
                    add(Calendar.DAY_OF_MONTH, config.offsetDays)
                    add(Calendar.HOUR_OF_DAY, config.offsetHours)
                    add(Calendar.MINUTE, config.offsetMinutes)
                    add(Calendar.SECOND, config.offsetSeconds)
                }
                cal.timeInMillis
            }
            ManualEditMode.ONE_BY_ONE -> beforeEpochMillis
        }
    }

    /**
     * Mode 5: Parallel batch UTC Date Conversion preview.
     */
    suspend fun previewUtcConversion(
        context: Context,
        paths: List<String>,
        filter: DateFixerFilterConfig = DateFixerFilterConfig(),
        config: UtcConversionConfig = UtcConversionConfig(),
        onProgress: ((Int, Int) -> Unit)? = null
    ): List<DateFixerPreviewItem> = withContext(Dispatchers.IO) {
        val files = scanFiles(paths, filter)
        if (files.isEmpty()) return@withContext emptyList()
        val metaMap = DateFixerMetadataEngine.readCaptureDatesBatch(
            context = context,
            files = files,
            useExifTool = config.useExifTool,
            onProgress = onProgress
        )
        val minDeltaMs = filter.minDeltaSeconds * 1_000L
        files.map { file ->
            val beforeMs = file.lastModified()
            val utc = DateFixerMetadataEngine.computeUtcDateFromExtracted(metaMap[file.absolutePath], config)
            val needsFix = utc != null && abs(utc.utcEpochMillis - beforeMs) >= minDeltaMs
            DateFixerPreviewItem(
                filePath = file.absolutePath,
                displayName = file.name,
                beforeEpochMillis = beforeMs,
                afterEpochMillis = utc?.utcEpochMillis,
                sourceKind = utc?.sourceKind ?: DateSourceKind.NONE,
                matchedDetail = utc?.detail ?: "No EXIF/GPS timezone info",
                selected = needsFix,
                willWriteMetadata = config.updateExifOffsetTag && utc?.resolvedOffset != null,
                timezoneOffset = utc?.resolvedOffset
            )
        }
    }

    /**
     * Mode 6: Parallel batch Fix Creation Date Order preview.
     */
    suspend fun previewCreationOrder(
        context: Context,
        paths: List<String>,
        filter: DateFixerFilterConfig = DateFixerFilterConfig(),
        config: CreationOrderConfig = CreationOrderConfig(),
        onProgress: ((Int, Int) -> Unit)? = null
    ): List<DateFixerPreviewItem> = withContext(Dispatchers.IO) {
        val files = scanFiles(paths, filter)
        if (files.isEmpty()) return@withContext emptyList()
        val metaMap = if (config.useMetadataDateIfAvailable) {
            DateFixerMetadataEngine.readCaptureDatesBatch(context, files, filter.useExifTool, onProgress)
        } else {
            onProgress?.invoke(files.size, files.size)
            emptyMap()
        }
        val resolved = files.map { file ->
            val sortMs = metaMap[file.absolutePath]?.epochMillis ?: file.lastModified()
            file to sortMs
        }
        val ordered = when (config.direction) {
            CreationOrderDirection.OLDEST_FIRST -> resolved.sortedBy { it.second }
            CreationOrderDirection.NEWEST_FIRST -> resolved.sortedByDescending { it.second }
        }
        ordered.mapIndexed { idx, (file, sortEpoch) ->
            DateFixerPreviewItem(
                filePath = file.absolutePath,
                displayName = file.name,
                beforeEpochMillis = file.lastModified(),
                afterEpochMillis = sortEpoch,
                sourceKind = DateSourceKind.CREATION_REORDER,
                matchedDetail = "#${idx + 1} (${config.direction.label})",
                selected = true,
                willWriteMetadata = false
            )
        }
    }

    /**
     * Parallel worker execution of previewed timestamp & metadata changes + single batched MediaStore sync.
     */
    suspend fun applyPreviewItems(
        context: Context,
        mode: DateFixerMode,
        items: List<DateFixerPreviewItem>,
        useExifTool: Boolean = true,
        writeExifOffsetAndGpsTime: Boolean = true,
        onProgress: ((Int, Int) -> Unit)? = null
    ): DateFixerRunResult = withContext(Dispatchers.IO) {
        if (mode == DateFixerMode.CREATION_ORDER) {
            return@withContext applyCreationOrderRewrite(context, items, onProgress = onProgress)
        }

        val targets = items.filter { it.selected && it.canApply }
        if (targets.isEmpty()) {
            return@withContext DateFixerRunResult(
                mode = mode,
                totalScanned = items.size,
                fixedCount = 0,
                metadataWrittenCount = 0,
                skippedCount = items.size,
                failedCount = 0
            )
        }

        val fixed = AtomicInteger(0)
        val metaWritten = AtomicInteger(0)
        val failed = AtomicInteger(0)
        val done = AtomicInteger(0)
        val errors = Collections.synchronizedList(ArrayList<String>())
        val undoEntries = Collections.synchronizedList(ArrayList<DateFixerUndoEntry>(targets.size))
        val mediaSyncItems = Collections.synchronizedList(ArrayList<DateFixerMetadataEngine.MediaStoreSyncItem>(targets.size))

        val parallelism = Runtime.getRuntime().availableProcessors().coerceIn(4, 8)
        val sem = Semaphore(parallelism)
        val total = targets.size
        val reportStep = (total / 50).coerceAtLeast(1)

        coroutineScope {
            targets.map { item ->
                async {
                    sem.withPermit {
                        val file = File(item.filePath)
                        val targetMs = item.afterEpochMillis
                        if (targetMs == null || !file.isFile) {
                            failed.incrementAndGet()
                            errors += "${item.displayName}: file not found"
                        } else {
                            val prevMtime = file.lastModified()
                            val prevExif = if (item.willWriteMetadata) DateFixerMetadataEngine.readRawExifDateTimeOriginal(file) else null
                            val ok = runCatching {
                                val wroteMeta = DateFixerMetadataEngine.writeMetadataAndTimestamp(
                                    context = context,
                                    file = file,
                                    epochMillis = targetMs,
                                    writeMetadata = item.willWriteMetadata,
                                    useExifTool = useExifTool,
                                    writeExifOffsetAndGpsTime = writeExifOffsetAndGpsTime,
                                    explicitOffset = item.timezoneOffset,
                                    gpsLat = item.gpsLat,
                                    gpsLon = item.gpsLon,
                                    deferMediaStoreSync = true
                                )
                                if (wroteMeta) metaWritten.incrementAndGet()
                                mediaSyncItems += DateFixerMetadataEngine.MediaStoreSyncItem(
                                    filePath = file.absolutePath,
                                    epochMillis = targetMs
                                )
                                undoEntries += DateFixerUndoEntry(
                                    filePath = file.absolutePath,
                                    previousLastModifiedMillis = prevMtime,
                                    newLastModifiedMillis = targetMs,
                                    previousExifDateTimeOriginal = prevExif,
                                    metadataWasModified = wroteMeta
                                )
                                true
                            }.getOrElse {
                                errors += "${item.displayName}: ${it.message}"
                                false
                            }
                            if (ok) fixed.incrementAndGet() else failed.incrementAndGet()
                        }
                        val d = done.incrementAndGet()
                        if (d % reportStep == 0 || d == total) {
                            onProgress?.invoke(d, total)
                        }
                    }
                }
            }.awaitAll()
        }

        // Single batched MediaStore update + single MediaScanner scanFile call
        DateFixerMetadataEngine.syncMediaStoreBatch(context, mediaSyncItems)
        onProgress?.invoke(total, total)

        val batchId = if (undoEntries.isNotEmpty()) {
            val batch = DateFixerUndoBatch(
                mode = mode,
                label = "${mode.label} (${undoEntries.size} files)",
                entries = undoEntries.toList()
            )
            DateFixerStore.pushUndoBatch(context, batch)
            batch.id
        } else null

        DateFixerRunResult(
            mode = mode,
            totalScanned = items.size,
            fixedCount = fixed.get(),
            metadataWrittenCount = metaWritten.get(),
            skippedCount = items.size - targets.size,
            failedCount = failed.get(),
            undoBatchId = batchId,
            errors = errors.toList()
        )
    }

    /**
     * High-speed sequential creation-date rewrite using zero-copy `FileChannel.transferTo`,
     * zero default sleep delay, and a single batched MediaStore update at the end.
     */
    suspend fun applyCreationOrderRewrite(
        context: Context,
        orderedItems: List<DateFixerPreviewItem>,
        interFileDelayMillis: Long = 0L,
        onProgress: ((Int, Int) -> Unit)? = null
    ): DateFixerRunResult = withContext(Dispatchers.IO) {
        val targets = orderedItems.filter { it.selected && it.canApply }
        if (targets.isEmpty()) {
            return@withContext DateFixerRunResult(
                mode = DateFixerMode.CREATION_ORDER,
                totalScanned = orderedItems.size,
                fixedCount = 0,
                metadataWrittenCount = 0,
                skippedCount = orderedItems.size,
                failedCount = 0
            )
        }

        var fixed = 0
        var failed = 0
        val errors = ArrayList<String>()
        val undoEntries = ArrayList<DateFixerUndoEntry>(targets.size)
        val mediaSyncItems = ArrayList<DateFixerMetadataEngine.MediaStoreSyncItem>(targets.size)
        val baseAddedSec = (System.currentTimeMillis() / 1000L) - targets.size.toLong()
        val total = targets.size
        val reportStep = (total / 50).coerceAtLeast(1)

        targets.forEachIndexed { idx, item ->
            val original = File(item.filePath)
            val targetMs = item.afterEpochMillis ?: original.lastModified()
            if (!original.isFile) {
                failed++
                errors += "${item.displayName}: file not found"
                return@forEachIndexed
            }
            val parent = original.parentFile
            if (parent == null || !parent.canWrite()) {
                failed++
                errors += "${item.displayName}: folder not writable"
                return@forEachIndexed
            }
            val prevMtime = original.lastModified()
            val expectedLen = original.length()
            val tempFile = File(parent, ".emre_df_tmp_${System.nanoTime()}_${original.name}")
            val ok = runCatching {
                copyFileZeroCopy(original, tempFile)
                if (!tempFile.isFile || tempFile.length() != expectedLen) {
                    tempFile.delete()
                    throw IllegalStateException("Copy integrity check failed")
                }
                if (!original.delete()) {
                    tempFile.delete()
                    throw IllegalStateException("Could not replace original file")
                }
                if (!tempFile.renameTo(original)) {
                    copyFileZeroCopy(tempFile, original)
                    tempFile.delete()
                }
                original.setLastModified(targetMs)
                mediaSyncItems += DateFixerMetadataEngine.MediaStoreSyncItem(
                    filePath = original.absolutePath,
                    epochMillis = targetMs,
                    dateAddedSecondsOverride = baseAddedSec + idx.toLong()
                )
                undoEntries += DateFixerUndoEntry(
                    filePath = original.absolutePath,
                    previousLastModifiedMillis = prevMtime,
                    newLastModifiedMillis = targetMs,
                    metadataWasModified = false
                )
                if (interFileDelayMillis > 0L && idx + 1 < total) {
                    Thread.sleep(interFileDelayMillis.coerceAtMost(50L))
                }
                true
            }.getOrElse {
                runCatching { if (tempFile.exists()) tempFile.delete() }
                errors += "${item.displayName}: ${it.message}"
                false
            }
            if (ok) fixed++ else failed++
            if ((idx + 1) % reportStep == 0 || idx + 1 == total) {
                onProgress?.invoke(idx + 1, total)
            }
        }

        DateFixerMetadataEngine.syncMediaStoreBatch(context, mediaSyncItems)
        onProgress?.invoke(total, total)

        val batchId = if (undoEntries.isNotEmpty()) {
            val batch = DateFixerUndoBatch(
                mode = DateFixerMode.CREATION_ORDER,
                label = "Creation Order (${undoEntries.size} files)",
                entries = undoEntries
            )
            DateFixerStore.pushUndoBatch(context, batch)
            batch.id
        } else null

        DateFixerRunResult(
            mode = DateFixerMode.CREATION_ORDER,
            totalScanned = orderedItems.size,
            fixedCount = fixed,
            metadataWrittenCount = 0,
            skippedCount = orderedItems.size - targets.size,
            failedCount = failed,
            undoBatchId = batchId,
            errors = errors
        )
    }

    /**
     * Parallel undo restoration + single batched MediaStore sync.
     */
    suspend fun undoBatch(
        context: Context,
        batch: DateFixerUndoBatch,
        onProgress: ((Int, Int) -> Unit)? = null
    ): Pair<Int, Int> = withContext(Dispatchers.IO) {
        val restored = AtomicInteger(0)
        val failed = AtomicInteger(0)
        val done = AtomicInteger(0)
        val mediaSyncItems = Collections.synchronizedList(ArrayList<DateFixerMetadataEngine.MediaStoreSyncItem>(batch.entries.size))
        val parallelism = Runtime.getRuntime().availableProcessors().coerceIn(4, 8)
        val sem = Semaphore(parallelism)
        val total = batch.entries.size
        val reportStep = (total / 50).coerceAtLeast(1)

        coroutineScope {
            batch.entries.map { entry ->
                async {
                    sem.withPermit {
                        val file = File(entry.filePath)
                        val ok = DateFixerMetadataEngine.restoreTimestampAndExif(
                            context = context,
                            file = file,
                            previousLastModifiedMillis = entry.previousLastModifiedMillis,
                            previousExifDateTimeOriginal = entry.previousExifDateTimeOriginal,
                            metadataWasModified = entry.metadataWasModified,
                            deferMediaStoreSync = true
                        )
                        if (ok) {
                            restored.incrementAndGet()
                            mediaSyncItems += DateFixerMetadataEngine.MediaStoreSyncItem(
                                filePath = file.absolutePath,
                                epochMillis = entry.previousLastModifiedMillis
                            )
                        } else {
                            failed.incrementAndGet()
                        }
                        val d = done.incrementAndGet()
                        if (d % reportStep == 0 || d == total) {
                            onProgress?.invoke(d, total)
                        }
                    }
                }
            }.awaitAll()
        }

        DateFixerMetadataEngine.syncMediaStoreBatch(context, mediaSyncItems)
        onProgress?.invoke(total, total)
        DateFixerStore.removeUndoBatch(context, batch.id)
        restored.get() to failed.get()
    }

    private fun copyFileZeroCopy(src: File, dst: File) {
        FileInputStream(src).channel.use { inCh ->
            FileOutputStream(dst).channel.use { outCh ->
                var pos = 0L
                val size = inCh.size()
                while (pos < size) {
                    val transferred = inCh.transferTo(pos, (size - pos).coerceAtMost(8L * 1024L * 1024L), outCh)
                    if (transferred <= 0L) break
                    pos += transferred
                }
            }
        }
    }

    fun formatDisplayDate(epochMillis: Long?): String {
        if (epochMillis == null || epochMillis <= 0L) return "—"
        return displayDateSdf.get()!!.format(Date(epochMillis))
    }

    fun parseUserDateInput(input: String): Long? {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return null
        val formats = arrayOf(
            "yyyy-MM-dd HH:mm:ss",
            "yyyy-MM-dd HH:mm",
            "yyyy-MM-dd",
            "yyyy:MM:dd HH:mm:ss",
            "dd/MM/yyyy HH:mm:ss",
            "dd/MM/yyyy HH:mm",
            "dd/MM/yyyy"
        )
        for (fmt in formats) {
            val ms = runCatching {
                SimpleDateFormat(fmt, Locale.US).apply {
                    isLenient = false
                    timeZone = TimeZone.getDefault()
                }.parse(trimmed)?.time
            }.getOrNull()
            if (ms != null) return ms
        }
        return null
    }

    private fun formatOffsetSummary(config: ManualEditConfig): String {
        val parts = mutableListOf<String>()
        if (config.offsetYears != 0) parts += "${signed(config.offsetYears)}y"
        if (config.offsetMonths != 0) parts += "${signed(config.offsetMonths)}mo"
        if (config.offsetDays != 0) parts += "${signed(config.offsetDays)}d"
        if (config.offsetHours != 0) parts += "${signed(config.offsetHours)}h"
        if (config.offsetMinutes != 0) parts += "${signed(config.offsetMinutes)}m"
        if (config.offsetSeconds != 0) parts += "${signed(config.offsetSeconds)}s"
        return if (parts.isEmpty()) "0s offset" else "Offset ${parts.joinToString(" ")}"
    }

    private fun signed(v: Int): String = if (v > 0) "+$v" else "$v"

    internal fun compileGlobOrRegex(pattern: String): Regex? {
        val trimmed = pattern.trim()
        if (trimmed.isEmpty()) return null
        return runCatching {
            if (trimmed.startsWith("/") && trimmed.endsWith("/") && trimmed.length > 2) {
                Regex(trimmed.substring(1, trimmed.length - 1), RegexOption.IGNORE_CASE)
            } else {
                val parts = trimmed.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }
                val expr = parts.joinToString("|") { part ->
                    if (part.contains('*') || part.contains('?')) {
                        buildString {
                            append("^")
                            part.forEach { ch ->
                                when (ch) {
                                    '*' -> append(".*")
                                    '?' -> append(".")
                                    else -> append(Regex.escape(ch.toString()))
                                }
                            }
                            append("$")
                        }
                    } else {
                        Regex.escape(part)
                    }
                }
                Regex(expr, RegexOption.IGNORE_CASE)
            }
        }.getOrNull()
    }
}
