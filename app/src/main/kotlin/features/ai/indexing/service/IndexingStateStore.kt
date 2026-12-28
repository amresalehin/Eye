package com.amresalehin.emregallery.ai.indexing.service

import android.content.Context
import android.os.SystemClock
import java.util.concurrent.ConcurrentHashMap
import com.amresalehin.emregallery.people.engine.FaceProcessingCoordinator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Single source of truth for in-memory [IndexingTaskSnapshot] state flows and
 * [android.content.SharedPreferences] persistence across all background indexing tasks.
 */
object IndexingStateStore {
    private val _stateVersion = MutableStateFlow(0L)
    val stateVersion: StateFlow<Long> = _stateVersion.asStateFlow()

    private val _taskStates = MutableStateFlow<Map<String, IndexingTaskSnapshot>>(emptyMap())
    val taskStates: StateFlow<Map<String, IndexingTaskSnapshot>> = _taskStates.asStateFlow()

    /** Identity-compared sentinel: "leave the stored error untouched". Pass null to clear it. */
    val KEEP_ERROR: String = String(charArrayOf('\u0000', 'k'))

    internal val RESUMABLE_TASKS: Set<String> = setOf(
        IndexingForegroundService.TASK_OCR,
        IndexingForegroundService.TASK_FACE,
        IndexingForegroundService.TASK_LOCATION,
        IndexingForegroundService.TASK_AI,
        IndexingForegroundService.TASK_SEMANTIC,
        IndexingForegroundService.TASK_KNOWLEDGE,
        IndexingForegroundService.TASK_SPEECH,
        IndexingForegroundService.TASK_VISUAL_GRAPH,
        IndexingForegroundService.TASK_BOOKMARKS
    )

    private const val KEY_VISUAL_GRAPH_MODE = "visual_graph_mode"
    private const val KEY_PENDING_RESUME_TASKS = "pending_timeout_resume_tasks"
    private const val KEY_UNFINISHED_TASKS = "unfinished_active_tasks"
    private const val KEY_AUTO_TASKS = "auto_catchup_tasks"
    private const val KEY_LAST_AUTO_PREFIX = "last_auto_run_"
    private const val AUTO_CATCHUP_MIN_INTERVAL_MS = 20L * 60 * 1000

    private val VALID_VISUAL_GRAPH_MODES = setOf(
        IndexingForegroundService.VISUAL_GRAPH_MODE_REBUILD,
        IndexingForegroundService.VISUAL_GRAPH_MODE_ENRICH,
        IndexingForegroundService.VISUAL_GRAPH_MODE_DEDUPE,
        IndexingForegroundService.VISUAL_GRAPH_MODE_GLINER_DOWNLOAD,
        IndexingForegroundService.VISUAL_GRAPH_MODE_GLINER_REMOVE
    )

    private val taskPrefsLock = Any()
    private const val PROGRESS_PREFS_PERSIST_INTERVAL_MS = 2_000L
    private val lastPrefsPersistMsByTask = ConcurrentHashMap<String, Long>()

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(IndexingForegroundService.STATE_PREFS, Context.MODE_PRIVATE)

    fun bumpStateVersion() {
        _stateVersion.update { it + 1L }
    }

