package com.amresalehin.emregallery

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import com.amresalehin.emregallery.core.ui.UiResponsivenessCoordinator
import com.amresalehin.emregallery.intelligence.indexing.service.IndexingNotificationController
import com.amresalehin.emregallery.intelligence.indexing.service.IndexingRunnerContext
import com.amresalehin.emregallery.intelligence.indexing.service.IndexingStateStore
import com.amresalehin.emregallery.intelligence.indexing.service.IndexingWakeLockManager
import com.amresalehin.emregallery.intelligence.ocr.vlm.LlamaCppBridge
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
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Owns foreground-service job registry, pause signals, WakeLock leases, native VLM ref-counting,
 * aggregate notification coordination, and timeout/destroy/restart lifecycle handling.
 */
internal class IndexingServiceLifecycleController(
    private val serviceContext: Context,
    private val appContext: Context,
    private val startForegroundCompat: (Notification) -> Unit,
    private val stopForegroundRemove: () -> Unit,
    private val stopSelfService: () -> Unit,
    private val stopSelfWithStartId: (Int) -> Unit
) {
    private companion object {
        const val TAG = "IndexingService"
        const val TIMEOUT_CANCEL_REASON = "Foreground service time limit reached"
    }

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

    private val wakeLockManager by lazy { IndexingWakeLockManager(appContext) }

    private val notificationController by lazy {
        IndexingNotificationController(
            context = serviceContext,
            isTaskJobActive = { task -> taskJobs[task]?.isActive == true },
            hasAnyActiveJob = { taskJobs.values.any { it.isActive } },
            isTaskPaused = { task -> pauseSignalFor(task).value },
            isServiceDestroyed = { isServiceDestroyed }
        )
    }

    private val runnerContext: IndexingRunnerContext by lazy {
        object : IndexingRunnerContext {
            override val appContext: Context get() = this@IndexingServiceLifecycleController.appContext

            override fun pauseSignalFor(task: String): StateFlow<Boolean> =
                this@IndexingServiceLifecycleController.pauseSignalFor(task)

            override suspend fun awaitResume(task: String, waitForUiIdle: Boolean) {
                this@IndexingServiceLifecycleController.pauseSignalFor(task).first { paused -> !paused }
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
                this@IndexingServiceLifecycleController.refreshWakeLockLease()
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

    private val taskExecutor by lazy { IndexingServiceTaskExecutor(runnerContext) }

    fun onCreate() {
        isServiceDestroyed = false
    }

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

    private fun stopServiceIfIdle() {
        val shouldStop = synchronized(jobLock) { taskJobs.values.none { it.isActive } }
        if (shouldStop) {
            wakeLockManager.release()
            runCatching { stopForegroundRemove() }
            AppNotifications.safeCancel(serviceContext, AppNotifications.INDEXING_NOTIFICATION_ID)
            stopSelfService()
        } else {
            updateWakeLockState()
            notificationController.refreshAggregateNotification(force = true)
        }
    }

    fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) {
            return handleNullIntentRestart()
        }
        val action = intent.action ?: IndexingServiceCommandDispatcher.ACTION_STATUS
        val requestedTask = intent.getStringExtra(IndexingServiceCommandDispatcher.EXTRA_TASK)
        return when (action) {
            IndexingServiceCommandDispatcher.ACTION_CANCEL -> handleCancel(requestedTask)
            IndexingServiceCommandDispatcher.ACTION_PAUSE -> handlePause(requestedTask)
            IndexingServiceCommandDispatcher.ACTION_RESUME -> handleResume(requestedTask)
            IndexingServiceCommandDispatcher.ACTION_STATUS -> handleStatus()
            else -> launchTask(action, intent)
        }
    }

    private fun handleNullIntentRestart(): Int {
        val pending = IndexingForegroundService.getUnfinishedAndPendingTasks(appContext)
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
                Log.w(TAG, "Cannot start foreground on Service.START_STICKY restart; deferring resume", e)
                IndexingResumeWorker.enqueue(appContext, pending)
                stopSelfService()
                return Service.START_NOT_STICKY
            }
            serviceScope.launch {
                IndexingForegroundService.resumePendingTimeoutTasksIfAny(appContext)
            }
            return Service.START_STICKY
        }
        stopServiceIfIdle()
        return Service.START_NOT_STICKY
    }

    private fun handleCancel(requestedTask: String?): Int {
        val targets = if (requestedTask != null) {
            listOf(requestedTask)
        } else {
            val activeSnapshotKeys = IndexingForegroundService.taskStates.value.filterValues { it.running || it.paused }.keys
            (taskJobs.keys + activeSnapshotKeys + IndexingForegroundService.getUnfinishedAndPendingTasks(appContext)).distinct()
        }
        if (requestedTask == null) {
            IndexingStateStore.RESUMABLE_TASKS.forEach {
                IndexingForegroundService.markAutoTask(appContext, it, false)
                IndexingForegroundService.markTaskUnfinished(appContext, it, false)
                IndexingForegroundService.removePendingResumeTask(appContext, it)
            }
            IndexingStateStore.clearVisualGraphMode(appContext)
            IndexingResumeWorker.cancel(appContext)
        }
        for (t in targets) {
            synchronized(jobLock) { taskJobs.remove(t) }?.cancel()
            IndexingForegroundService.markAutoTask(appContext, t, false)
            IndexingForegroundService.markTaskUnfinished(appContext, t, false)
            IndexingForegroundService.removePendingResumeTask(appContext, t)
            if (t == IndexingForegroundService.TASK_VISUAL_GRAPH) IndexingStateStore.clearVisualGraphMode(appContext)
            pauseSignalFor(t).value = false
            updateState(task = t, running = false, paused = false, error = "Cancelled")
        }
        if (requestedTask != null && IndexingForegroundService.getUnfinishedAndPendingTasks(appContext).isEmpty()) {
            IndexingResumeWorker.cancel(appContext)
        }
        stopServiceIfIdle()
        return Service.START_NOT_STICKY
    }

    private fun handlePause(requestedTask: String?): Int {
        val activeTargets = (if (requestedTask != null) listOf(requestedTask) else taskJobs.keys.toList())
            .filter { taskJobs[it]?.isActive == true }
        if (activeTargets.isEmpty()) {
            stopServiceIfIdle()
            return Service.START_NOT_STICKY
        }
        for (t in activeTargets) {
            pauseSignalFor(t).value = true
            updateState(task = t, paused = true)
        }
        updateWakeLockState()
        notificationController.refreshAggregateNotification(force = true)
        return Service.START_STICKY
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
                        if (IndexingForegroundService.canAutoRunTask(appContext, requestedTask)) {
                            IndexingForegroundService.startResumableTask(appContext, requestedTask)
                        }
                    }
                    return Service.START_STICKY
                }
                stopServiceIfIdle()
                return Service.START_NOT_STICKY
            }
            val restartTargets = IndexingForegroundService.getUnfinishedAndPendingTasks(appContext)
            if (restartTargets.isNotEmpty()) {
                IndexingForegroundService.savePendingResumeTasks(appContext, restartTargets)
                serviceScope.launch {
                    IndexingForegroundService.resumePendingTimeoutTasksIfAny(appContext)
                }
                return Service.START_STICKY
            }
            stopServiceIfIdle()
            return Service.START_NOT_STICKY
        }
        for (t in activeTargets) {
            pauseSignalFor(t).value = false
            updateState(task = t, paused = false)
        }
        updateWakeLockState()
        notificationController.refreshAggregateNotification(force = true)
        return Service.START_STICKY
    }

    private fun handleStatus(): Int {
        val activeKeys = taskJobs.filterValues { it.isActive }.keys
        if (activeKeys.isEmpty()) {
            IndexingForegroundService.taskStates.value.values.filter { it.running || it.paused }.forEach { snap ->
                updateState(task = snap.task, running = false, paused = false, error = null)
            }
            stopServiceIfIdle()
        } else {
            IndexingStateStore.bumpStateVersion()
            notificationController.refreshAggregateNotification(force = true)
        }
        return Service.START_NOT_STICKY
    }

    private fun launchTask(action: String, intent: Intent): Int {
        val taskKey = taskExecutor.taskKeyForAction(action) ?: return Service.START_NOT_STICKY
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
                return Service.START_STICKY
            }
        }

        pauseSignalFor(taskKey).value = false
        updateState(task = taskKey, running = true, paused = false, error = null)
        if (taskKey in IndexingStateStore.RESUMABLE_TASKS) {
            if (taskKey != IndexingForegroundService.TASK_SPEECH && taskKey != IndexingForegroundService.TASK_VISUAL_GRAPH) {
                IndexingForegroundService.markAutoTask(appContext, taskKey, true)
            }
            IndexingForegroundService.markTaskUnfinished(appContext, taskKey, true)
            IndexingForegroundService.removePendingResumeTask(appContext, taskKey)
        }

        val job = serviceScope.launch(start = CoroutineStart.LAZY) {
            try {
                val finalError = taskExecutor.executeTaskAction(action, intent)
                if (taskKey in IndexingStateStore.RESUMABLE_TASKS && finalError == null) {
                    IndexingForegroundService.markTaskUnfinished(appContext, taskKey, false)
                }
                if (taskKey == IndexingForegroundService.TASK_VISUAL_GRAPH && finalError == null) {
                    IndexingStateStore.clearVisualGraphMode(appContext)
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
                return Service.START_STICKY
            }
            taskJobs[taskKey] = job
        }
        updateWakeLockState()
        notificationController.refreshAggregateNotification(force = true)
        job.start()
        return Service.START_STICKY
    }

    private fun updateState(
        task: String? = null,
        running: Boolean? = null,
        paused: Boolean? = null,
        error: String? = IndexingStateStore.KEEP_ERROR
    ) {
        runnerContext.updateState(task = task, running = running, paused = paused, error = error)
    }

    fun onTimeout(startId: Int, fgsType: Int) {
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
                IndexingForegroundService.markTaskUnfinished(appContext, taskKey, false)
            } else if (taskKey in IndexingStateStore.RESUMABLE_TASKS) {
                resumableTasks.add(taskKey)
            }
        }
        if (resumableTasks.isNotEmpty()) {
            IndexingResumeWorker.enqueue(appContext, resumableTasks)
        }
        runCatching { stopForegroundRemove() }
        AppNotifications.safeCancel(serviceContext, AppNotifications.INDEXING_NOTIFICATION_ID)
        stopSelfWithStartId(startId)
    }

    fun onTaskRemoved() {
        val activeResumable = synchronized(jobLock) {
            taskJobs.entries
                .filter { it.value.isActive && it.key in IndexingStateStore.RESUMABLE_TASKS && !pauseSignalFor(it.key).value }
                .map { it.key }
        }
        if (activeResumable.isNotEmpty()) {
            IndexingForegroundService.savePendingResumeTasks(appContext, activeResumable)
            IndexingResumeWorker.enqueue(appContext, activeResumable)
        }
    }

    fun onDestroy() {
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
            IndexingForegroundService.markTaskUnfinished(appContext, pausedTask, false)
        }
        if (activeResumable.isNotEmpty()) {
            IndexingForegroundService.savePendingResumeTasks(appContext, activeResumable)
            IndexingResumeWorker.enqueue(appContext, activeResumable)
        }
        val activeKeys = IndexingForegroundService.taskStates.value.values.filter { it.running }.map { it.task }
        for (taskKey in activeKeys) {
            pauseSignalFor(taskKey).value = false
            updateState(task = taskKey, running = false, paused = false)
        }
        AppNotifications.safeCancel(serviceContext, AppNotifications.INDEXING_NOTIFICATION_ID)
        serviceScope.cancel()
    }
}
