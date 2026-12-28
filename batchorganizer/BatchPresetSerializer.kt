package com.amresalehin.emregallery.studio.batchorganizer

import org.json.JSONArray
import org.json.JSONObject

/**
 * JSON serialization and deserialization for [BatchPreset], [BatchFileFilter],
 * and all per-action configuration models.
 */
internal object BatchPresetSerializer {

    internal fun serializePresets(items: List<BatchPreset>): JSONArray = JSONArray().apply {
        items.forEach { put(serializePreset(it)) }
    }

    internal fun parsePresets(array: JSONArray): List<BatchPreset> =
        (0 until array.length()).mapNotNull { i -> runCatching { parsePreset(array.getJSONObject(i)) }.getOrNull() }

    internal fun serializePreset(p: BatchPreset): JSONObject = JSONObject().apply {
        put("id", p.id)
        put("name", p.name)
        put("actionType", p.actionType.name)
        put("sourceType", p.sourceType.name)
        put("sourceFolders", JSONArray(p.sourceFolders))
        put("smbSourceRemoteName", p.smbSourceRemoteName)
        put("smbSourceRemotePath", p.smbSourceRemotePath)
        put("filter", serializeFilter(p.filter))
        put("renameConfig", serializeRenameConfig(p.renameConfig))
        put("organizeConfig", serializeOrganizeConfig(p.organizeConfig))
        put("moveConfig", serializeMoveConfig(p.moveConfig))
        put("exifEditConfig", serializeExifEditConfig(p.exifEditConfig))
        put("dateShiftConfig", serializeDateShiftConfig(p.dateShiftConfig))
        put("dateSetIncrementConfig", serializeDateSetIncrementConfig(p.dateSetIncrementConfig))
        put("filenameDateConfig", serializeFilenameDateConfig(p.filenameDateConfig))
        put("gpxConfig", serializeGpxConfig(p.gpxConfig))
        put("thumbnailConfig", serializeThumbnailConfig(p.thumbnailConfig))
        put("optimizeConfig", serializeOptimizeConfig(p.optimizeConfig))
        put("createdAtMillis", p.createdAtMillis)
        put("updatedAtMillis", p.updatedAtMillis)
    }

    internal fun parsePreset(o: JSONObject): BatchPreset = BatchPreset(
        id = o.optString("id").ifBlank { java.util.UUID.randomUUID().toString() },
        name = o.optString("name", "Preset"),
        actionType = enumOrDefault(o.optString("actionType"), BatchActionType.RENAME),
        sourceType = enumOrDefault(o.optString("sourceType"), BatchSourceType.LOCAL),
        sourceFolders = o.optJSONArray("sourceFolders").toStringList(),
        smbSourceRemoteName = o.optString("smbSourceRemoteName", ""),
        smbSourceRemotePath = o.optString("smbSourceRemotePath", ""),
        filter = o.optJSONObject("filter")?.let(::parseFilter) ?: BatchFileFilter(),
        renameConfig = o.optJSONObject("renameConfig")?.let(::parseRenameConfig) ?: BatchRenameConfig(),
        organizeConfig = o.optJSONObject("organizeConfig")?.let(::parseOrganizeConfig) ?: BatchOrganizeConfig(),
        moveConfig = o.optJSONObject("moveConfig")?.let(::parseMoveConfig) ?: BatchMoveConfig(),
        exifEditConfig = o.optJSONObject("exifEditConfig")?.let(::parseExifEditConfig) ?: BatchExifEditConfig(),
        dateShiftConfig = o.optJSONObject("dateShiftConfig")?.let(::parseDateShiftConfig) ?: BatchDateShiftConfig(),
        dateSetIncrementConfig = o.optJSONObject("dateSetIncrementConfig")?.let(::parseDateSetIncrementConfig) ?: BatchDateSetIncrementConfig(),
        filenameDateConfig = o.optJSONObject("filenameDateConfig")?.let(::parseFilenameDateConfig) ?: BatchFilenameDateConfig(),
        gpxConfig = o.optJSONObject("gpxConfig")?.let(::parseGpxConfig) ?: BatchGpxConfig(),
        thumbnailConfig = o.optJSONObject("thumbnailConfig")?.let(::parseThumbnailConfig) ?: BatchThumbnailConfig(),
        optimizeConfig = o.optJSONObject("optimizeConfig")?.let(::parseOptimizeConfig) ?: BatchOptimizeConfig(),
        createdAtMillis = o.optLong("createdAtMillis", System.currentTimeMillis()),
        updatedAtMillis = o.optLong("updatedAtMillis", System.currentTimeMillis())
    )

