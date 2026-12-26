package com.amresalehin.emregallery.studio.batchorganizer

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Atomic JSON + `.bak` persistent store for Batch Organizer presets, workflows,
 * folder automation rules, undo batches, and run logs.
 */
object BatchOrganizerStore {

    private const val DIR_NAME = "batch_organizer"
    private const val PRESETS_FILE = "presets.json"
    private const val WORKFLOWS_FILE = "workflows.json"
    private const val WATCHERS_FILE = "watchers.json"
    private const val UNDO_FILE = "undo_batches.json"
    private const val LOGS_FILE = "run_logs.json"
    private const val MAX_UNDO_BATCHES = Int.MAX_VALUE
    private const val MAX_RUN_LOGS = Int.MAX_VALUE

    private val lock = Any()

    @Volatile
    private var loaded = false

    private val _presets = MutableStateFlow<List<BatchPreset>>(emptyList())
    val presets: StateFlow<List<BatchPreset>> = _presets.asStateFlow()

    private val _workflows = MutableStateFlow<List<BatchWorkflow>>(emptyList())
    val workflows: StateFlow<List<BatchWorkflow>> = _workflows.asStateFlow()

    private val _watchers = MutableStateFlow<List<FolderAutomationRule>>(emptyList())
    val watchers: StateFlow<List<FolderAutomationRule>> = _watchers.asStateFlow()

    private val _undoBatches = MutableStateFlow<List<BatchUndoBatch>>(emptyList())
    val undoBatches: StateFlow<List<BatchUndoBatch>> = _undoBatches.asStateFlow()

    private val _runLogs = MutableStateFlow<List<BatchRunLogEntry>>(emptyList())
    val runLogs: StateFlow<List<BatchRunLogEntry>> = _runLogs.asStateFlow()

    private fun storeDir(context: Context): File =
        File((context.applicationContext ?: context).filesDir, DIR_NAME).apply { mkdirs() }

    fun ensureLoaded(context: Context) {
        if (loaded) return
        synchronized(lock) {
            if (loaded) return
            reloadFromDiskLocked(context)
            loaded = true
        }
    }

    fun reloadFromDisk(context: Context) {
        synchronized(lock) {
            reloadFromDiskLocked(context)
            loaded = true
        }
    }

    private fun reloadFromDiskLocked(context: Context) {
        val dir = storeDir(context)
        val presetsFile = File(dir, PRESETS_FILE)
        val loadedPresets = readJsonArray(presetsFile)?.let(::parsePresets)
        if (loadedPresets == null && !presetsFile.exists() && !File(dir, "$PRESETS_FILE.bak").exists()) {
            val defaults = defaultPresets()
            _presets.value = defaults
            writeJsonArrayAtomic(presetsFile, serializePresets(defaults))
        } else {
            _presets.value = loadedPresets ?: emptyList()
        }

        _workflows.value = readJsonArray(File(dir, WORKFLOWS_FILE))?.let(::parseWorkflows) ?: emptyList()
        _watchers.value = readJsonArray(File(dir, WATCHERS_FILE))?.let(::parseWatchers) ?: emptyList()
        _undoBatches.value = readJsonArray(File(dir, UNDO_FILE))?.let(::parseUndoBatches) ?: emptyList()
        _runLogs.value = readJsonArray(File(dir, LOGS_FILE))?.let(::parseRunLogs) ?: emptyList()
    }

    fun upsertPreset(context: Context, preset: BatchPreset) {
        synchronized(lock) {
            if (!loaded) reloadFromDiskLocked(context).also { loaded = true }
            val now = System.currentTimeMillis()
            val updated = preset.copy(updatedAtMillis = now)
            val current = _presets.value.toMutableList()
            val idx = current.indexOfFirst { it.id == updated.id }
            if (idx >= 0) current[idx] = updated else current.add(0, updated)
            _presets.value = current
            writeJsonArrayAtomic(File(storeDir(context), PRESETS_FILE), serializePresets(current))
        }
    }

    fun deletePreset(context: Context, presetId: String) {
        synchronized(lock) {
            if (!loaded) reloadFromDiskLocked(context).also { loaded = true }
            val current = _presets.value.filterNot { it.id == presetId }
            _presets.value = current
            writeJsonArrayAtomic(File(storeDir(context), PRESETS_FILE), serializePresets(current))
        }
    }

    fun findPresetByIdOrName(context: Context, idOrName: String): BatchPreset? {
        ensureLoaded(context)
        val q = idOrName.trim()
        return _presets.value.firstOrNull { it.id == q }
            ?: _presets.value.firstOrNull { it.name.equals(q, ignoreCase = true) }
    }

