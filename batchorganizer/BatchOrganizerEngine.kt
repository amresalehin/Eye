package com.amresalehin.emregallery.studio.batchorganizer

import android.content.Context
import java.io.File
import java.util.TimeZone

/**
 * Backward-compatible facade over the decomposed Batch Organizer subsystems:
 * - [BatchOrganizerConstants]: broadcast intents, extension sets, and UI token catalogs
 * - [BatchFileDiscovery]: local file discovery, basic/EXIF filter evaluation, and sorting
 * - [BatchMetadataExtractor]: cached EXIF extraction, reverse geocoding, and date helpers
 * - [BatchTokenFormatter]: pure token expansion, filename/folder formatting, and sanitization
 * - [BatchMediaMutator]: EXIF/date/GPS writers, image optimizer, collision & FileChannel I/O
 * - [BatchPreviewPlanner]: local & remote dry-run preview generation
 * - [BatchLocalExecutor]: local preset execution, workflows, manual review, and undo
 * - [BatchRemoteExecutor]: SMB / Rclone remote discovery, preview, and execution
 */
object BatchOrganizerEngine {

    const val ACTION_FINISHED = BatchOrganizerConstants.ACTION_FINISHED
    const val EXTRA_ACTION_TYPE = BatchOrganizerConstants.EXTRA_ACTION_TYPE
    const val EXTRA_ACTION_PRESET = BatchOrganizerConstants.EXTRA_ACTION_PRESET
    const val EXTRA_PROCESSED_COUNT = BatchOrganizerConstants.EXTRA_PROCESSED_COUNT
    const val EXTRA_FAILED_COUNT = BatchOrganizerConstants.EXTRA_FAILED_COUNT
    const val EXTRA_STATUS = BatchOrganizerConstants.EXTRA_STATUS

    val AVAILABLE_RENAME_TOKENS: List<Pair<String, String>>
        get() = BatchOrganizerConstants.AVAILABLE_RENAME_TOKENS

    val AVAILABLE_FOLDER_TOKENS: List<Pair<String, String>>
        get() = BatchOrganizerConstants.AVAILABLE_FOLDER_TOKENS

    // --- Metadata & EXIF ---

    internal fun clearMetadataCache() =
        BatchMetadataExtractor.clearMetadataCache()

    internal fun needsExifExtraction(preset: BatchPreset): Boolean =
        BatchMetadataExtractor.needsExifExtraction(preset)

    fun extractMetadata(
        context: Context?,
        file: File,
        needLocationNames: Boolean = false
    ): BatchFileMetadata =
        BatchMetadataExtractor.extractMetadata(context, file, needLocationNames)

    internal fun parseExifDateMillis(dateStr: String?, subSec: String? = null): Long? =
        BatchMetadataExtractor.parseExifDateMillis(dateStr, subSec)

    fun formatDisplayDate(epochMillis: Long): String =
        BatchMetadataExtractor.formatDisplayDate(epochMillis)

    // --- File Discovery & Filtering ---

    fun collectCandidateFiles(
        folders: List<String>,
        explicitFilePaths: List<String> = emptyList(),
        filter: BatchFileFilter
    ): List<File> =
        BatchFileDiscovery.collectCandidateFiles(folders, explicitFilePaths, filter)

    internal fun matchesBasicFilter(file: File, filter: BatchFileFilter): Boolean =
        BatchFileDiscovery.matchesBasicFilter(file, filter)

    internal fun matchesExifConditions(meta: BatchFileMetadata, conditions: List<ExifCondition>): Boolean =
        BatchFileDiscovery.matchesExifConditions(meta, conditions)

    // --- Pure Token & Filename Formatting ---

    fun formatRenameTarget(
        originalName: String,
        parentFolderName: String,
        fileLastModifiedMillis: Long,
        metadata: BatchFileMetadata,
        config: BatchRenameConfig,
        counterValue: Int,
        timeZone: TimeZone = TimeZone.getDefault()
    ): String =
        BatchTokenFormatter.formatRenameTarget(
            originalName, parentFolderName, fileLastModifiedMillis, metadata, config, counterValue, timeZone
        )

    fun formatFolderPath(
        template: String,
        originalName: String,
        parentFolderName: String,
        fileLastModifiedMillis: Long,
        metadata: BatchFileMetadata,
        fallbackFolder: String,
        timeZone: TimeZone = TimeZone.getDefault()
    ): String =
        BatchTokenFormatter.formatFolderPath(
            template, originalName, parentFolderName, fileLastModifiedMillis, metadata, fallbackFolder, timeZone
        )

    internal fun applyCaseTransform(input: String, transform: RenameCaseTransform): String =
        BatchTokenFormatter.applyCaseTransform(input, transform)

    internal fun sanitizeFileNamePart(raw: String): String =
        BatchTokenFormatter.sanitizeFileNamePart(raw)

    // --- Dry-Run Preview ---

    suspend fun previewPreset(
        context: Context,
        preset: BatchPreset,
        overrideFolders: List<String> = emptyList(),
        explicitFilePaths: List<String> = emptyList(),
        maxPreviewItems: Int = 500
    ): List<BatchPreviewItem> =
        BatchPreviewPlanner.previewPreset(context, preset, overrideFolders, explicitFilePaths, maxPreviewItems)

    // --- Execution, Workflows, Manual Review & Undo ---

    suspend fun executePreset(
        context: Context,
        preset: BatchPreset,
        overrideFolders: List<String> = emptyList(),
        explicitFilePaths: List<String> = emptyList(),
        trigger: String = "Manual",
        onProgress: ((completed: Int, total: Int, currentName: String) -> Unit)? = null
    ): BatchExecutionResult =
        BatchLocalExecutor.executePreset(context, preset, overrideFolders, explicitFilePaths, trigger, onProgress)

    suspend fun executeWorkflow(
        context: Context,
        workflow: BatchWorkflow,
        overrideFolders: List<String> = emptyList(),
        trigger: String = "Manual",
        onStepProgress: ((stepIndex: Int, totalSteps: Int, stepName: String) -> Unit)? = null
    ): BatchExecutionResult =
        BatchLocalExecutor.executeWorkflow(context, workflow, overrideFolders, trigger, onStepProgress)

    suspend fun executeManualReview(
        context: Context,
        items: List<BatchPreviewItem>
    ): BatchExecutionResult =
        BatchLocalExecutor.executeManualReview(context, items)

    suspend fun undoBatch(context: Context, batch: BatchUndoBatch): BatchExecutionResult =
        BatchLocalExecutor.undoBatch(context, batch)

    // --- Remote Utilities ---

    internal fun parseIsoModTimeMillis(modTime: String): Long =
        BatchRemoteExecutor.parseIsoModTimeMillis(modTime)
}
