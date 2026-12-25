package com.amresalehin.emregallery.studio.datefixer

import java.util.UUID

/**
 * Navigation payload when launching Emre Date Fixer from Gallery, Files, or Settings.
 */
data class DateFixerRequest(
    val initialPaths: List<String> = emptyList(),
    val initialTab: DateFixerTab = DateFixerTab.ASSISTANT,
    val initialMode: DateFixerMode? = null,
    val standaloneMode: Boolean = false
)

enum class DateFixerTab(val label: String) {
    ASSISTANT("Assistant"),
    TOOLS("Tools"),
    ARCHIVES("Archives"),
    HISTORY("History")
}

enum class DateFixerMode(val label: String) {
    METADATA("Metadata"),
    FILENAME("Filename"),
    WHATSAPP("WhatsApp"),
    MANUAL("Manual Edit"),
    CREATION_ORDER("Creation Order"),
    UTC_CONVERSION("UTC Convert"),
    ARCHIVE("Archives")
}

enum class ArchiveSourceType(val label: String) {
    GOOGLE_TAKEOUT("Google Takeout"),
    META("Meta (FB & IG)"),
    SNAPCHAT("Snapchat")
}

enum class ManualEditMode(val label: String) {
    SINGLE_DATE("Single date"),
    INCREMENT_STEP("Increment step"),
    TIME_OFFSET("Time offset"),
    ONE_BY_ONE("One by one")
}

enum class IncrementUnit(val label: String, val millisPerUnit: Long) {
    SECONDS("Seconds", 1_000L),
    MINUTES("Minutes", 60_000L),
    HOURS("Hours", 3_600_000L),
    DAYS("Days", 86_400_000L)
}

enum class UtcConversionStrategy(val label: String) {
    AUTO("EXIF offset -> GPS -> Timezone"),
    EXIF_OFFSET_ONLY("EXIF offset"),
    GPS_TIMESTAMP_ONLY("GPS timestamp"),
    MANUAL_TIMEZONE("Manual timezone")
}

enum class CreationOrderDirection(val label: String) {
    OLDEST_FIRST("Oldest first"),
    NEWEST_FIRST("Newest first")
}

enum class DateSourceKind(val label: String) {
    EXIF("EXIF"),
    QUICKTIME("QuickTime"),
    XMP("XMP"),
    PDF("PDF"),
    EXIFTOOL("ExifTool"),
    WHATSAPP("WhatsApp"),
    FILENAME("Filename"),
    MANUAL("Manual"),
    UTC_EXIF_OFFSET("UTC (Offset)"),
    UTC_GPS("UTC (GPS)"),
    UTC_TIMEZONE("UTC (TZ)"),
    ARCHIVE_GOOGLE_TAKEOUT("Takeout JSON"),
    ARCHIVE_META("Meta JSON"),
    ARCHIVE_SNAPCHAT_JSON("Snapchat JSON"),
    ARCHIVE_SNAPCHAT_FILENAME("Snapchat Name"),
    CREATION_REORDER("Creation Order"),
    NONE("No date")
}

data class DateFixerFilterConfig(
    val includeImages: Boolean = true,
    val includeVideos: Boolean = true,
    val includePdfs: Boolean = false,
    val includeOtherFiles: Boolean = false,
    val recursive: Boolean = true,
    val includePattern: String = "",
    val excludePattern: String = "",
    val excludeFolderNames: List<String> = listOf(".thumbnails", "Thumbnails", ".Trash"),
    val minDeltaSeconds: Long = 2L,
    val onlyMissingExif: Boolean = false,
    val useExifTool: Boolean = true,
    val writeMetadataTags: Boolean = true,
    val writeExifOffsetAndGpsTime: Boolean = true
)

data class FilenamePatternRule(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val regex: String,
    val dateFormat: String,
    val enabled: Boolean = true,
    val isBuiltIn: Boolean = false
)