    private fun serializeFilter(f: BatchFileFilter) = JSONObject().apply {
        put("mediaScope", f.mediaScope.name)
        put("customExtensions", JSONArray(f.customExtensions))
        put("includeKeywords", JSONArray(f.includeKeywords))
        put("excludeKeywords", JSONArray(f.excludeKeywords))
        put("filenameRegex", f.filenameRegex)
        put("recursive", f.recursive)
        put("includeHidden", f.includeHidden)
        f.minSizeBytes?.let { put("minSizeBytes", it) }
        f.maxSizeBytes?.let { put("maxSizeBytes", it) }
        put("exifConditions", JSONArray().apply {
            f.exifConditions.forEach { c ->
                put(JSONObject().apply {
                    put("field", c.field.name)
                    put("operator", c.operator.name)
                    put("value", c.value)
                })
            }
        })
    }

    private fun parseFilter(o: JSONObject) = BatchFileFilter(
        mediaScope = enumOrDefault(o.optString("mediaScope"), BatchMediaScope.IMAGES),
        customExtensions = o.optJSONArray("customExtensions").toStringList(),
        includeKeywords = o.optJSONArray("includeKeywords").toStringList(),
        excludeKeywords = o.optJSONArray("excludeKeywords").toStringList(),
        filenameRegex = o.optString("filenameRegex", ""),
        recursive = o.optBoolean("recursive", false),
        includeHidden = o.optBoolean("includeHidden", false),
        minSizeBytes = if (o.has("minSizeBytes") && !o.isNull("minSizeBytes")) o.optLong("minSizeBytes") else null,
        maxSizeBytes = if (o.has("maxSizeBytes") && !o.isNull("maxSizeBytes")) o.optLong("maxSizeBytes") else null,
        exifConditions = o.optJSONArray("exifConditions")?.let { arr ->
            (0 until arr.length()).mapNotNull { i ->
                val obj = arr.optJSONObject(i) ?: return@mapNotNull null
                ExifCondition(
                    field = enumOrDefault(obj.optString("field"), ExifField.MODEL),
                    operator = enumOrDefault(obj.optString("operator"), ExifConditionOperator.CONTAINS),
                    value = obj.optString("value", "")
                )
            }
        } ?: emptyList()
    )

    private fun serializeRenameConfig(c: BatchRenameConfig) = JSONObject().apply {
        put("formatTemplate", c.formatTemplate)
        put("prefix", c.prefix)
        put("suffix", c.suffix)
        put("findText", c.findText)
        put("replaceText", c.replaceText)
        put("useRegex", c.useRegex)
        put("caseSensitive", c.caseSensitive)
        put("useCounter", c.useCounter)
        put("counterStart", c.counterStart)
        put("counterStep", c.counterStep)
        put("counterPadDigits", c.counterPadDigits)
        put("sortOrder", c.sortOrder.name)
        put("caseTransform", c.caseTransform.name)
        put("extensionCase", c.extensionCase.name)
        put("randomizeLength", c.randomizeLength)
        put("collisionPolicy", c.collisionPolicy.name)
    }

    private fun parseRenameConfig(o: JSONObject) = BatchRenameConfig(
        formatTemplate = o.optString("formatTemplate", "{DT:yyyyMMdd_HHmmss}_{NAME}"),
        prefix = o.optString("prefix", ""),
        suffix = o.optString("suffix", ""),
        findText = o.optString("findText", ""),
        replaceText = o.optString("replaceText", ""),
        useRegex = o.optBoolean("useRegex", false),
        caseSensitive = o.optBoolean("caseSensitive", false),
        useCounter = o.optBoolean("useCounter", false),
        counterStart = o.optInt("counterStart", 1),
        counterStep = o.optInt("counterStep", 1),
        counterPadDigits = o.optInt("counterPadDigits", 3),
        sortOrder = enumOrDefault(o.optString("sortOrder"), BatchSortOrder.EXIF_DATE_ASC),
        caseTransform = enumOrDefault(o.optString("caseTransform"), RenameCaseTransform.ORIGINAL),
        extensionCase = enumOrDefault(o.optString("extensionCase"), RenameCaseTransform.LOWERCASE),
        randomizeLength = o.optInt("randomizeLength", 0),
        collisionPolicy = enumOrDefault(o.optString("collisionPolicy"), CollisionPolicy.APPEND_NUMBER)
    )

    private fun serializeOrganizeConfig(c: BatchOrganizeConfig) = JSONObject().apply {
        put("folderTemplate", c.folderTemplate)
        put("destinationRoot", c.destinationRoot)
        put("missingMetadataFallback", c.missingMetadataFallback)
        put("copyInsteadOfMove", c.copyInsteadOfMove)
        put("deleteEmptyFolders", c.deleteEmptyFolders)
        put("collisionPolicy", c.collisionPolicy.name)
    }