    fun upsertWorkflow(context: Context, workflow: BatchWorkflow) {
        synchronized(lock) {
            if (!loaded) reloadFromDiskLocked(context).also { loaded = true }
            val current = _workflows.value.toMutableList()
            val idx = current.indexOfFirst { it.id == workflow.id }
            if (idx >= 0) current[idx] = workflow else current.add(0, workflow)
            _workflows.value = current
            writeJsonArrayAtomic(File(storeDir(context), WORKFLOWS_FILE), serializeWorkflows(current))
        }
    }

    fun deleteWorkflow(context: Context, workflowId: String) {
        synchronized(lock) {
            if (!loaded) reloadFromDiskLocked(context).also { loaded = true }
            val current = _workflows.value.filterNot { it.id == workflowId }
            _workflows.value = current
            writeJsonArrayAtomic(File(storeDir(context), WORKFLOWS_FILE), serializeWorkflows(current))
        }
    }

    fun findWorkflowByIdOrName(context: Context, idOrName: String): BatchWorkflow? {
        ensureLoaded(context)
        val q = idOrName.trim()
        return _workflows.value.firstOrNull { it.id == q }
            ?: _workflows.value.firstOrNull { it.name.equals(q, ignoreCase = true) }
    }

    fun markWorkflowRun(context: Context, workflowId: String, timestampMillis: Long = System.currentTimeMillis()) {
        synchronized(lock) {
            if (!loaded) reloadFromDiskLocked(context).also { loaded = true }
            val current = _workflows.value.map {
                if (it.id == workflowId) it.copy(lastRunMillis = timestampMillis) else it
            }
            _workflows.value = current
            writeJsonArrayAtomic(File(storeDir(context), WORKFLOWS_FILE), serializeWorkflows(current))
        }
    }

    fun upsertWatcher(context: Context, rule: FolderAutomationRule) {
        synchronized(lock) {
            if (!loaded) reloadFromDiskLocked(context).also { loaded = true }
            val current = _watchers.value.toMutableList()
            val idx = current.indexOfFirst { it.id == rule.id }
            if (idx >= 0) current[idx] = rule else current.add(0, rule)
            _watchers.value = current
            writeJsonArrayAtomic(File(storeDir(context), WATCHERS_FILE), serializeWatchers(current))
        }
    }

    fun deleteWatcher(context: Context, ruleId: String) {
        synchronized(lock) {
            if (!loaded) reloadFromDiskLocked(context).also { loaded = true }
            val current = _watchers.value.filterNot { it.id == ruleId }
            _watchers.value = current
            writeJsonArrayAtomic(File(storeDir(context), WATCHERS_FILE), serializeWatchers(current))
        }
    }

    fun markWatcherTriggered(context: Context, ruleId: String, timestampMillis: Long = System.currentTimeMillis()) {
        synchronized(lock) {
            if (!loaded) reloadFromDiskLocked(context).also { loaded = true }
            val current = _watchers.value.map {
                if (it.id == ruleId) it.copy(lastTriggeredMillis = timestampMillis) else it
            }
            _watchers.value = current
            writeJsonArrayAtomic(File(storeDir(context), WATCHERS_FILE), serializeWatchers(current))
        }
    }

    fun pushUndoBatch(context: Context, batch: BatchUndoBatch) {
        if (batch.operations.isEmpty()) return
        synchronized(lock) {
            if (!loaded) reloadFromDiskLocked(context).also { loaded = true }
            val updated = (listOf(batch) + _undoBatches.value).take(MAX_UNDO_BATCHES)
            _undoBatches.value = updated
            writeJsonArrayAtomic(File(storeDir(context), UNDO_FILE), serializeUndoBatches(updated))
        }
    }

    fun removeUndoBatch(context: Context, batchId: String) {
        synchronized(lock) {
            if (!loaded) reloadFromDiskLocked(context).also { loaded = true }
            val updated = _undoBatches.value.filterNot { it.id == batchId }
            _undoBatches.value = updated
            writeJsonArrayAtomic(File(storeDir(context), UNDO_FILE), serializeUndoBatches(updated))
        }
    }

    fun appendRunLog(context: Context, entry: BatchRunLogEntry) {
        synchronized(lock) {
            if (!loaded) reloadFromDiskLocked(context).also { loaded = true }
            val updated = (listOf(entry) + _runLogs.value).take(MAX_RUN_LOGS)
            _runLogs.value = updated
            writeJsonArrayAtomic(File(storeDir(context), LOGS_FILE), serializeRunLogs(updated))
        }
    }