data class FilenameParseConfig(
    val multiFormatMode: Boolean = true,
    val enabledBuiltInIds: Set<String> = DEFAULT_BUILT_IN_PATTERN_IDS,
    val customPatterns: List<FilenamePatternRule> = emptyList(),
    val customRegex: String = "",
    val customDateFormat: String = "",
    val defaultHour: Int = 12,
    val defaultMinute: Int = 0,
    val defaultSecond: Int = 0,
    val timeZoneId: String = "",
    val writeMetadata: Boolean = true,
    val writeExifOffsetAndGpsTime: Boolean = true
) {
    companion object {
        const val ID_CAMERA = "camera_compact"
        const val ID_SEPARATED = "iso_separated"
        const val ID_WHATSAPP = "whatsapp"
        const val ID_SNAPCHAT = "snapchat"
        const val ID_UNIX = "unix_epoch"
        const val ID_DATE_ONLY = "date_only"

        val DEFAULT_BUILT_IN_PATTERN_IDS: Set<String> = setOf(
            ID_CAMERA,
            ID_SEPARATED,
            ID_WHATSAPP,
            ID_SNAPCHAT,
            ID_UNIX,
            ID_DATE_ONLY
        )
    }
}

data class ManualEditConfig(
    val mode: ManualEditMode = ManualEditMode.SINGLE_DATE,
    val baseEpochMillis: Long = System.currentTimeMillis(),
    val stepAmount: Long = 1L,
    val stepUnit: IncrementUnit = IncrementUnit.MINUTES,
    val offsetYears: Int = 0,
    val offsetMonths: Int = 0,
    val offsetDays: Int = 0,
    val offsetHours: Int = 0,
    val offsetMinutes: Int = 0,
    val offsetSeconds: Int = 0,
    val sortByNameAscending: Boolean = true,
    val writeMetadata: Boolean = true,
    val writeExifOffsetAndGpsTime: Boolean = true
)

data class UtcConversionConfig(
    val strategy: UtcConversionStrategy = UtcConversionStrategy.AUTO,
    val fallbackTimeZoneId: String = "",
    val useExifTool: Boolean = true,
    val updateExifOffsetTag: Boolean = true
)

data class CreationOrderConfig(
    val direction: CreationOrderDirection = CreationOrderDirection.OLDEST_FIRST,
    val useMetadataDateIfAvailable: Boolean = true,
    val interFileDelayMillis: Long = 0L
)

data class ArchiveRestoreConfig(
    val sourceType: ArchiveSourceType = ArchiveSourceType.GOOGLE_TAKEOUT,
    val archiveOrFolderPath: String = "",
    val outputFolderPath: String = "",
    val keepOriginalFilename: Boolean = true,
    val snapchatFilenameFallback: Boolean = true,
    val writeMetadata: Boolean = true,
    val writeGpsIfPresent: Boolean = true,
    val writeExifOffsetAndGpsTime: Boolean = true,
    val useExifTool: Boolean = true
)

data class DateFixerPreviewItem(
    val id: String = UUID.randomUUID().toString(),
    val filePath: String,
    val displayName: String,
    val beforeEpochMillis: Long,
    val afterEpochMillis: Long?,
    val sourceKind: DateSourceKind,
    val matchedDetail: String = "",
    val selected: Boolean = true,
    val willWriteMetadata: Boolean = false,
    val archiveEntryName: String? = null,
    val targetOutputName: String? = null,
    val gpsLat: Double? = null,
    val gpsLon: Double? = null,
    val timezoneOffset: String? = null,
    val error: String? = null
) {
    val hasChange: Boolean
        get() = afterEpochMillis != null && kotlin.math.abs(afterEpochMillis - beforeEpochMillis) >= 1_000L

    val canApply: Boolean
        get() = afterEpochMillis != null && error == null
}

data class DateFixerRunResult(
    val mode: DateFixerMode,
    val totalScanned: Int,
    val fixedCount: Int,
    val metadataWrittenCount: Int,
    val skippedCount: Int,
    val failedCount: Int,
    val undoBatchId: String? = null,
    val errors: List<String> = emptyList()
)

data class DateFixerUndoEntry(
    val filePath: String,
    val previousLastModifiedMillis: Long,
    val newLastModifiedMillis: Long,
    val previousExifDateTimeOriginal: String? = null,
    val metadataWasModified: Boolean = false
)

data class DateFixerUndoBatch(
    val id: String = UUID.randomUUID().toString(),
    val createdAtMillis: Long = System.currentTimeMillis(),
    val mode: DateFixerMode,
    val label: String,
    val entries: List<DateFixerUndoEntry>
)

data class AssistantScanReport(
    val totalFiles: Int = 0,
    val metadataFixable: Int = 0,
    val whatsappFixable: Int = 0,
    val filenameFixable: Int = 0,
    val alreadyCorrect: Int = 0,
    val unresolvable: Int = 0,
    val previewItems: List<DateFixerPreviewItem> = emptyList()
)
