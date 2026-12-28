package com.amresalehin.emregallery.studio.metadata

import android.content.Context
import android.net.Uri
import com.amresalehin.emregallery.core.catalog.MediaItem
import java.io.File
import java.util.Date

/**
 * Pure-Kotlin ExifTool-compatible metadata engine powering the Metadata & Sidecars screen.
 *
 * Implements core ExifTool workflows without external binaries:
 * - Arbitrary EXIF & XMP tag catalog, aliases, read/write/delete (`-TAG=VALUE`, `-TAG=`)
 * - ExifTool CLI-style command parser & dry-run planner (`-AllDates+=`, `-gps:all=`, `-all=`, `-DateTimeOriginal<Filename`, etc.)
 * - Filename-to-EXIF timestamp parser (`-DateTimeOriginal<Filename`)
 * - Incremental timestamp sequencing (for `NoDate` archives)
 * - GPX track parser & linear-interpolated geotagging (`-geotag track.gpx`)
 * - Selective tag cloning (`-TagsFromFile SRC`)
 * - ExifTool-compatible JSON (`-j -G1`) & CSV (`-csv`) metadata export
 * - Two-way `.xmp` sidecar batch sync & import
 */
object ExifToolEngine {

    enum class TagCategory(val label: String) {
        EDITORIAL("Editorial"),
        CAMERA("Camera"),
        EXPOSURE("Exposure"),
        DATES("Dates"),
        GPS("GPS"),
        XMP("XMP"),
        TECHNICAL("Technical")
    }

    data class ExifTagSpec(
        val key: String,
        val displayName: String,
        val category: TagCategory,
        val example: String,
        val isXmp: Boolean = false
    )

    data class ExifToolRecipe(
        val label: String,
        val command: String
    )

    data class ExifToolCommandPlan(
        val rawCommand: String,
        val patch: MetadataEditPatch,
        val parseDateFromFilename: Boolean = false,
        val actions: List<String> = emptyList(),
        val warnings: List<String> = emptyList()
    ) {
        val isValid: Boolean
            get() = patch.hasAnyChange || parseDateFromFilename
    }

    data class CliExecutionOutcome(
        val usedRealExifTool: Boolean,
        val bulkResult: BulkMetadataEditor.BulkEditResult,
        val stdout: String = "",
        val stderr: String = ""
    )

    enum class IncrementalSortOrder(val label: String) {
        NAME_ASC("Name A→Z"),
        NAME_DESC("Name Z→A"),
        CURRENT_DATE("Current Date")
    }

    data class GpxTrackPoint(
        val latitude: Double,
        val longitude: Double,
        val elevationMeters: Double? = null,
        val timeMillis: Long
    )

    data class GpxMatchPreview(
        val item: MediaItem,
        val matchedPoint: GpxTrackPoint?,
        val deltaSeconds: Long?
    )

    data class ExportedFileResult(
        val file: File,
        val shareUri: Uri?
    )

    val QUICK_RECIPES: List<ExifToolRecipe>
        get() = ExifToolTagCatalog.QUICK_RECIPES

    val WRITABLE_TAG_CATALOG: List<ExifTagSpec>
        get() = ExifToolTagCatalog.WRITABLE_TAG_CATALOG

    fun resolveCanonicalExifKey(tag: String): String =
        ExifToolTagCatalog.resolveCanonicalExifKey(tag)

    fun parseDateInput(raw: String, offsetTime: String = ""): Long? =
        ExifToolDateAndArgParser.parseDateInput(raw, offsetTime)

    fun formatExifDate(millis: Long, offsetTime: String = ""): String =
        ExifToolDateAndArgParser.formatExifDate(millis, offsetTime)

    fun parseShiftExpression(expr: String): Long? =
        ExifToolDateAndArgParser.parseShiftExpression(expr)

    fun parseDateFromFilename(filename: String): Long? =
        ExifToolDateAndArgParser.parseDateFromFilename(filename)

    fun tokenizeArgs(commandLine: String): List<String> =
        ExifToolDateAndArgParser.tokenizeArgs(commandLine)

    fun parseCommand(
        commandLine: String,
        writeMode: MetadataWriteMode = MetadataWriteMode.AUTO
    ): ExifToolCommandPlan =
        ExifToolCommandParser.parseCommand(commandLine, writeMode)

    suspend fun executeCliCommand(
        context: Context,
        items: List<MediaItem>,
        rawCommand: String,
        writeMode: MetadataWriteMode = MetadataWriteMode.AUTO,
        onProgress: ((Int, Int) -> Unit)? = null
    ): CliExecutionOutcome =
        ExifToolCliExecutor.executeCliCommand(context, items, rawCommand, writeMode, onProgress)