    fun clearRunLogs(context: Context) {
        synchronized(lock) {
            if (!loaded) reloadFromDiskLocked(context).also { loaded = true }
            _runLogs.value = emptyList()
            writeJsonArrayAtomic(File(storeDir(context), LOGS_FILE), JSONArray())
        }
    }

    private fun defaultPresets(): List<BatchPreset> = listOf(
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

    // --- Atomic JSON I/O ---

    private fun readJsonArray(file: File): JSONArray? {
        val primary = runCatching {
            if (file.isFile) JSONArray(file.readText(Charsets.UTF_8)) else null
        }.getOrNull()
        if (primary != null) return primary
        val bak = File(file.parentFile, "${file.name}.bak")
        return runCatching {
            if (bak.isFile) JSONArray(bak.readText(Charsets.UTF_8)) else null
        }.getOrNull()
    }

    private fun writeJsonArrayAtomic(file: File, array: JSONArray) {
        val dir = file.parentFile ?: return
        dir.mkdirs()
        val tmp = File(dir, "${file.name}.tmp")
        val bak = File(dir, "${file.name}.bak")
        runCatching {
            val content = array.toString(2)
            tmp.writeText(content, Charsets.UTF_8)
            if (file.exists()) {
                file.copyTo(bak, overwrite = true)
            }
            if (!tmp.renameTo(file)) {
                file.writeText(content, Charsets.UTF_8)
                tmp.delete()
            }
        }
    }

    // --- Serialization (internal for unit tests) ---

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

    internal fun serializeWorkflows(items: List<BatchWorkflow>): JSONArray = JSONArray().apply {
        items.forEach { w ->
            put(JSONObject().apply {
                put("id", w.id)
                put("name", w.name)
                put("presetIds", JSONArray(w.presetIds))
                put("enabled", w.enabled)
                w.lastRunMillis?.let { put("lastRunMillis", it) }
                put("createdAtMillis", w.createdAtMillis)
                put("schedule", JSONObject().apply {
                    put("mode", w.schedule.mode.name)
                    put("intervalHours", w.schedule.intervalHours)
                    put("daysOfWeek", JSONArray(w.schedule.daysOfWeek.toList()))
                    put("hourOfDay", w.schedule.hourOfDay)
                    put("minute", w.schedule.minute)
                    put("requireWifi", w.schedule.requireWifi)
                    put("requireCharging", w.schedule.requireCharging)
                })
            })
        }
    }

    internal fun parseWorkflows(arr: JSONArray): List<BatchWorkflow> =
        (0 until arr.length()).mapNotNull { i ->
            runCatching {
                val o = arr.getJSONObject(i)
                val s = o.optJSONObject("schedule")
                val days = s?.optJSONArray("daysOfWeek")?.let { d ->
                    (0 until d.length()).map { d.getInt(it) }.toSet()
                } ?: setOf(1, 2, 3, 4, 5, 6, 7)
                BatchWorkflow(
                    id = o.optString("id").ifBlank { java.util.UUID.randomUUID().toString() },
                    name = o.optString("name", "Workflow"),
                    presetIds = o.optJSONArray("presetIds").toStringList(),
                    schedule = WorkflowSchedule(
                        mode = enumOrDefault(s?.optString("mode") ?: "", WorkflowScheduleMode.MANUAL),
                        intervalHours = s?.optInt("intervalHours", 24) ?: 24,
                        daysOfWeek = days,
                        hourOfDay = s?.optInt("hourOfDay", 2) ?: 2,
                        minute = s?.optInt("minute", 0) ?: 0,
                        requireWifi = s?.optBoolean("requireWifi", false) ?: false,
                        requireCharging = s?.optBoolean("requireCharging", false) ?: false
                    ),
                    enabled = o.optBoolean("enabled", true),
                    lastRunMillis = if (o.has("lastRunMillis") && !o.isNull("lastRunMillis")) o.optLong("lastRunMillis") else null,
                    createdAtMillis = o.optLong("createdAtMillis", System.currentTimeMillis())
                )
            }.getOrNull()
        }

    internal fun serializeWatchers(items: List<FolderAutomationRule>): JSONArray = JSONArray().apply {
        items.forEach { r ->
            put(JSONObject().apply {
                put("id", r.id)
                put("name", r.name)
                put("watchFolderPath", r.watchFolderPath)
                r.presetId?.let { put("presetId", it) }
                r.workflowId?.let { put("workflowId", it) }
                put("settleDelaySeconds", r.settleDelaySeconds)
                put("includeSubfolders", r.includeSubfolders)
                put("enabled", r.enabled)
                r.lastTriggeredMillis?.let { put("lastTriggeredMillis", it) }
                put("createdAtMillis", r.createdAtMillis)
            })
        }
    }

    internal fun parseWatchers(arr: JSONArray): List<FolderAutomationRule> =
        (0 until arr.length()).mapNotNull { i ->
            runCatching {
                val o = arr.getJSONObject(i)
                FolderAutomationRule(
                    id = o.optString("id").ifBlank { java.util.UUID.randomUUID().toString() },
                    name = o.optString("name", "Watcher"),
                    watchFolderPath = o.optString("watchFolderPath", ""),
                    presetId = o.optNullableString("presetId"),
                    workflowId = o.optNullableString("workflowId"),
                    settleDelaySeconds = o.optInt("settleDelaySeconds", 5),
                    includeSubfolders = o.optBoolean("includeSubfolders", false),
                    enabled = o.optBoolean("enabled", true),
                    lastTriggeredMillis = if (o.has("lastTriggeredMillis") && !o.isNull("lastTriggeredMillis")) o.optLong("lastTriggeredMillis") else null,
                    createdAtMillis = o.optLong("createdAtMillis", System.currentTimeMillis())
                )
            }.getOrNull()
        }

    private fun serializeUndoBatches(items: List<BatchUndoBatch>): JSONArray = JSONArray().apply {
        items.forEach { b ->
            put(JSONObject().apply {
                put("id", b.id)
                put("label", b.label)
                put("timestampMillis", b.timestampMillis)
                put("operations", JSONArray().apply {
                    b.operations.forEach { op ->
                        put(JSONObject().apply {
                            put("fromPath", op.fromPath)
                            put("toPath", op.toPath)
                            put("wasCopy", op.wasCopy)
                        })
                    }
                })
            })
        }
    }

    private fun parseUndoBatches(arr: JSONArray): List<BatchUndoBatch> =
        (0 until arr.length()).mapNotNull { i ->
            runCatching {
                val o = arr.getJSONObject(i)
                val opsArr = o.optJSONArray("operations") ?: JSONArray()
                val ops = (0 until opsArr.length()).mapNotNull { j ->
                    val op = opsArr.optJSONObject(j) ?: return@mapNotNull null
                    BatchUndoOperation(
                        fromPath = op.optString("fromPath"),
                        toPath = op.optString("toPath"),
                        wasCopy = op.optBoolean("wasCopy", false)
                    )
                }
                BatchUndoBatch(
                    id = o.optString("id"),
                    label = o.optString("label"),
                    timestampMillis = o.optLong("timestampMillis"),
                    operations = ops
                )
            }.getOrNull()
        }

    private fun serializeRunLogs(items: List<BatchRunLogEntry>): JSONArray = JSONArray().apply {
        items.forEach { e ->
            put(JSONObject().apply {
                put("id", e.id)
                put("timestampMillis", e.timestampMillis)
                put("trigger", e.trigger)
                put("title", e.title)
                put("processed", e.processed)
                put("skipped", e.skipped)
                put("failed", e.failed)
                put("bytesSaved", e.bytesSaved)
                put("summary", e.summary)
            })
        }
    }

    private fun parseRunLogs(arr: JSONArray): List<BatchRunLogEntry> =
        (0 until arr.length()).mapNotNull { i ->
            runCatching {
                val o = arr.getJSONObject(i)
                BatchRunLogEntry(
                    id = o.optString("id"),
                    timestampMillis = o.optLong("timestampMillis"),
                    trigger = o.optString("trigger", "Manual"),
                    title = o.optString("title", ""),
                    processed = o.optInt("processed", 0),
                    skipped = o.optInt("skipped", 0),
                    failed = o.optInt("failed", 0),
                    bytesSaved = o.optLong("bytesSaved", 0L),
                    summary = o.optString("summary", "")
                )
            }.getOrNull()
        }

    private fun JSONArray?.toStringList(): List<String> {
        if (this == null) return emptyList()
        return (0 until length()).mapNotNull { optString(it).takeIf { s -> s.isNotEmpty() } }
    }

    private fun JSONObject.optNullableString(key: String): String? =
        if (has(key) && !isNull(key)) optString(key) else null

    private inline fun <reified T : Enum<T>> enumOrDefault(name: String, default: T): T =
        enumValues<T>().firstOrNull { it.name == name } ?: default
}
