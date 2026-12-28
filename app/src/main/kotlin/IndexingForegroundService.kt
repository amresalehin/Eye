package com.amresalehin.emregallery

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.content.ContextCompat
import com.amresalehin.emregallery.core.ui.UiResponsivenessCoordinator
import com.amresalehin.emregallery.intelligence.indexing.runners.AiVisionIndexingRunner
import com.amresalehin.emregallery.intelligence.indexing.runners.BookmarkIndexingRunner
import com.amresalehin.emregallery.intelligence.indexing.runners.FaceIndexingRunner
import com.amresalehin.emregallery.intelligence.indexing.runners.KnowledgeIndexingRunner
import com.amresalehin.emregallery.intelligence.indexing.runners.LocationIndexingRunner
import com.amresalehin.emregallery.intelligence.indexing.runners.OcrIndexingRunner
import com.amresalehin.emregallery.intelligence.indexing.runners.SemanticIndexingRunner
import com.amresalehin.emregallery.intelligence.indexing.runners.SpeechIndexingRunner
import com.amresalehin.emregallery.intelligence.indexing.runners.VisualGraphIndexingRunner
import com.amresalehin.emregallery.intelligence.indexing.service.IndexingNotificationController
import com.amresalehin.emregallery.intelligence.indexing.service.IndexingResumeCoordinator
import com.amresalehin.emregallery.intelligence.indexing.service.IndexingRunnerContext
import com.amresalehin.emregallery.intelligence.indexing.service.IndexingStateStore
import com.amresalehin.emregallery.intelligence.indexing.service.IndexingWakeLockManager
import com.amresalehin.emregallery.intelligence.ocr.MlKitLanguage
import com.amresalehin.emregallery.intelligence.ocr.vlm.LlamaCppBridge
import com.amresalehin.emregallery.people.engine.YoloFaceConstants
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Snapshot of an indexing task's progress, status, and error state.
 */
data class IndexingTaskSnapshot(
    val task: String,
    val running: Boolean = false,
    val paused: Boolean = false,
    val processed: Int = 0,
    val total: Int = 0,
    val faces: Int = -1,
    val failed: Int = -1,
    val photosWithFaces: Int = -1,
    val located: Int = -1,
    val stage: String = "",
    val bytes: Long = 0L,
    val bytesTotal: Long = 0L,
    val speed: Long = 0L,
    val eta: Long = 0L,
    val engineId: String = YoloFaceConstants.ENGINE_ID,
    val currentItemName: String = "",
    val currentItemStatus: String = "",
    val groupingStatus: String = "",
    val detectionState: String = "PENDING",
    val detectionProcessed: Int = 0,
    val detectionTotal: Int = 0,
    val embeddingState: String = "PENDING",
    val embeddingProcessed: Int = 0,
    val embeddingTotal: Int = 0,
    val clusteringState: String = "PENDING",
    val clusteringProcessed: Int = 0,
    val clusteringTotal: Int = 0,
    val error: String? = null
)

/**
 * Thin Android [Service] shell owning foreground lifecycle, job registry, WakeLock leases,
 * and notification dispatch for background indexing.
 *
 * State persistence lives in [IndexingStateStore], notifications in [IndexingNotificationController],
 * WakeLocks in [IndexingWakeLockManager], auto-resumption in [IndexingResumeCoordinator],
 * and each indexing pipeline in `intelligence/indexing/runners/`.
 */
class IndexingForegroundService : Service() {
    private val serviceScope = CoroutineScope(
        SupervisorJob() + UiResponsivenessCoordinator.backgroundIndexingDispatcher
    )
    private val taskJobs = ConcurrentHashMap<String, Job>()
    private val pauseSignals = ConcurrentHashMap<String, MutableStateFlow<Boolean>>()
    private val timedOutTasks = ConcurrentHashMap.newKeySet<String>()
    private val jobLock = Any()
    private val activeNativeVlmUsers = AtomicInteger(0)

    @Volatile
    private var isServiceDestroyed = false

    private val wakeLockManager by lazy { IndexingWakeLockManager(applicationContext) }

    private val notificationController by lazy {
        IndexingNotificationController(
            context = this,
            isTaskJobActive = { task -> taskJobs[task]?.isActive == true },
            hasAnyActiveJob = { taskJobs.values.any { it.isActive } },
            isTaskPaused = { task -> pauseSignalFor(task).value },
            isServiceDestroyed = { isServiceDestroyed }
        )
    }

