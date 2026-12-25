package com.amresalehin.emregallery.studio.batchorganizer

import java.util.UUID

/**
 * Navigation request payload when opening Batch Organizer from Gallery, Files, or Selection Toolbar.
 */
data class BatchOrganizerRequest(
    val initialPaths: List<String> = emptyList(),
    val initialFolder: String? = null,
    val initialTab: BatchOrganizerTab = BatchOrganizerTab.TOOLS,
    val initialTool: BatchActionType? = null,
    val standaloneMode: Boolean = false
)

enum class BatchOrganizerTab(val label: String) {
    TOOLS("Tools"),
    PRESETS("Presets"),
    WORKFLOWS("Workflows"),
    WATCHERS("Watchers"),
    LOGS("Logs")
}

enum class BatchActionType(val label: String, val shortLabel: String) {
    RENAME("Batch Rename", "Rename"),
    ORGANIZE("Auto-Organize Folders", "Organize"),
    MOVE_COPY("Move / Copy (Local & SMB)", "Move / SMB"),
    EXIF_EDIT("Conditional EXIF Editor", "EXIF Edit"),
    DATE_SHIFT("Shift Date / Timezone", "Date Shift"),
    DATE_SET_INCREMENT("Set Date + Increment", "Set Date"),
    PARSE_DATE_FROM_FILENAME("Parse Date from Filename", "Name → Date"),
    FIX_FILE_MODIFIED_DATE("Fix File Modified Date", "Fix Mtime"),
    GPX_GEOTAG("Add GPS from GPX", "GPX GPS"),
    ADD_EXIF_THUMBNAILS("Add Missing EXIF Thumbnails", "Thumbnails"),
    OPTIMIZE_IMAGES("Optimize Size (Resize & WebP)", "Optimize"),
    MANUAL_REVIEW("Manual Rename & Delete", "Manual")
}

enum class BatchMediaScope(val label: String) {
    ALL("All files"),
    IMAGES("Images"),
    VIDEOS("Videos"),
    MEDIA("Images & videos"),
    CUSTOM("Custom extensions")
}

enum class BatchSortOrder(val label: String) {
    NAME_ASC("Name A–Z"),
    NAME_DESC("Name Z–A"),
    EXIF_DATE_ASC("EXIF Date ↑"),
    EXIF_DATE_DESC("EXIF Date ↓"),
    MODIFIED_ASC("Modified ↑"),
    MODIFIED_DESC("Modified ↓"),
    SIZE_ASC("Size ↑"),
    SIZE_DESC("Size ↓")
}

enum class RenameCaseTransform(val label: String) {
    ORIGINAL("Original"),
    LOWERCASE("lowercase"),
    UPPERCASE("UPPERCASE"),
    TITLE_CASE("Title Case"),
    SNAKE_CASE("snake_case")
}

enum class CollisionPolicy(val label: String) {
    APPEND_NUMBER("Auto-number"),
    SKIP("Skip"),
    OVERWRITE("Overwrite")
}

enum class BatchSourceType(val label: String) {
    LOCAL("Local / SD"),
    SMB_REMOTE("SMB / NAS")
}

enum class DestinationStorageType(val label: String) {
    LOCAL_OR_SD("Local / SD Card"),
    SMB_REMOTE("SMB / NAS")
}

enum class ExifField(val label: String) {
    MAKE("Camera Make"),
    MODEL("Camera Model"),
    LENS("Lens"),
    DATE_TAKEN("EXIF Date"),
    GPS("GPS Coordinates"),
    ISO("ISO"),
    WIDTH("Width"),
    HEIGHT("Height"),
    ORIENTATION("Orientation"),
    ARTIST("Artist / Author"),
    COPYRIGHT("Copyright"),
    DESCRIPTION("Description"),
    SOFTWARE("Software"),
    HAS_THUMBNAIL("EXIF Thumbnail")
}

enum class ExifConditionOperator(val label: String) {
    EXISTS("Exists"),
    MISSING("Missing"),
    EQUALS("Equals"),
    NOT_EQUALS("Not equals"),
    CONTAINS("Contains"),
    NOT_CONTAINS("Does not contain"),
    GREATER_THAN(">"),
    LESS_THAN("<")
}

data class ExifCondition(
    val field: ExifField = ExifField.MODEL,
    val operator: ExifConditionOperator = ExifConditionOperator.CONTAINS,
    val value: String = ""
)

data class BatchFileFilter(
    val mediaScope: BatchMediaScope = BatchMediaScope.IMAGES,
    val customExtensions: List<String> = emptyList(),
    val includeKeywords: List<String> = emptyList(),
    val excludeKeywords: List<String> = emptyList(),
    val filenameRegex: String = "",
    val recursive: Boolean = false,
    val includeHidden: Boolean = false,
    val minSizeBytes: Long? = null,
    val maxSizeBytes: Long? = null,
    val exifConditions: List<ExifCondition> = emptyList()
)