    private fun parseOrganizeConfig(o: JSONObject) = BatchOrganizeConfig(
        folderTemplate = o.optString("folderTemplate", "{YYYY}/{YYYY-MM}"),
        destinationRoot = o.optString("destinationRoot", ""),
        missingMetadataFallback = o.optString("missingMetadataFallback", "Unsorted"),
        copyInsteadOfMove = o.optBoolean("copyInsteadOfMove", false),
        deleteEmptyFolders = o.optBoolean("deleteEmptyFolders", false),
        collisionPolicy = enumOrDefault(o.optString("collisionPolicy"), CollisionPolicy.APPEND_NUMBER)
    )

    private fun serializeMoveConfig(c: BatchMoveConfig) = JSONObject().apply {
        put("destinationType", c.destinationType.name)
        put("localDestinationPath", c.localDestinationPath)
        put("smbRemoteName", c.smbRemoteName)
        put("smbRemotePath", c.smbRemotePath)
        put("preserveSubfolders", c.preserveSubfolders)
        put("copyInsteadOfMove", c.copyInsteadOfMove)
        put("deleteEmptyFolders", c.deleteEmptyFolders)
        put("collisionPolicy", c.collisionPolicy.name)
    }

    private fun parseMoveConfig(o: JSONObject) = BatchMoveConfig(
        destinationType = enumOrDefault(o.optString("destinationType"), DestinationStorageType.LOCAL_OR_SD),
        localDestinationPath = o.optString("localDestinationPath", ""),
        smbRemoteName = o.optString("smbRemoteName", ""),
        smbRemotePath = o.optString("smbRemotePath", ""),
        preserveSubfolders = o.optBoolean("preserveSubfolders", false),
        copyInsteadOfMove = o.optBoolean("copyInsteadOfMove", false),
        deleteEmptyFolders = o.optBoolean("deleteEmptyFolders", false),
        collisionPolicy = enumOrDefault(o.optString("collisionPolicy"), CollisionPolicy.APPEND_NUMBER)
    )

    private fun serializeExifEditConfig(c: BatchExifEditConfig) = JSONObject().apply {
        c.make?.let { put("make", it) }
        c.model?.let { put("model", it) }
        c.artist?.let { put("artist", it) }
        c.copyright?.let { put("copyright", it) }
        c.description?.let { put("description", it) }
        c.software?.let { put("software", it) }
        c.orientation?.let { put("orientation", it) }
        c.latitude?.let { put("latitude", it) }
        c.longitude?.let { put("longitude", it) }
        c.altitude?.let { put("altitude", it) }
        put("clearGps", c.clearGps)
        put("preserveFileModifiedDate", c.preserveFileModifiedDate)
    }

    private fun parseExifEditConfig(o: JSONObject) = BatchExifEditConfig(
        make = o.optNullableString("make"),
        model = o.optNullableString("model"),
        artist = o.optNullableString("artist"),
        copyright = o.optNullableString("copyright"),
        description = o.optNullableString("description"),
        software = o.optNullableString("software"),
        orientation = if (o.has("orientation") && !o.isNull("orientation")) o.optInt("orientation") else null,
        latitude = if (o.has("latitude") && !o.isNull("latitude")) o.optDouble("latitude") else null,
        longitude = if (o.has("longitude") && !o.isNull("longitude")) o.optDouble("longitude") else null,
        altitude = if (o.has("altitude") && !o.isNull("altitude")) o.optDouble("altitude") else null,
        clearGps = o.optBoolean("clearGps", false),
        preserveFileModifiedDate = o.optBoolean("preserveFileModifiedDate", true)
    )

    private fun serializeDateShiftConfig(c: BatchDateShiftConfig) = JSONObject().apply {
        put("deltaDays", c.deltaDays)
        put("deltaHours", c.deltaHours)
        put("deltaMinutes", c.deltaMinutes)
        put("deltaSeconds", c.deltaSeconds)
        put("syncFileModifiedDate", c.syncFileModifiedDate)
    }

    private fun parseDateShiftConfig(o: JSONObject) = BatchDateShiftConfig(
        deltaDays = o.optInt("deltaDays", 0),
        deltaHours = o.optInt("deltaHours", 0),
        deltaMinutes = o.optInt("deltaMinutes", 0),
        deltaSeconds = o.optInt("deltaSeconds", 0),
        syncFileModifiedDate = o.optBoolean("syncFileModifiedDate", true)
    )