    /**
     * Updates the in-memory snapshot and persisted SharedPreferences state for [task].
     * Returns `true` when at least one task is currently running and unpaused (so callers can refresh WakeLocks).
     */
    fun updateState(
        context: Context,
        task: String? = null,
        running: Boolean? = null,
        paused: Boolean? = null,
        processed: Int? = null,
        total: Int? = null,
        faces: Int? = null,
        failed: Int? = null,
        stage: String? = null,
        bytes: Long? = null,
        bytesTotal: Long? = null,
        speed: Long? = null,
        eta: Long? = null,
        engineId: String? = null,
        currentItemName: String? = null,
        currentItemStatus: String? = null,
        groupingStatus: String? = null,
        detectionState: String? = null,
        detectionProcessed: Int? = null,
        detectionTotal: Int? = null,
        embeddingState: String? = null,
        embeddingProcessed: Int? = null,
        embeddingTotal: Int? = null,
        clusteringState: String? = null,
        clusteringProcessed: Int? = null,
        clusteringTotal: Int? = null,
        photosWithFaces: Int? = null,
        located: Int? = null,
        error: String? = KEEP_ERROR
    ): Boolean {
        val sp = prefs(context)
        val keepError = error === KEEP_ERROR
        val effectiveTask = task ?: sp.getString(IndexingForegroundService.KEY_TASK, "") ?: ""
        var prevSnapshot: IndexingTaskSnapshot? = null
        var nextSnapshot: IndexingTaskSnapshot? = null
        var stateChanged = false
        if (effectiveTask.isNotBlank()) {
            _taskStates.update { current ->
                val prev = current[effectiveTask] ?: IndexingTaskSnapshot(task = effectiveTask)
                prevSnapshot = prev
                val updated = prev.copy(
                    running = running ?: prev.running,
                    paused = paused ?: prev.paused,
                    processed = processed ?: prev.processed,
                    total = total ?: prev.total,
                    faces = faces ?: prev.faces,
                    failed = failed ?: prev.failed,
                    photosWithFaces = photosWithFaces ?: prev.photosWithFaces,
                    located = located ?: prev.located,
                    stage = stage ?: prev.stage,
                    bytes = bytes ?: prev.bytes,
                    bytesTotal = bytesTotal ?: prev.bytesTotal,
                    speed = speed ?: prev.speed,
                    eta = eta ?: prev.eta,
                    engineId = engineId ?: prev.engineId,
                    currentItemName = currentItemName ?: prev.currentItemName,
                    currentItemStatus = currentItemStatus ?: prev.currentItemStatus,
                    groupingStatus = groupingStatus ?: prev.groupingStatus,
                    detectionState = detectionState ?: prev.detectionState,
                    detectionProcessed = detectionProcessed ?: prev.detectionProcessed,
                    detectionTotal = detectionTotal ?: prev.detectionTotal,
                    embeddingState = embeddingState ?: prev.embeddingState,
                    embeddingProcessed = embeddingProcessed ?: prev.embeddingProcessed,
                    embeddingTotal = embeddingTotal ?: prev.embeddingTotal,
                    clusteringState = clusteringState ?: prev.clusteringState,
                    clusteringProcessed = clusteringProcessed ?: prev.clusteringProcessed,
                    clusteringTotal = clusteringTotal ?: prev.clusteringTotal,
                    error = if (keepError) prev.error else error
                )
                nextSnapshot = updated
                if (updated == prev && current.containsKey(effectiveTask)) {
                    current
                } else {
                    stateChanged = true
                    current + (effectiveTask to updated)
                }
            }
        }
        val activeSnapshots = _taskStates.value.values.filter { it.running }
        val aggregateRunning = activeSnapshots.isNotEmpty()
        val aggregatePaused = aggregateRunning && activeSnapshots.all { it.paused }

        val lifecycleChanged = prevSnapshot == null || nextSnapshot == null ||
            prevSnapshot!!.running != nextSnapshot!!.running ||
            prevSnapshot!!.paused != nextSnapshot!!.paused ||
            prevSnapshot!!.stage != nextSnapshot!!.stage ||
            (!keepError && prevSnapshot!!.error != nextSnapshot!!.error)
        val completedNow = nextSnapshot != null && nextSnapshot!!.total > 0 && nextSnapshot!!.processed >= nextSnapshot!!.total
        val nowMs = SystemClock.elapsedRealtime()
        val lastPersistMs = if (effectiveTask.isNotBlank()) lastPrefsPersistMsByTask[effectiveTask] ?: 0L else 0L
        val shouldPersistPrefs = effectiveTask.isBlank() ||
            lifecycleChanged ||
            completedNow ||
            lastPersistMs == 0L ||
            (nowMs - lastPersistMs) >= PROGRESS_PREFS_PERSIST_INTERVAL_MS

        if (shouldPersistPrefs) {
            if (effectiveTask.isNotBlank()) {
                lastPrefsPersistMsByTask[effectiveTask] = nowMs
            }
            sp.edit().apply {
                if (task != null) putString(IndexingForegroundService.KEY_TASK, task)
                putBoolean(IndexingForegroundService.KEY_RUNNING, aggregateRunning)
                putBoolean(IndexingForegroundService.KEY_PAUSED, aggregatePaused)
                if (effectiveTask.isNotBlank()) {
                    if (running != null) putBoolean("running_$effectiveTask", running)
                    if (paused != null) putBoolean("paused_$effectiveTask", paused)
                    if (processed != null) putInt("processed_$effectiveTask", processed)
                    if (total != null) putInt("total_$effectiveTask", total)
                    if (!keepError) putString("error_$effectiveTask", error)
                }
                if (processed != null) putInt(IndexingForegroundService.KEY_PROCESSED, processed)
                if (total != null) putInt(IndexingForegroundService.KEY_TOTAL, total)
                if (faces != null) putInt(IndexingForegroundService.KEY_FACES, faces)
                if (failed != null) putInt(IndexingForegroundService.KEY_FAILED, failed)
                if (photosWithFaces != null) putInt(IndexingForegroundService.KEY_PHOTOS_WITH_FACES, photosWithFaces)
                if (stage != null) putString(IndexingForegroundService.KEY_STAGE, stage)
                if (bytes != null) putLong(IndexingForegroundService.KEY_BYTES, bytes)
                if (bytesTotal != null) putLong(IndexingForegroundService.KEY_BYTES_TOTAL, bytesTotal)
                if (speed != null) putLong(IndexingForegroundService.KEY_SPEED, speed)
                if (eta != null) putLong(IndexingForegroundService.KEY_ETA, eta)
                if (engineId != null) putString(IndexingForegroundService.KEY_ENGINE_ID, engineId)
                if (currentItemName != null) putString(IndexingForegroundService.KEY_CURRENT_ITEM_NAME, currentItemName)
                if (currentItemStatus != null) putString(IndexingForegroundService.KEY_CURRENT_ITEM_STATUS, currentItemStatus)
                if (groupingStatus != null) putString(IndexingForegroundService.KEY_GROUPING_STATUS, groupingStatus)
                if (detectionState != null) putString(IndexingForegroundService.KEY_DETECTION_STATE, detectionState)
                if (detectionProcessed != null) putInt(IndexingForegroundService.KEY_DETECTION_PROCESSED, detectionProcessed)
                if (detectionTotal != null) putInt(IndexingForegroundService.KEY_DETECTION_TOTAL, detectionTotal)
                if (embeddingState != null) putString(IndexingForegroundService.KEY_EMBEDDING_STATE, embeddingState)
                if (embeddingProcessed != null) putInt(IndexingForegroundService.KEY_EMBEDDING_PROCESSED, embeddingProcessed)
                if (embeddingTotal != null) putInt(IndexingForegroundService.KEY_EMBEDDING_TOTAL, embeddingTotal)
                if (clusteringState != null) putString(IndexingForegroundService.KEY_CLUSTERING_STATE, clusteringState)
                if (clusteringProcessed != null) putInt(IndexingForegroundService.KEY_CLUSTERING_PROCESSED, clusteringProcessed)
                if (clusteringTotal != null) putInt(IndexingForegroundService.KEY_CLUSTERING_TOTAL, clusteringTotal)
                if (!keepError) putString(IndexingForegroundService.KEY_ERROR, error)
                apply()
            }
        }
        if (stateChanged || lifecycleChanged) {
            _stateVersion.update { it + 1L }
        }
        if (effectiveTask == IndexingForegroundService.TASK_FACE ||
            effectiveTask == IndexingForegroundService.TASK_MODEL ||
            lifecycleChanged
        ) {
            FaceProcessingCoordinator.refreshState()
        }
        return aggregateRunning && !aggregatePaused
    }