    private val runnerContext: IndexingRunnerContext by lazy {
        object : IndexingRunnerContext {
            override val appContext: Context get() = applicationContext

            override fun pauseSignalFor(task: String): StateFlow<Boolean> =
                this@IndexingForegroundService.pauseSignalFor(task)

            override suspend fun awaitResume(task: String, waitForUiIdle: Boolean) {
                this@IndexingForegroundService.pauseSignalFor(task).first { paused -> !paused }
                if (waitForUiIdle) {
                    UiResponsivenessCoordinator.awaitUiIdle()
                }
                currentCoroutineContext().ensureActive()
            }

            override fun postProgress(
                taskKey: String,
                title: String,
                message: String,
                progress: Int,
                max: Int,
                force: Boolean
            ) {
                notificationController.postProgress(taskKey, title, message, progress, max, force)
            }

            override fun refreshAggregateNotification(force: Boolean) {
                notificationController.refreshAggregateNotification(force)
            }

            override fun refreshWakeLockLease() {
                this@IndexingForegroundService.refreshWakeLockLease()
            }

            override suspend fun acquireNativeVlmUser() {
                UiResponsivenessCoordinator.nativeVlmMutex.withLock {
                    activeNativeVlmUsers.incrementAndGet()
                }
            }

            override suspend fun releaseNativeVlmUser() {
                withContext(NonCancellable) {
                    UiResponsivenessCoordinator.nativeVlmMutex.withLock {
                        if (activeNativeVlmUsers.decrementAndGet() <= 0) {
                            activeNativeVlmUsers.set(0)
                            runCatching { LlamaCppBridge.release() }
                        }
                    }
                }
            }
        }
    }

    private val ocrRunner by lazy { OcrIndexingRunner(runnerContext) }
    private val faceRunner by lazy { FaceIndexingRunner(runnerContext) }
    private val locationRunner by lazy { LocationIndexingRunner(runnerContext) }
    private val bookmarkRunner by lazy { BookmarkIndexingRunner(runnerContext) }
    private val aiVisionRunner by lazy { AiVisionIndexingRunner(runnerContext) }
    private val speechRunner by lazy { SpeechIndexingRunner(runnerContext) }
    private val visualGraphRunner by lazy { VisualGraphIndexingRunner(runnerContext) }
    private val knowledgeRunner by lazy { KnowledgeIndexingRunner(runnerContext) }
    private val semanticRunner by lazy { SemanticIndexingRunner(runnerContext) }

    private fun pauseSignalFor(task: String): MutableStateFlow<Boolean> =
        pauseSignals.getOrPut(task) { MutableStateFlow(false) }

    private fun updateWakeLockState() {
        val anyActiveUnpaused = synchronized(jobLock) {
            taskJobs.entries.any { (task, job) -> job.isActive && !pauseSignalFor(task).value }
        }
        wakeLockManager.updateState(anyActiveUnpaused, isServiceDestroyed)
    }

    private fun refreshWakeLockLease() {
        val anyActive = synchronized(jobLock) { taskJobs.values.any { it.isActive } }
        wakeLockManager.refreshLease(anyActive, isServiceDestroyed)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isServiceDestroyed = false
        AppNotifications.ensureChannels(this)
    }

    private fun stopServiceIfIdle() {
        val shouldStop = synchronized(jobLock) { taskJobs.values.none { it.isActive } }
        if (shouldStop) {
            wakeLockManager.release()
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
            AppNotifications.safeCancel(this, AppNotifications.INDEXING_NOTIFICATION_ID)
            stopSelf()
        } else {
            updateWakeLockState()
            notificationController.refreshAggregateNotification(force = true)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) {
            return handleNullIntentRestart()
        }
        val action = intent.action ?: ACTION_STATUS
        val requestedTask = intent.getStringExtra(EXTRA_TASK)
        return when (action) {
            ACTION_CANCEL -> handleCancel(requestedTask)
            ACTION_PAUSE -> handlePause(requestedTask)
            ACTION_RESUME -> handleResume(requestedTask)
            ACTION_STATUS -> handleStatus()
            else -> launchTask(action, intent)
        }
    }