    private fun serializeDateSetIncrementConfig(c: BatchDateSetIncrementConfig) = JSONObject().apply {
        put("baseEpochMillis", c.baseEpochMillis)
        put("incrementHours", c.incrementHours)
        put("incrementMinutes", c.incrementMinutes)
        put("incrementSeconds", c.incrementSeconds)
        put("sortOrder", c.sortOrder.name)
        put("syncFileModifiedDate", c.syncFileModifiedDate)
    }

    private fun parseDateSetIncrementConfig(o: JSONObject) = BatchDateSetIncrementConfig(
        baseEpochMillis = o.optLong("baseEpochMillis", System.currentTimeMillis()),
        incrementHours = o.optInt("incrementHours", 0),
        incrementMinutes = o.optInt("incrementMinutes", 0),
        incrementSeconds = o.optInt("incrementSeconds", 1),
        sortOrder = enumOrDefault(o.optString("sortOrder"), BatchSortOrder.NAME_ASC),
        syncFileModifiedDate = o.optBoolean("syncFileModifiedDate", true)
    )

    private fun serializeFilenameDateConfig(c: BatchFilenameDateConfig) = JSONObject().apply {
        put("customRegex", c.customRegex)
        put("customDateFormat", c.customDateFormat)
        put("writeExifDate", c.writeExifDate)
        put("writeFileModifiedDate", c.writeFileModifiedDate)
        put("onlyIfExifMissing", c.onlyIfExifMissing)
    }

    private fun parseFilenameDateConfig(o: JSONObject) = BatchFilenameDateConfig(
        customRegex = o.optString("customRegex", ""),
        customDateFormat = o.optString("customDateFormat", ""),
        writeExifDate = o.optBoolean("writeExifDate", true),
        writeFileModifiedDate = o.optBoolean("writeFileModifiedDate", true),
        onlyIfExifMissing = o.optBoolean("onlyIfExifMissing", true)
    )

    private fun serializeGpxConfig(c: BatchGpxConfig) = JSONObject().apply {
        put("gpxFilePath", c.gpxFilePath)
        put("maxTimeGapSeconds", c.maxTimeGapSeconds)
        put("cameraTimezoneOffsetSeconds", c.cameraTimezoneOffsetSeconds)
        put("interpolateTrackpoints", c.interpolateTrackpoints)
        put("overwriteExistingGps", c.overwriteExistingGps)
    }

    private fun parseGpxConfig(o: JSONObject) = BatchGpxConfig(
        gpxFilePath = o.optString("gpxFilePath", ""),
        maxTimeGapSeconds = o.optLong("maxTimeGapSeconds", 1_800L),
        cameraTimezoneOffsetSeconds = o.optLong("cameraTimezoneOffsetSeconds", 0L),
        interpolateTrackpoints = o.optBoolean("interpolateTrackpoints", true),
        overwriteExistingGps = o.optBoolean("overwriteExistingGps", false)
    )

    private fun serializeThumbnailConfig(c: BatchThumbnailConfig) = JSONObject().apply {
        put("maxDimensionPx", c.maxDimensionPx)
        put("jpegQuality", c.jpegQuality)
        put("onlyWhenMissing", c.onlyWhenMissing)
    }

    private fun parseThumbnailConfig(o: JSONObject) = BatchThumbnailConfig(
        maxDimensionPx = o.optInt("maxDimensionPx", 240),
        jpegQuality = o.optInt("jpegQuality", 82),
        onlyWhenMissing = o.optBoolean("onlyWhenMissing", true)
    )

    private fun serializeOptimizeConfig(c: BatchOptimizeConfig) = JSONObject().apply {
        put("maxWidthPx", c.maxWidthPx)
        put("maxHeightPx", c.maxHeightPx)
        put("scalePercent", c.scalePercent)
        put("quality", c.quality)
        put("format", c.format.name)
        put("preserveExif", c.preserveExif)
        put("replaceOriginal", c.replaceOriginal)
        put("outputFolderPath", c.outputFolderPath)
        put("skipIfOutputLarger", c.skipIfOutputLarger)
    }

    private fun parseOptimizeConfig(o: JSONObject) = BatchOptimizeConfig(
        maxWidthPx = o.optInt("maxWidthPx", 2048),
        maxHeightPx = o.optInt("maxHeightPx", 2048),
        scalePercent = o.optInt("scalePercent", 100),
        quality = o.optInt("quality", 82),
        format = enumOrDefault(o.optString("format"), OptimizeOutputFormat.WEBP_LOSSY),
        preserveExif = o.optBoolean("preserveExif", true),
        replaceOriginal = o.optBoolean("replaceOriginal", false),
        outputFolderPath = o.optString("outputFolderPath", ""),
        skipIfOutputLarger = o.optBoolean("skipIfOutputLarger", true)
    )
}