    fun isTaskActiveInProcess(task: String): Boolean =
        _taskStates.value[task]?.running == true

    /**
     * Immediately flips [task] to running in-memory on Frame 0 before the foreground service
     * finishes AMS IPC startup. Returns the prior snapshot so callers can roll back on dispatch failure.
     */
    fun markOptimisticRunning(
        task: String,
        engineId: String? = null,
        statusText: String = "Starting…"
    ): IndexingTaskSnapshot? {
        if (task.isBlank()) return null
        var previous: IndexingTaskSnapshot? = null
        _taskStates.update { current ->
            val prev = current[task]
            previous = prev
            val base = prev ?: IndexingTaskSnapshot(task = task)
            val next = base.copy(
                running = true,
                paused = false,
                engineId = engineId ?: base.engineId,
                stage = if (task == IndexingForegroundService.TASK_MODEL || task == IndexingForegroundService.TASK_SEMANTIC_MODEL) {
                    base.stage.ifBlank { "starting" }
                } else {
                    base.stage
                },
                currentItemStatus = statusText,
                error = null
            )
            current + (task to next)
        }
        _stateVersion.update { it + 1L }
        return previous
    }

    /** Restores [task] to [previous] if dispatching the start Intent failed. */
    fun rollbackOptimisticState(task: String, previous: IndexingTaskSnapshot?) {
        if (task.isBlank()) return
        _taskStates.update { current ->
            if (previous == null) current - task else current + (task to previous)
        }
        _stateVersion.update { it + 1L }
    }