    suspend fun executeCommandPlan(
        context: Context,
        items: List<MediaItem>,
        plan: ExifToolCommandPlan,
        onProgress: ((Int, Int) -> Unit)? = null
    ): BulkMetadataEditor.BulkEditResult =
        ExifToolCliExecutor.executeCommandPlan(context, items, plan, onProgress)

    suspend fun applyIncrementalTimestamps(
        context: Context,
        items: List<MediaItem>,
        startMillis: Long,
        stepSeconds: Long,
        timezoneOffset: String = "",
        sortOrder: IncrementalSortOrder = IncrementalSortOrder.NAME_ASC,
        writeMode: MetadataWriteMode = MetadataWriteMode.AUTO,
        onProgress: ((Int, Int) -> Unit)? = null
    ): BulkMetadataEditor.BulkEditResult =
        ExifToolCliExecutor.applyIncrementalTimestamps(
            context, items, startMillis, stepSeconds, timezoneOffset, sortOrder, writeMode, onProgress
        )

    fun parseGpxTrack(gpxXml: String): List<GpxTrackPoint> =
        ExifToolGpxGeotagger.parseGpxTrack(gpxXml)

    fun matchTimestampToGpx(
        photoTimeMillis: Long,
        track: List<GpxTrackPoint>,
        maxGapSeconds: Long = 3600L,
        clockOffsetSeconds: Long = 0L
    ): Pair<GpxTrackPoint, Long>? =
        ExifToolGpxGeotagger.matchTimestampToGpx(photoTimeMillis, track, maxGapSeconds, clockOffsetSeconds)

    suspend fun applyGpxGeotag(
        context: Context,
        items: List<MediaItem>,
        track: List<GpxTrackPoint>,
        maxGapSeconds: Long = 3600L,
        clockOffsetSeconds: Long = 0L,
        writeMode: MetadataWriteMode = MetadataWriteMode.AUTO,
        onProgress: ((Int, Int) -> Unit)? = null
    ): BulkMetadataEditor.BulkEditResult =
        ExifToolGpxGeotagger.applyGpxGeotag(
            context, items, track, maxGapSeconds, clockOffsetSeconds, writeMode, onProgress
        )

    fun buildCloneMetadataPatch(
        context: Context,
        sourceItem: MediaItem,
        copyCameraAndExposure: Boolean = true,
        copyDateAndTime: Boolean = false,
        copyGpsAndLocation: Boolean = true,
        copyEditorial: Boolean = true,
        copyKeywordsAndRating: Boolean = true,
        copySoftwareAndOrientation: Boolean = false,
        writeMode: MetadataWriteMode = MetadataWriteMode.AUTO
    ): MetadataEditPatch =
        ExifToolMetadataExporter.buildCloneMetadataPatch(
            context,
            sourceItem,
            copyCameraAndExposure,
            copyDateAndTime,
            copyGpsAndLocation,
            copyEditorial,
            copyKeywordsAndRating,
            copySoftwareAndOrientation,
            writeMode
        )

    fun exportMetadataToJson(
        records: List<Pair<MediaItem, UnifiedMediaMetadata>>,
        includeGroupNames: Boolean = true
    ): String =
        ExifToolMetadataExporter.exportMetadataToJson(records, includeGroupNames)

    fun exportMetadataToCsv(records: List<Pair<MediaItem, UnifiedMediaMetadata>>): String =
        ExifToolMetadataExporter.exportMetadataToCsv(records)

    suspend fun exportSelectedMetadata(
        context: Context,
        items: List<MediaItem>,
        asCsv: Boolean,
        includeGroupNames: Boolean = true
    ): Result<ExportedFileResult> =
        ExifToolMetadataExporter.exportSelectedMetadata(context, items, asCsv, includeGroupNames)

    suspend fun batchExportSidecars(
        context: Context,
        items: List<MediaItem>,
        includeAiTags: Boolean = true,
        includeUserNote: Boolean = true,
        includeFaceRegions: Boolean = true,
        onProgress: ((Int, Int) -> Unit)? = null
    ): Pair<Int, Int> =
        ExifToolMetadataExporter.batchExportSidecars(
            context, items, includeAiTags, includeUserNote, includeFaceRegions, onProgress
        )

    suspend fun batchImportSidecarsToEmbedded(
        context: Context,
        items: List<MediaItem>,
        onProgress: ((Int, Int) -> Unit)? = null
    ): BulkMetadataEditor.BulkEditResult =
        ExifToolMetadataExporter.batchImportSidecarsToEmbedded(context, items, onProgress)
}