data class BatchRenameConfig(
    val formatTemplate: String = "{DT:yyyyMMdd_HHmmss}_{NAME}",
    val prefix: String = "",
    val suffix: String = "",
    val findText: String = "",
    val replaceText: String = "",
    val useRegex: Boolean = false,
    val caseSensitive: Boolean = false,
    val useCounter: Boolean = false,
    val counterStart: Int = 1,
    val counterStep: Int = 1,
    val counterPadDigits: Int = 3,
    val sortOrder: BatchSortOrder = BatchSortOrder.EXIF_DATE_ASC,
    val caseTransform: RenameCaseTransform = RenameCaseTransform.ORIGINAL,
    val extensionCase: RenameCaseTransform = RenameCaseTransform.LOWERCASE,
    val randomizeLength: Int = 0,
    val collisionPolicy: CollisionPolicy = CollisionPolicy.APPEND_NUMBER
)

data class BatchOrganizeConfig(
    val folderTemplate: String = "{YYYY}/{YYYY-MM}",
    val destinationRoot: String = "",
    val missingMetadataFallback: String = "Unsorted",
    val copyInsteadOfMove: Boolean = false,
    val deleteEmptyFolders: Boolean = false,
    val collisionPolicy: CollisionPolicy = CollisionPolicy.APPEND_NUMBER
)

data class BatchMoveConfig(
    val destinationType: DestinationStorageType = DestinationStorageType.LOCAL_OR_SD,
    val localDestinationPath: String = "",
    val smbRemoteName: String = "",
    val smbRemotePath: String = "",
    val preserveSubfolders: Boolean = false,
    val copyInsteadOfMove: Boolean = false,
    val deleteEmptyFolders: Boolean = false,
    val collisionPolicy: CollisionPolicy = CollisionPolicy.APPEND_NUMBER
)

data class BatchExifEditConfig(
    val make: String? = null,
    val model: String? = null,
    val artist: String? = null,
    val copyright: String? = null,
    val description: String? = null,
    val software: String? = null,
    val orientation: Int? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val altitude: Double? = null,
    val clearGps: Boolean = false,
    val preserveFileModifiedDate: Boolean = true
)

data class BatchDateShiftConfig(
    val deltaDays: Int = 0,
    val deltaHours: Int = 0,
    val deltaMinutes: Int = 0,
    val deltaSeconds: Int = 0,
    val syncFileModifiedDate: Boolean = true
) {
    val totalDeltaMillis: Long
        get() = ((deltaDays * 86_400L) + (deltaHours * 3_600L) + (deltaMinutes * 60L) + deltaSeconds) * 1_000L
}

data class BatchDateSetIncrementConfig(
    val baseEpochMillis: Long = System.currentTimeMillis(),
    val incrementHours: Int = 0,
    val incrementMinutes: Int = 0,
    val incrementSeconds: Int = 1,
    val sortOrder: BatchSortOrder = BatchSortOrder.NAME_ASC,
    val syncFileModifiedDate: Boolean = true
) {
    val stepMillis: Long
        get() = ((incrementHours * 3_600L) + (incrementMinutes * 60L) + incrementSeconds) * 1_000L
}

data class BatchFilenameDateConfig(
    val customRegex: String = "",
    val customDateFormat: String = "",
    val writeExifDate: Boolean = true,
    val writeFileModifiedDate: Boolean = true,
    val onlyIfExifMissing: Boolean = true
)

data class BatchGpxConfig(
    val gpxFilePath: String = "",
    val maxTimeGapSeconds: Long = 1_800L, // 30 minutes
    val cameraTimezoneOffsetSeconds: Long = 0L,
    val interpolateTrackpoints: Boolean = true,
    val overwriteExistingGps: Boolean = false
)

data class BatchThumbnailConfig(
    val maxDimensionPx: Int = 240,
    val jpegQuality: Int = 82,
    val onlyWhenMissing: Boolean = true
)

enum class OptimizeOutputFormat(val label: String, val extension: String) {
    WEBP_LOSSY("WebP", "webp"),
    WEBP_LOSSLESS("WebP Lossless", "webp"),
    JPEG("JPEG", "jpg")
}

data class BatchOptimizeConfig(
    val maxWidthPx: Int = 2048,
    val maxHeightPx: Int = 2048,
    val scalePercent: Int = 100, // <100 scales by percentage instead of max box
    val quality: Int = 82,
    val format: OptimizeOutputFormat = OptimizeOutputFormat.WEBP_LOSSY,
    val preserveExif: Boolean = true,
    val replaceOriginal: Boolean = false,
    val outputFolderPath: String = "",
    val skipIfOutputLarger: Boolean = true
)