    /** Immediately reflects Pause/Resume in-memory on Frame 0 before service IPC delivers the command. */
    fun markOptimisticPaused(task: String?, paused: Boolean) {
        val keys = if (task != null) listOf(task) else _taskStates.value.keys.toList()
        var changed = false
        _taskStates.update { current ->
            var next = current
            for (k in keys) {
                val prev = next[k] ?: continue
                if (prev.running && prev.paused != paused) {
                    next = next + (k to prev.copy(paused = paused))
                    changed = true
                }
            }
            next
        }
        if (changed) _stateVersion.update { it + 1L }
    }

    /** Immediately reflects Stop/Cancel in-memory on Frame 0 before service IPC delivers the command. */
    fun markOptimisticCancelled(task: String?) {
        val keys = if (task != null) listOf(task) else _taskStates.value.keys.toList()
        var changed = false
        _taskStates.update { current ->
            var next = current
            for (k in keys) {
                val prev = next[k] ?: continue
                if (prev.running || prev.paused) {
                    next = next + (k to prev.copy(running = false, paused = false, error = "Cancelled"))
                    changed = true
                }
            }
            next
        }
        if (changed) _stateVersion.update { it + 1L }
    }

    fun markCancelledOffline(context: Context, task: String?) {
        val keysToStop = if (task != null) listOf(task) else _taskStates.value.keys.toList()
        _taskStates.update { current ->
            var next = current
            for (k in keysToStop) {
                val prev = next[k] ?: continue
                if (prev.running || prev.paused) {
                    next = next + (k to prev.copy(running = false, paused = false, error = "Cancelled"))
                }
            }
            next
        }
        clearStaleRunningState(context)
        _stateVersion.update { it + 1L }
    }

    fun clearStaleRunningState(context: Context) {
        if (_taskStates.value.values.any { it.running }) return
        val sp = prefs(context)
        if (sp.getBoolean(IndexingForegroundService.KEY_RUNNING, false) ||
            sp.getBoolean(IndexingForegroundService.KEY_PAUSED, false)
        ) {
            sp.edit()
                .putBoolean(IndexingForegroundService.KEY_RUNNING, false)
                .putBoolean(IndexingForegroundService.KEY_PAUSED, false)
                .apply()
        }
    }

    fun clearIdleTaskSnapshot(context: Context, task: String) {
        if (isTaskActiveInProcess(task)) return
        _taskStates.update { current ->
            if (current[task]?.running == true) current else current - task
        }
        runCatching {
            val sp = prefs(context)
            val editor = sp.edit()
                .remove("running_$task")
                .remove("paused_$task")
                .remove("processed_$task")
                .remove("total_$task")
                .remove("failed_$task")
                .remove("error_$task")
            if (_taskStates.value.values.none { it.running } &&
                sp.getString(IndexingForegroundService.KEY_TASK, "") == task
            ) {
                editor
                    .putBoolean(IndexingForegroundService.KEY_RUNNING, false)
                    .putBoolean(IndexingForegroundService.KEY_PAUSED, false)
                    .putInt(IndexingForegroundService.KEY_PROCESSED, 0)
                    .putInt(IndexingForegroundService.KEY_TOTAL, 0)
                    .putInt(IndexingForegroundService.KEY_FAILED, 0)
                    .remove(IndexingForegroundService.KEY_ERROR)
            }
            editor.apply()
        }
        _stateVersion.update { it + 1L }
    }

    fun saveVisualGraphMode(context: Context, mode: String) {
        prefs(context).edit().putString(KEY_VISUAL_GRAPH_MODE, mode).apply()
    }

