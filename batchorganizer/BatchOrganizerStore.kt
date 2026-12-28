package com.amresalehin.emregallery.studio.batchorganizer

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Reactive state store for Batch Organizer presets, workflows, folder automation rules,
 * undo batches, and run logs.
 *
 * Delegates atomic JSON I/O, starter presets, and JSON codecs to dedicated modules
 * while preserving 100% API and test compatibility.
 */
object BatchOrganizerStore {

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
        val dir = BatchStoreJsonIo.storeDir(context)
        val presetsFile = File(dir, PRESETS_FILE)
        val loadedPresets = BatchStoreJsonIo.readJsonArray(presetsFile)?.let(::parsePresets)
        if (loadedPresets == null && !presetsFile.exists() && !File(dir, "$PRESETS_FILE.bak").exists()) {
            val defaults = BatchDefaultPresets.create()
            _presets.value = defaults
            BatchStoreJsonIo.writeJsonArrayAtomic(presetsFile, serializePresets(defaults))
        } else {
            _presets.value = loadedPresets ?: emptyList()
        }

        _workflows.value = BatchStoreJsonIo.readJsonArray(File(dir, WORKFLOWS_FILE))?.let(::parseWorkflows) ?: emptyList()
        _watchers.value = BatchStoreJsonIo.readJsonArray(File(dir, WATCHERS_FILE))?.let(::parseWatchers) ?: emptyList()
        _undoBatches.value = BatchStoreJsonIo.readJsonArray(File(dir, UNDO_FILE))?.let(BatchAutomationSerializer::parseUndoBatches) ?: emptyList()
        _runLogs.value = BatchStoreJsonIo.readJsonArray(File(dir, LOGS_FILE))?.let(BatchAutomationSerializer::parseRunLogs) ?: emptyList()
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
            BatchStoreJsonIo.writeJsonArrayAtomic(File(BatchStoreJsonIo.storeDir(context), PRESETS_FILE), serializePresets(current))
        }
    }

    fun deletePreset(context: Context, presetId: String) {
        synchronized(lock) {
            if (!loaded) reloadFromDiskLocked(context).also { loaded = true }
            val current = _presets.value.filterNot { it.id == presetId }
            _presets.value = current
            BatchStoreJsonIo.writeJsonArrayAtomic(File(BatchStoreJsonIo.storeDir(context), PRESETS_FILE), serializePresets(current))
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
            BatchStoreJsonIo.writeJsonArrayAtomic(File(BatchStoreJsonIo.storeDir(context), WORKFLOWS_FILE), serializeWorkflows(current))
        }
    }

    fun deleteWorkflow(context: Context, workflowId: String) {
        synchronized(lock) {
            if (!loaded) reloadFromDiskLocked(context).also { loaded = true }
            val current = _workflows.value.filterNot { it.id == workflowId }
            _workflows.value = current
            BatchStoreJsonIo.writeJsonArrayAtomic(File(BatchStoreJsonIo.storeDir(context), WORKFLOWS_FILE), serializeWorkflows(current))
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
            BatchStoreJsonIo.writeJsonArrayAtomic(File(BatchStoreJsonIo.storeDir(context), WORKFLOWS_FILE), serializeWorkflows(current))
        }
    }

    fun upsertWatcher(context: Context, rule: FolderAutomationRule) {
        synchronized(lock) {
            if (!loaded) reloadFromDiskLocked(context).also { loaded = true }
            val current = _watchers.value.toMutableList()
            val idx = current.indexOfFirst { it.id == rule.id }
            if (idx >= 0) current[idx] = rule else current.add(0, rule)
            _watchers.value = current
            BatchStoreJsonIo.writeJsonArrayAtomic(File(BatchStoreJsonIo.storeDir(context), WATCHERS_FILE), serializeWatchers(current))
        }
    }

    fun deleteWatcher(context: Context, ruleId: String) {
        synchronized(lock) {
            if (!loaded) reloadFromDiskLocked(context).also { loaded = true }
            val current = _watchers.value.filterNot { it.id == ruleId }
            _watchers.value = current
            BatchStoreJsonIo.writeJsonArrayAtomic(File(BatchStoreJsonIo.storeDir(context), WATCHERS_FILE), serializeWatchers(current))
        }
    }

    fun markWatcherTriggered(context: Context, ruleId: String, timestampMillis: Long = System.currentTimeMillis()) {
        synchronized(lock) {
            if (!loaded) reloadFromDiskLocked(context).also { loaded = true }
            val current = _watchers.value.map {
                if (it.id == ruleId) it.copy(lastTriggeredMillis = timestampMillis) else it
            }
            _watchers.value = current
            BatchStoreJsonIo.writeJsonArrayAtomic(File(BatchStoreJsonIo.storeDir(context), WATCHERS_FILE), serializeWatchers(current))
        }
    }

    fun pushUndoBatch(context: Context, batch: BatchUndoBatch) {
        if (batch.operations.isEmpty()) return
        synchronized(lock) {
            if (!loaded) reloadFromDiskLocked(context).also { loaded = true }
            val updated = (listOf(batch) + _undoBatches.value).take(MAX_UNDO_BATCHES)
            _undoBatches.value = updated
            BatchStoreJsonIo.writeJsonArrayAtomic(File(BatchStoreJsonIo.storeDir(context), UNDO_FILE), BatchAutomationSerializer.serializeUndoBatches(updated))
        }
    }

    fun removeUndoBatch(context: Context, batchId: String) {
        synchronized(lock) {
            if (!loaded) reloadFromDiskLocked(context).also { loaded = true }
            val updated = _undoBatches.value.filterNot { it.id == batchId }
            _undoBatches.value = updated
            BatchStoreJsonIo.writeJsonArrayAtomic(File(BatchStoreJsonIo.storeDir(context), UNDO_FILE), BatchAutomationSerializer.serializeUndoBatches(updated))
        }
    }

    fun appendRunLog(context: Context, entry: BatchRunLogEntry) {
        synchronized(lock) {
            if (!loaded) reloadFromDiskLocked(context).also { loaded = true }
            val updated = (listOf(entry) + _runLogs.value).take(MAX_RUN_LOGS)
            _runLogs.value = updated
            BatchStoreJsonIo.writeJsonArrayAtomic(File(BatchStoreJsonIo.storeDir(context), LOGS_FILE), BatchAutomationSerializer.serializeRunLogs(updated))
        }
    }

    fun clearRunLogs(context: Context) {
        synchronized(lock) {
            if (!loaded) reloadFromDiskLocked(context).also { loaded = true }
            _runLogs.value = emptyList()
            BatchStoreJsonIo.writeJsonArrayAtomic(File(BatchStoreJsonIo.storeDir(context), LOGS_FILE), JSONArray())
        }
    }

    // --- Serialization Delegates (internal for unit tests) ---

    internal fun serializePresets(items: List<BatchPreset>): JSONArray =
        BatchPresetSerializer.serializePresets(items)

    internal fun parsePresets(array: JSONArray): List<BatchPreset> =
        BatchPresetSerializer.parsePresets(array)

    internal fun serializePreset(p: BatchPreset): JSONObject =
        BatchPresetSerializer.serializePreset(p)

    internal fun parsePreset(o: JSONObject): BatchPreset =
        BatchPresetSerializer.parsePreset(o)

    internal fun serializeWorkflows(items: List<BatchWorkflow>): JSONArray =
        BatchAutomationSerializer.serializeWorkflows(items)

    internal fun parseWorkflows(arr: JSONArray): List<BatchWorkflow> =
        BatchAutomationSerializer.parseWorkflows(arr)

    internal fun serializeWatchers(items: List<FolderAutomationRule>): JSONArray =
        BatchAutomationSerializer.serializeWatchers(items)

    internal fun parseWatchers(arr: JSONArray): List<FolderAutomationRule> =
        BatchAutomationSerializer.parseWatchers(arr)
}