data class BatchPreset(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val actionType: BatchActionType,
    val sourceType: BatchSourceType = BatchSourceType.LOCAL,
    val sourceFolders: List<String> = emptyList(),
    val smbSourceRemoteName: String = "",
    val smbSourceRemotePath: String = "",
    val filter: BatchFileFilter = BatchFileFilter(),
    val renameConfig: BatchRenameConfig = BatchRenameConfig(),
    val organizeConfig: BatchOrganizeConfig = BatchOrganizeConfig(),
    val moveConfig: BatchMoveConfig = BatchMoveConfig(),
    val exifEditConfig: BatchExifEditConfig = BatchExifEditConfig(),
    val dateShiftConfig: BatchDateShiftConfig = BatchDateShiftConfig(),
    val dateSetIncrementConfig: BatchDateSetIncrementConfig = BatchDateSetIncrementConfig(),
    val filenameDateConfig: BatchFilenameDateConfig = BatchFilenameDateConfig(),
    val gpxConfig: BatchGpxConfig = BatchGpxConfig(),
    val thumbnailConfig: BatchThumbnailConfig = BatchThumbnailConfig(),
    val optimizeConfig: BatchOptimizeConfig = BatchOptimizeConfig(),
    val createdAtMillis: Long = System.currentTimeMillis(),
    val updatedAtMillis: Long = System.currentTimeMillis()
)

enum class WorkflowScheduleMode(val label: String) {
    MANUAL("Manual"),
    INTERVAL("Interval"),
    WEEKLY("Days & Time")
}

data class WorkflowSchedule(
    val mode: WorkflowScheduleMode = WorkflowScheduleMode.MANUAL,
    val intervalHours: Int = 24,
    val daysOfWeek: Set<Int> = setOf(1, 2, 3, 4, 5, 6, 7), // Calendar.SUNDAY..SATURDAY
    val hourOfDay: Int = 2,
    val minute: Int = 0,
    val requireWifi: Boolean = false,
    val requireCharging: Boolean = false
)

data class BatchWorkflow(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val presetIds: List<String> = emptyList(),
    val schedule: WorkflowSchedule = WorkflowSchedule(),
    val enabled: Boolean = true,
    val lastRunMillis: Long? = null,
    val createdAtMillis: Long = System.currentTimeMillis()
)

data class FolderAutomationRule(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val watchFolderPath: String,
    val presetId: String? = null,
    val workflowId: String? = null,
    val settleDelaySeconds: Int = 5,
    val includeSubfolders: Boolean = false,
    val enabled: Boolean = true,
    val lastTriggeredMillis: Long? = null,
    val createdAtMillis: Long = System.currentTimeMillis()
)

data class BatchPreviewItem(
    val sourcePath: String,
    val sourceName: String,
    val targetPath: String,
    val targetName: String,
    val actionSummary: String,
    val willChange: Boolean = true,
    val hasConflict: Boolean = false,
    val markedForDelete: Boolean = false,
    val warning: String? = null
)

data class BatchUndoOperation(
    val fromPath: String,
    val toPath: String,
    val wasCopy: Boolean = false
)

data class BatchUndoBatch(
    val id: String = UUID.randomUUID().toString(),
    val label: String,
    val timestampMillis: Long = System.currentTimeMillis(),
    val operations: List<BatchUndoOperation>
)

data class BatchExecutionResult(
    val title: String,
    val actionType: BatchActionType?,
    val totalScanned: Int,
    val processed: Int,
    val skipped: Int,
    val failed: Int,
    val bytesSaved: Long = 0L,
    val undoBatchId: String? = null,
    val errors: List<String> = emptyList(),
    val affectedPaths: List<String> = emptyList(),
    val durationMillis: Long = 0L
)

data class BatchRunLogEntry(
    val id: String = UUID.randomUUID().toString(),
    val timestampMillis: Long = System.currentTimeMillis(),
    val trigger: String, // Manual, Watcher, Schedule, Tasker
    val title: String,
    val processed: Int,
    val skipped: Int,
    val failed: Int,
    val bytesSaved: Long = 0L,
    val summary: String = ""
)

/**
 * Snapshot of extracted EXIF & location metadata used for token formatting and condition matching.
 */
data class BatchFileMetadata(
    val captureDateMillis: Long? = null,
    val make: String = "",
    val model: String = "",
    val lens: String = "",
    val iso: Int? = null,
    val fStop: String = "",
    val shutterSpeed: String = "",
    val focalLength: String = "",
    val width: Int = 0,
    val height: Int = 0,
    val orientation: Int = 0,
    val artist: String = "",
    val copyright: String = "",
    val description: String = "",
    val software: String = "",
    val latitude: Double? = null,
    val longitude: Double? = null,
    val altitude: Double? = null,
    val country: String = "",
    val state: String = "",
    val city: String = "",
    val sublocation: String = "",
    val hasThumbnail: Boolean = false
)