    fun getVisualGraphMode(context: Context): String =
        prefs(context)
            .getString(KEY_VISUAL_GRAPH_MODE, IndexingForegroundService.VISUAL_GRAPH_MODE_REBUILD)
            ?.takeIf { it in VALID_VISUAL_GRAPH_MODES }
            ?: IndexingForegroundService.VISUAL_GRAPH_MODE_REBUILD

    fun clearVisualGraphMode(context: Context) {
        prefs(context).edit().remove(KEY_VISUAL_GRAPH_MODE).apply()
    }

    fun markTaskUnfinished(context: Context, task: String, unfinished: Boolean) {
        if (task !in RESUMABLE_TASKS) return
        synchronized(taskPrefsLock) {
            val sp = prefs(context)
            val cur = sp.getStringSet(KEY_UNFINISHED_TASKS, emptySet()).orEmpty()
            val next = if (unfinished) cur + task else cur - task
            if (next != cur) sp.edit().putStringSet(KEY_UNFINISHED_TASKS, next).apply()
        }
    }

    fun removePendingResumeTask(context: Context, task: String) {
        synchronized(taskPrefsLock) {
            val sp = prefs(context)
            val cur = sp.getStringSet(KEY_PENDING_RESUME_TASKS, emptySet()).orEmpty()
            if (task in cur) {
                sp.edit().putStringSet(KEY_PENDING_RESUME_TASKS, cur - task).apply()
            }
        }
    }

    fun getUnfinishedAndPendingTasks(context: Context): List<String> = synchronized(taskPrefsLock) {
        val sp = prefs(context)
        val pending = sp.getStringSet(KEY_PENDING_RESUME_TASKS, emptySet()).orEmpty()
        val unfinished = sp.getStringSet(KEY_UNFINISHED_TASKS, emptySet()).orEmpty()
        (pending + unfinished).filter { it in RESUMABLE_TASKS }.distinct()
    }

    fun savePendingResumeTasks(context: Context, tasks: List<String>) {
        val valid = tasks.filter { it in RESUMABLE_TASKS }.toSet()
        if (valid.isEmpty()) return
        synchronized(taskPrefsLock) {
            val sp = prefs(context)
            val merged = sp.getStringSet(KEY_PENDING_RESUME_TASKS, emptySet()).orEmpty() + valid
            sp.edit().putStringSet(KEY_PENDING_RESUME_TASKS, merged).apply()
        }
    }

    fun consumePendingAndReadUnfinishedTasks(context: Context): Pair<List<String>, List<String>> =
        synchronized(taskPrefsLock) {
            val sp = prefs(context)
            val timedOut = sp.getStringSet(KEY_PENDING_RESUME_TASKS, emptySet())
                ?.filter { it in RESUMABLE_TASKS }
                .orEmpty()
            val unfinished = sp.getStringSet(KEY_UNFINISHED_TASKS, emptySet())
                ?.filter { it in RESUMABLE_TASKS }
                .orEmpty()
            if (timedOut.isNotEmpty()) {
                sp.edit().remove(KEY_PENDING_RESUME_TASKS).apply()
            }
            timedOut to unfinished
        }

    /** Remembers which indexers the user turned on so new photos / killed runs are picked up later. */
    fun markAutoTask(context: Context, task: String, enabled: Boolean) {
        if (task !in RESUMABLE_TASKS) return
        synchronized(taskPrefsLock) {
            val sp = prefs(context)
            val cur = sp.getStringSet(KEY_AUTO_TASKS, emptySet()).orEmpty()
            val next = if (enabled) cur + task else cur - task
            if (next != cur) sp.edit().putStringSet(KEY_AUTO_TASKS, next).apply()
        }
    }

    fun claimDueAutoTasks(context: Context, nowMs: Long = System.currentTimeMillis()): List<String> =
        synchronized(taskPrefsLock) {
            val sp = prefs(context)
            val dueTasks = sp.getStringSet(KEY_AUTO_TASKS, emptySet()).orEmpty()
                .filter { it in RESUMABLE_TASKS }
                .filter { nowMs - sp.getLong(KEY_LAST_AUTO_PREFIX + it, 0L) >= AUTO_CATCHUP_MIN_INTERVAL_MS }
            if (dueTasks.isNotEmpty()) {
                sp.edit().apply { dueTasks.forEach { putLong(KEY_LAST_AUTO_PREFIX + it, nowMs) } }.apply()
            }
            dueTasks
        }
}
