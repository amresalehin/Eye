package com.amresalehin.emregallery.studio.batchorganizer

/**
 * Built-in starter presets seeded when the Batch Organizer store is initialized for the first time.
 */
internal object BatchDefaultPresets {

    fun create(): List<BatchPreset> = listOf(
        BatchPreset(
            id = "preset_date_camera",
            name = "Date & Camera Rename",
            actionType = BatchActionType.RENAME,
            filter = BatchFileFilter(mediaScope = BatchMediaScope.IMAGES),
            renameConfig = BatchRenameConfig(
                formatTemplate = "{DT:yyyyMMdd_HHmmss}_{MODEL}",
                extensionCase = RenameCaseTransform.LOWERCASE,
                collisionPolicy = CollisionPolicy.APPEND_NUMBER
            )
        ),
        BatchPreset(
            id = "preset_org_year_month",
            name = "Organize by Year / Month",
            actionType = BatchActionType.ORGANIZE,
            filter = BatchFileFilter(mediaScope = BatchMediaScope.MEDIA),
            organizeConfig = BatchOrganizeConfig(
                folderTemplate = "{YYYY}/{YYYY-MM}",
                missingMetadataFallback = "Unsorted",
                deleteEmptyFolders = false
            )
        ),
        BatchPreset(
            id = "preset_org_location",
            name = "Organize by Location",
            actionType = BatchActionType.ORGANIZE,
            filter = BatchFileFilter(mediaScope = BatchMediaScope.IMAGES),
            organizeConfig = BatchOrganizeConfig(
                folderTemplate = "{COUNTRY}/{CITY}",
                missingMetadataFallback = "No Location",
                deleteEmptyFolders = false
            )
        ),
        BatchPreset(
            id = "preset_whatsapp_dates",
            name = "Parse Filename Dates (WhatsApp / Telegram)",
            actionType = BatchActionType.PARSE_DATE_FROM_FILENAME,
            filter = BatchFileFilter(mediaScope = BatchMediaScope.MEDIA),
            filenameDateConfig = BatchFilenameDateConfig(
                writeExifDate = true,
                writeFileModifiedDate = true,
                onlyIfExifMissing = true
            )
        ),
        BatchPreset(
            id = "preset_fix_mtime",
            name = "Fix File Modified Dates from EXIF",
            actionType = BatchActionType.FIX_FILE_MODIFIED_DATE,
            filter = BatchFileFilter(mediaScope = BatchMediaScope.MEDIA)
        ),
        BatchPreset(
            id = "preset_optimize_webp",
            name = "Optimize Size (2048px WebP)",
            actionType = BatchActionType.OPTIMIZE_IMAGES,
            filter = BatchFileFilter(mediaScope = BatchMediaScope.IMAGES),
            optimizeConfig = BatchOptimizeConfig(
                maxWidthPx = 2048,
                maxHeightPx = 2048,
                quality = 82,
                format = OptimizeOutputFormat.WEBP_LOSSY,
                preserveExif = true,
                replaceOriginal = false,
                skipIfOutputLarger = true
            )
        )
    )
}