    private fun handleNullIntentRestart(): Int {
        val pending = getUnfinishedAndPendingTasks(applicationContext)
        if (pending.isNotEmpty()) {
            val initialNotification = notificationController.buildAggregateNotificationOrNull()
                ?: notificationController.buildNotification("Indexing", "Resuming…", 0, 0, paused = false)
            try {
                startForegroundCompat(initialNotification)
            } catch (e: Exception) {
                val isFgsStartBlocked = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    e is ForegroundServiceStartNotAllowedException) ||
                    e is SecurityException ||
                    e is IllegalStateException
                if (!isFgsStartBlocked) throw e
                Log.w(TAG, "Cannot start foreground on START_STICKY restart; deferring resume", e)
                IndexingResumeWorker.enqueue(applicationContext, pending)
                stopSelf()
                return START_NOT_STICKY
            }
            serviceScope.launch {
                resumePendingTimeoutTasksIfAny(applicationContext)
            }
            return START_STICKY
        }
        stopServiceIfIdle()
        return START_NOT_STICKY
    }

    private fun handleCancel(requestedTask: String?): Int {
        val targets = if (requestedTask != null) {
            listOf(requestedTask)
        } else {
            val activeSnapshotKeys = taskStates.value.filterValues { it.running || it.paused }.keys
            (taskJobs.keys + activeSnapshotKeys + getUnfinishedAndPendingTasks(applicationContext)).distinct()
        }
        if (requestedTask == null) {
            IndexingStateStore.RESUMABLE_TASKS.forEach {
                markAutoTask(applicationContext, it, false)
                markTaskUnfinished(applicationContext, it, false)
                removePendingResumeTask(applicationContext, it)
            }
            IndexingStateStore.clearVisualGraphMode(applicationContext)
            IndexingResumeWorker.cancel(applicationContext)
        }
        for (t in targets) {
            synchronized(jobLock) { taskJobs.remove(t) }?.cancel()
            markAutoTask(applicationContext, t, false)
            markTaskUnfinished(applicationContext, t, false)
            removePendingResumeTask(applicationContext, t)
            if (t == TASK_VISUAL_GRAPH) IndexingStateStore.clearVisualGraphMode(applicationContext)
            pauseSignalFor(t).value = false
            updateState(task = t, running = false, paused = false, error = "Cancelled")
        }
        if (requestedTask != null && getUnfinishedAndPendingTasks(applicationContext).isEmpty()) {
            IndexingResumeWorker.cancel(applicationContext)
        }
        stopServiceIfIdle()
        return START_NOT_STICKY
    }

    private fun handlePause(requestedTask: String?): Int {
        val activeTargets = (if (requestedTask != null) listOf(requestedTask) else taskJobs.keys.toList())
            .filter { taskJobs[it]?.isActive == true }
        if (activeTargets.isEmpty()) {
            stopServiceIfIdle()
            return START_NOT_STICKY
        }
        for (t in activeTargets) {
            pauseSignalFor(t).value = true
            updateState(task = t, paused = true)
        }
        updateWakeLockState()
        notificationController.refreshAggregateNotification(force = true)
        return START_STICKY
    }

    private fun handleResume(requestedTask: String?): Int {
        val activeTargets = (if (requestedTask != null) listOf(requestedTask) else taskJobs.keys.toList())
            .filter { taskJobs[it]?.isActive == true }
        if (activeTargets.isEmpty()) {
            if (requestedTask != null) {
                pauseSignalFor(requestedTask).value = false
                updateState(task = requestedTask, running = false, paused = false)
                if (requestedTask in IndexingStateStore.RESUMABLE_TASKS) {
                    serviceScope.launch {
                        if (canAutoRunTask(applicationContext, requestedTask)) {
                            startResumableTask(applicationContext, requestedTask)
                        }
                    }
                    return START_STICKY
                }
                stopServiceIfIdle()
                return START_NOT_STICKY
            }
            val restartTargets = getUnfinishedAndPendingTasks(applicationContext)
            if (restartTargets.isNotEmpty()) {
                savePendingResumeTasks(applicationContext, restartTargets)
                serviceScope.launch {
                    resumePendingTimeoutTasksIfAny(applicationContext)
                }
                return START_STICKY
            }
            stopServiceIfIdle()
            return START_NOT_STICKY
        }
        for (t in activeTargets) {
            pauseSignalFor(t).value = false
            updateState(task = t, paused = false)
        }
        updateWakeLockState()
        notificationController.refreshAggregateNotification(force = true)
        return START_STICKY
    }

    private fun handleStatus(): Int {
        val activeKeys = taskJobs.filterValues { it.isActive }.keys
        if (activeKeys.isEmpty()) {
            taskStates.value.values.filter { it.running || it.paused }.forEach { snap ->
                updateState(task = snap.task, running = false, paused = false, error = null)
            }
            stopServiceIfIdle()
        } else {
            IndexingStateStore.bumpStateVersion()
            notificationController.refreshAggregateNotification(force = true)
        }
        return START_NOT_STICKY
    }

    private fun launchTask(action: String, intent: Intent): Int {
        val taskKey = taskKeyForAction(action) ?: return START_NOT_STICKY
        val title = IndexingNotificationController.taskDisplayName(taskKey)
        val initialNotification = notificationController.buildAggregateNotificationOrNull()
            ?: notificationController.buildNotification(title, "Starting…", 0, 0, paused = false)
        try {
            startForegroundCompat(initialNotification)
        } catch (e: Throwable) {
            Log.w(TAG, "startForeground rejected for $action: ${e.message}", e)
        }

        // Allow different indexers to run concurrently; guard only against duplicate launches of the same task slot.
        synchronized(jobLock) {
            if (taskJobs[taskKey]?.isActive == true) {
                notificationController.refreshAggregateNotification(force = true)
                return START_STICKY
            }
        }

        pauseSignalFor(taskKey).value = false
        updateState(task = taskKey, running = true, paused = false, error = null)
        if (taskKey in IndexingStateStore.RESUMABLE_TASKS) {
            if (taskKey != TASK_SPEECH && taskKey != TASK_VISUAL_GRAPH) {
                markAutoTask(applicationContext, taskKey, true)
            }
            markTaskUnfinished(applicationContext, taskKey, true)
            removePendingResumeTask(applicationContext, taskKey)
        }

        val job = serviceScope.launch(start = CoroutineStart.LAZY) {
            try {
                val finalError = executeTaskAction(action, intent)
                if (taskKey in IndexingStateStore.RESUMABLE_TASKS && finalError == null) {
                    markTaskUnfinished(applicationContext, taskKey, false)
                }
                if (taskKey == TASK_VISUAL_GRAPH && finalError == null) {
                    IndexingStateStore.clearVisualGraphMode(applicationContext)
                }
                updateState(task = taskKey, running = false, paused = false, error = finalError)
            } catch (cancelled: CancellationException) {
                val wasTimedOut = timedOutTasks.remove(taskKey) || cancelled.message == TIMEOUT_CANCEL_REASON
                if (!wasTimedOut) {
                    updateState(task = taskKey, running = false, paused = false, error = "Cancelled")
                }
                throw cancelled
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                Log.e(TAG, "Task $taskKey failed", e)
                updateState(task = taskKey, running = false, paused = false, error = e.localizedMessage ?: e.javaClass.simpleName)
            } finally {
                val selfJob = coroutineContext[Job]
                synchronized(jobLock) {
                    if (selfJob != null) {
                        taskJobs.remove(taskKey, selfJob)
                    } else {
                        taskJobs.remove(taskKey)
                    }
                }
                pauseSignalFor(taskKey).value = false
                stopServiceIfIdle()
            }
        }

        synchronized(jobLock) {
            if (taskJobs[taskKey]?.isActive == true) {
                job.cancel()
                return START_STICKY
            }
            taskJobs[taskKey] = job
        }
        updateWakeLockState()
        notificationController.refreshAggregateNotification(force = true)
        job.start()
        return START_STICKY
    }

    private suspend fun executeTaskAction(action: String, intent: Intent): String? = when (action) {
        ACTION_START_OCR -> ocrRunner.run(
            languages = intent.getStringArrayListExtra(EXTRA_LANGUAGES)?.ifEmpty { arrayListOf("eng") } ?: arrayListOf("eng"),
            mlKitLanguages = intent.getStringArrayListExtra(EXTRA_MLKIT_LANGUAGES)
                ?.ifEmpty { arrayListOf(MlKitLanguage.LATIN.code) }
                ?: arrayListOf(MlKitLanguage.LATIN.code),
            ppOcrPacks = intent.getStringArrayListExtra(EXTRA_PPOCR_PACKS)?.ifEmpty { arrayListOf("en") } ?: arrayListOf("en"),
            rescanAll = intent.getBooleanExtra(EXTRA_RESCAN_ALL, false),
            modelId = intent.getStringExtra(EXTRA_MODEL) ?: "fast",
            engineId = intent.getStringExtra(EXTRA_ENGINE_ID) ?: "tesseract"
        )
        ACTION_START_FACE -> {
            faceRunner.runFace(
                rescanAll = intent.getBooleanExtra(EXTRA_RESCAN_ALL, false),
                engineId = intent.getStringExtra(EXTRA_ENGINE_ID) ?: YoloFaceConstants.ENGINE_ID,
                retryFailedOnly = intent.getBooleanExtra(EXTRA_RETRY_FAILED_ONLY, false),
                folderFilter = intent.getStringArrayListExtra(EXTRA_FOLDERS)?.toSet()
            )
            null
        }
        ACTION_START_LOCATION -> {
            locationRunner.run(rescanAll = intent.getBooleanExtra(EXTRA_RESCAN_ALL, false))
            null
        }
        ACTION_DOWNLOAD_MODEL -> {
            faceRunner.downloadModel(
                force = intent.getBooleanExtra(EXTRA_FORCE, false),
                engineId = intent.getStringExtra(EXTRA_ENGINE_ID) ?: YoloFaceConstants.ENGINE_ID
            )
            null
        }
        ACTION_START_AI -> aiVisionRunner.run(
            rescanAll = intent.getBooleanExtra(EXTRA_RESCAN_ALL, false),
            retryFailedOnly = intent.getBooleanExtra(EXTRA_RETRY_FAILED_ONLY, false)
        )
        ACTION_START_SEMANTIC -> semanticRunner.run(
            rescanAll = intent.getBooleanExtra(EXTRA_RESCAN_ALL, false)
        )
        ACTION_DOWNLOAD_SEMANTIC_MODEL -> {
            semanticRunner.downloadModel(force = intent.getBooleanExtra(EXTRA_FORCE, false))
            null
        }
        ACTION_START_KNOWLEDGE -> knowledgeRunner.run(
            rescanAll = intent.getBooleanExtra(EXTRA_RESCAN_ALL, false)
        )
        ACTION_START_SPEECH -> speechRunner.run(
            rescanAll = intent.getBooleanExtra(EXTRA_RESCAN_ALL, false),
            retryFailedOnly = intent.getBooleanExtra(EXTRA_RETRY_FAILED_ONLY, false)
        )
        ACTION_START_VISUAL_GRAPH -> visualGraphRunner.run(
            mode = intent.getStringExtra(EXTRA_VISUAL_GRAPH_MODE) ?: getVisualGraphMode(applicationContext)
        )
        ACTION_START_BOOKMARKS -> bookmarkRunner.run(
            rescanAll = intent.getBooleanExtra(EXTRA_RESCAN_ALL, false)
        )
        else -> null
    }

    private fun taskKeyForAction(action: String): String? = when (action) {
        ACTION_START_OCR -> TASK_OCR
        ACTION_START_FACE -> TASK_FACE
        ACTION_START_LOCATION -> TASK_LOCATION
        ACTION_DOWNLOAD_MODEL -> TASK_MODEL
        ACTION_START_AI -> TASK_AI
        ACTION_START_SEMANTIC -> TASK_SEMANTIC
        ACTION_DOWNLOAD_SEMANTIC_MODEL -> TASK_SEMANTIC_MODEL
        ACTION_START_KNOWLEDGE -> TASK_KNOWLEDGE
        ACTION_START_SPEECH -> TASK_SPEECH
        ACTION_START_VISUAL_GRAPH -> TASK_VISUAL_GRAPH
        ACTION_START_BOOKMARKS -> TASK_BOOKMARKS
        else -> null
    }

    private fun updateState(
        task: String? = null,
        running: Boolean? = null,
        paused: Boolean? = null,
        error: String? = IndexingStateStore.KEEP_ERROR
    ) {
        runnerContext.updateState(task = task, running = running, paused = paused, error = error)
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // On-device ML indexing is compute, not data transfer: use specialUse on Android 14+
            // (no 6h dataSync cap); fall back to dataSync where specialUse does not exist.
            val type = if (Build.VERSION.SDK_INT >= 34) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            }
            startForeground(AppNotifications.INDEXING_NOTIFICATION_ID, notification, type)
        } else {
            startForeground(AppNotifications.INDEXING_NOTIFICATION_ID, notification)
        }
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        Log.w(TAG, "Foreground service timeout reached (type=$fgsType); stopping gracefully")
        val resumableTasks = mutableListOf<String>()
        for ((taskKey, job) in taskJobs.entries.toList()) {
            val wasPaused = pauseSignalFor(taskKey).value
            timedOutTasks.add(taskKey)
            taskJobs.remove(taskKey, job)
            job.cancel(CancellationException(TIMEOUT_CANCEL_REASON))
            pauseSignalFor(taskKey).value = false
            updateState(
                task = taskKey,
                running = false,
                paused = false,
                error = if (wasPaused) null else "Paused by Android background time limit"
            )
            if (wasPaused) {
                markTaskUnfinished(applicationContext, taskKey, false)
            } else if (taskKey in IndexingStateStore.RESUMABLE_TASKS) {
                resumableTasks.add(taskKey)
            }
        }
        if (resumableTasks.isNotEmpty()) {
            IndexingResumeWorker.enqueue(applicationContext, resumableTasks)
        }
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        AppNotifications.safeCancel(this, AppNotifications.INDEXING_NOTIFICATION_ID)
        stopSelf(startId)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val activeResumable = synchronized(jobLock) {
            taskJobs.entries
                .filter { it.value.isActive && it.key in IndexingStateStore.RESUMABLE_TASKS && !pauseSignalFor(it.key).value }
                .map { it.key }
        }
        if (activeResumable.isNotEmpty()) {
            savePendingResumeTasks(applicationContext, activeResumable)
            IndexingResumeWorker.enqueue(applicationContext, activeResumable)
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        isServiceDestroyed = true
        val (activeResumable, pausedTasks) = synchronized(jobLock) {
            val resumable = taskJobs.entries
                .filter { it.value.isActive && it.key in IndexingStateStore.RESUMABLE_TASKS && !pauseSignalFor(it.key).value }
                .map { it.key }
            val paused = taskJobs.entries
                .filter { it.value.isActive && pauseSignalFor(it.key).value }
                .map { it.key }
            taskJobs.values.forEach { it.cancel() }
            taskJobs.clear()
            wakeLockManager.release()
            resumable to paused
        }
        for (pausedTask in pausedTasks) {
            markTaskUnfinished(applicationContext, pausedTask, false)
        }
        if (activeResumable.isNotEmpty()) {
            savePendingResumeTasks(applicationContext, activeResumable)
            IndexingResumeWorker.enqueue(applicationContext, activeResumable)
        }
        val activeKeys = taskStates.value.values.filter { it.running }.map { it.task }
        for (taskKey in activeKeys) {
            pauseSignalFor(taskKey).value = false
            updateState(task = taskKey, running = false, paused = false)
        }
        AppNotifications.safeCancel(this, AppNotifications.INDEXING_NOTIFICATION_ID)
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "IndexingService"
        private const val TIMEOUT_CANCEL_REASON = "Foreground service time limit reached"

        val stateVersion: StateFlow<Long> get() = IndexingStateStore.stateVersion
        val taskStates: StateFlow<Map<String, IndexingTaskSnapshot>> get() = IndexingStateStore.taskStates

        const val STATE_PREFS = "indexing_service_state"
        const val KEY_TASK = "task"
        const val KEY_RUNNING = "running"
        const val KEY_PAUSED = "paused"
        const val KEY_PROCESSED = "processed"
        const val KEY_TOTAL = "total"
        const val KEY_FACES = "faces"
        const val KEY_FAILED = "failed"
        const val KEY_STAGE = "stage"
        const val KEY_BYTES = "bytes"
        const val KEY_BYTES_TOTAL = "bytes_total"
        const val KEY_SPEED = "speed"
        const val KEY_ETA = "eta"
        const val KEY_CURRENT_ITEM_NAME = "current_item_name"
        const val KEY_CURRENT_ITEM_STATUS = "current_item_status"
        const val KEY_GROUPING_STATUS = "grouping_status"
        const val KEY_DETECTION_STATE = "detection_state"
        const val KEY_DETECTION_PROCESSED = "detection_processed"
        const val KEY_DETECTION_TOTAL = "detection_total"
        const val KEY_EMBEDDING_STATE = "embedding_state"
        const val KEY_EMBEDDING_PROCESSED = "embedding_processed"
        const val KEY_EMBEDDING_TOTAL = "embedding_total"
        const val KEY_CLUSTERING_STATE = "clustering_state"
        const val KEY_CLUSTERING_PROCESSED = "clustering_processed"
        const val KEY_CLUSTERING_TOTAL = "clustering_total"
        const val KEY_ERROR = "error"
        const val KEY_ENGINE_ID = "engine_id"
        const val KEY_PHOTOS_WITH_FACES = "photos_with_faces"

        const val TASK_LOCATION = "location"
        const val TASK_AI = "ai"
        const val TASK_OCR = "ocr"
        const val TASK_FACE = "face"
        const val TASK_MODEL = "model"
        const val TASK_SEMANTIC = "semantic"
        const val TASK_SEMANTIC_MODEL = "semantic_model"
        const val TASK_KNOWLEDGE = "knowledge"
        const val TASK_SPEECH = "speech"
        const val TASK_VISUAL_GRAPH = "visual_graph"
        const val TASK_BOOKMARKS = "bookmarks"

        const val VISUAL_GRAPH_MODE_REBUILD = "rebuild"
        const val VISUAL_GRAPH_MODE_ENRICH = "enrich"
        const val VISUAL_GRAPH_MODE_DEDUPE = "dedupe"
        const val VISUAL_GRAPH_MODE_GLINER_DOWNLOAD = "gliner_download"
        const val VISUAL_GRAPH_MODE_GLINER_REMOVE = "gliner_remove"

        internal const val ACTION_PAUSE = "com.amresalehin.emregallery.indexing.PAUSE"
        internal const val ACTION_RESUME = "com.amresalehin.emregallery.indexing.RESUME"
        internal const val ACTION_CANCEL = "com.amresalehin.emregallery.indexing.CANCEL"

        private const val ACTION_START_OCR = "com.amresalehin.emregallery.indexing.START_OCR"
        private const val ACTION_START_FACE = "com.amresalehin.emregallery.indexing.START_FACE"
        private const val ACTION_START_LOCATION = "com.amresalehin.emregallery.indexing.START_LOCATION"
        private const val ACTION_DOWNLOAD_MODEL = "com.amresalehin.emregallery.indexing.DOWNLOAD_MODEL"
        private const val ACTION_START_AI = "com.amresalehin.emregallery.indexing.START_AI"
        private const val ACTION_START_SEMANTIC = "com.amresalehin.emregallery.indexing.START_SEMANTIC"
        private const val ACTION_DOWNLOAD_SEMANTIC_MODEL = "com.amresalehin.emregallery.indexing.DOWNLOAD_SEMANTIC_MODEL"
        private const val ACTION_START_KNOWLEDGE = "com.amresalehin.emregallery.indexing.START_KNOWLEDGE"
        private const val ACTION_START_SPEECH = "com.amresalehin.emregallery.indexing.START_SPEECH"
        private const val ACTION_START_VISUAL_GRAPH = "com.amresalehin.emregallery.indexing.START_VISUAL_GRAPH"
        private const val ACTION_START_BOOKMARKS = "com.amresalehin.emregallery.indexing.START_BOOKMARKS"
        private const val ACTION_STATUS = "com.amresalehin.emregallery.indexing.STATUS"

        private const val EXTRA_LANGUAGES = "languages"
        private const val EXTRA_MLKIT_LANGUAGES = "mlkit_languages"
        private const val EXTRA_PPOCR_PACKS = "ppocr_packs"
        private const val EXTRA_RESCAN_ALL = "rescan_all"
        private const val EXTRA_MODEL = "ocr_model"
        private const val EXTRA_FORCE = "force"
        private const val EXTRA_VISUAL_GRAPH_MODE = "visual_graph_mode"

        const val EXTRA_ENGINE_ID = "engine_id"
        const val EXTRA_RETRY_FAILED_ONLY = "retry_failed_only"
        const val EXTRA_FOLDERS = "face_indexing_folders"
        const val EXTRA_TASK = "task"

        private fun command(context: Context, action: String, configure: Intent.() -> Unit = {}): Boolean {
            val intent = Intent(context, IndexingForegroundService::class.java).setAction(action).apply(configure)
            return if (action == ACTION_PAUSE || action == ACTION_RESUME || action == ACTION_CANCEL || action == ACTION_STATUS) {
                runCatching {
                    context.startService(intent)
                    true
                }.onFailure { err ->
                    Log.w(TAG, "Ignored background startService for $action: ${err.message}")
                }.getOrDefault(false)
            } else {
                runCatching {
                    ContextCompat.startForegroundService(context, intent)
                    true
                }.onFailure { err ->
                    Log.w(TAG, "startForegroundService failed for $action: ${err.message}", err)
                }.getOrElse {
                    runCatching {
                        context.startService(intent)
                        true
                    }.getOrDefault(false)
                }
            }
        }

        fun startOcr(
            context: Context,
            languages: List<String>,
            rescanAll: Boolean = false,
            modelId: String = "fast",
            engineId: String = "tesseract",
            mlKitLanguages: List<String> = listOf(MlKitLanguage.LATIN.code),
            ppOcrPacks: List<String> = listOf("en")
        ) = command(context, ACTION_START_OCR) {
            putStringArrayListExtra(EXTRA_LANGUAGES, ArrayList(languages))
            putStringArrayListExtra(EXTRA_MLKIT_LANGUAGES, ArrayList(mlKitLanguages))
            putStringArrayListExtra(EXTRA_PPOCR_PACKS, ArrayList(ppOcrPacks))
            putExtra(EXTRA_RESCAN_ALL, rescanAll)
            putExtra(EXTRA_MODEL, modelId)
            putExtra(EXTRA_ENGINE_ID, engineId)
        }

        fun startFace(
            context: Context,
            rescanAll: Boolean = false,
            engineId: String = YoloFaceConstants.ENGINE_ID,
            folders: List<String>? = null
        ) = command(context, ACTION_START_FACE) {
            putExtra(EXTRA_RESCAN_ALL, rescanAll)
            putExtra(EXTRA_ENGINE_ID, engineId)
            if (folders != null) {
                putStringArrayListExtra(EXTRA_FOLDERS, ArrayList(folders))
            }
        }

        fun retryFailedFaces(
            context: Context,
            engineId: String = YoloFaceConstants.ENGINE_ID
        ) = command(context, ACTION_START_FACE) {
            putExtra(EXTRA_RETRY_FAILED_ONLY, true)
            putExtra(EXTRA_ENGINE_ID, engineId)
        }

        fun startLocation(context: Context, rescanAll: Boolean = false) =
            command(context, ACTION_START_LOCATION) {
                putExtra(EXTRA_RESCAN_ALL, rescanAll)
            }

        fun downloadModel(
            context: Context,
            force: Boolean = false,
            engineId: String = YoloFaceConstants.ENGINE_ID
        ) = command(context, ACTION_DOWNLOAD_MODEL) {
            putExtra(EXTRA_FORCE, force)
            putExtra(EXTRA_ENGINE_ID, engineId)
        }

        fun startBookmarks(
            context: Context,
            rescanAll: Boolean = false
        ) = command(context, ACTION_START_BOOKMARKS) {
            putExtra(EXTRA_RESCAN_ALL, rescanAll)
        }

        fun startAi(
            context: Context,
            rescanAll: Boolean = false,
            retryFailedOnly: Boolean = false
        ) = command(context, ACTION_START_AI) {
            putExtra(EXTRA_RESCAN_ALL, rescanAll)
            putExtra(EXTRA_RETRY_FAILED_ONLY, retryFailedOnly)
        }

        fun startSemantic(
            context: Context,
            rescanAll: Boolean = false
        ) = command(context, ACTION_START_SEMANTIC) {
            putExtra(EXTRA_RESCAN_ALL, rescanAll)
        }

        fun startKnowledge(
            context: Context,
            rescanAll: Boolean = false
        ) = command(context, ACTION_START_KNOWLEDGE) {
            putExtra(EXTRA_RESCAN_ALL, rescanAll)
        }

        fun startSpeechTranscription(
            context: Context,
            rescanAll: Boolean = false,
            retryFailedOnly: Boolean = false
        ) = command(context, ACTION_START_SPEECH) {
            putExtra(EXTRA_RESCAN_ALL, rescanAll)
            putExtra(EXTRA_RETRY_FAILED_ONLY, retryFailedOnly)
        }

        fun startVisualGraph(context: Context, mode: String? = null): Boolean {
            val appCtx = context.applicationContext
            if (mode != null) {
                IndexingStateStore.saveVisualGraphMode(appCtx, mode)
            }
            val selectedMode = IndexingStateStore.getVisualGraphMode(appCtx)
            return command(appCtx, ACTION_START_VISUAL_GRAPH) {
                putExtra(EXTRA_VISUAL_GRAPH_MODE, selectedMode)
            }
        }

        fun getVisualGraphMode(context: Context): String =
            IndexingStateStore.getVisualGraphMode(context)

        fun downloadSemanticModel(
            context: Context,
            force: Boolean = false
        ) = command(context, ACTION_DOWNLOAD_SEMANTIC_MODEL) {
            putExtra(EXTRA_FORCE, force)
        }

        fun pause(context: Context, task: String? = null) = command(context, ACTION_PAUSE) {
            if (task != null) putExtra(EXTRA_TASK, task)
        }

        fun resume(context: Context, task: String? = null) = command(context, ACTION_RESUME) {
            if (task != null) putExtra(EXTRA_TASK, task)
        }

        fun cancel(context: Context, task: String? = null) {
            val appCtx = context.applicationContext
            if (task == null) {
                IndexingStateStore.RESUMABLE_TASKS.forEach {
                    markAutoTask(appCtx, it, false)
                    markTaskUnfinished(appCtx, it, false)
                    removePendingResumeTask(appCtx, it)
                }
                IndexingStateStore.clearVisualGraphMode(appCtx)
                IndexingResumeWorker.cancel(appCtx)
            } else {
                markAutoTask(appCtx, task, false)
                markTaskUnfinished(appCtx, task, false)
                removePendingResumeTask(appCtx, task)
                if (task == TASK_VISUAL_GRAPH) IndexingStateStore.clearVisualGraphMode(appCtx)
                if (getUnfinishedAndPendingTasks(appCtx).isEmpty()) {
                    IndexingResumeWorker.cancel(appCtx)
                }
            }
            val dispatched = command(context, ACTION_CANCEL) {
                if (task != null) putExtra(EXTRA_TASK, task)
            }
            if (!dispatched) {
                IndexingStateStore.markCancelledOffline(appCtx, task)
            }
        }

        suspend fun cancelAndAwaitIdle(context: Context, timeoutMs: Long = 10_000L) {
            val hadActive = taskStates.value.values.any { it.running }
            cancel(context)
            if (hadActive) {
                withTimeoutOrNull(timeoutMs) {
                    taskStates.first { states -> states.values.none { it.running } }
                }
                delay(100L)
            }
        }

        fun markTaskUnfinished(context: Context, task: String, unfinished: Boolean) =
            IndexingStateStore.markTaskUnfinished(context, task, unfinished)

        fun removePendingResumeTask(context: Context, task: String) =
            IndexingStateStore.removePendingResumeTask(context, task)

        fun getUnfinishedAndPendingTasks(context: Context): List<String> =
            IndexingStateStore.getUnfinishedAndPendingTasks(context)

        fun savePendingResumeTasks(context: Context, tasks: List<String>) =
            IndexingStateStore.savePendingResumeTasks(context, tasks)

        fun markAutoTask(context: Context, task: String, enabled: Boolean) =
            IndexingStateStore.markAutoTask(context, task, enabled)

        suspend fun canAutoRunTask(context: Context, task: String): Boolean =
            IndexingResumeCoordinator.canAutoRunTask(context, task)

        suspend fun startResumableTask(context: Context, task: String): Boolean =
            IndexingResumeCoordinator.startResumableTask(context, task)

        suspend fun resumePendingTimeoutTasksIfAny(context: Context) =
            IndexingResumeCoordinator.resumePendingTimeoutTasksIfAny(context)

        fun isTaskActiveInProcess(task: String): Boolean =
            IndexingStateStore.isTaskActiveInProcess(task)

        fun clearStaleRunningState(context: Context) =
            IndexingStateStore.clearStaleRunningState(context)

        fun clearIdleTaskSnapshot(context: Context, task: String) =
            IndexingStateStore.clearIdleTaskSnapshot(context, task)

        fun status(context: Context) = command(context, ACTION_STATUS)
    }
}
