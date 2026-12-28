package com.amresalehin.emregallery.ai.indexing.service

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Service
import android.os.Build
import android.util.Log
import com.amresalehin.emregallery.ai.indexing.service.IndexingStateStore
import kotlinx.coroutines.launch

/**
 * Handles control commands sent to [IndexingForegroundService]: null-intent `START_STICKY`
 * restarts, cancel, pause, resume, and status synchronization.
 */
internal class IndexingServiceActionHandlers(
    private val runtime: IndexingServiceRuntimeState
) {
    fun handleNullIntentRestart(): Int {
        val pending = IndexingForegroundService.getUnfinishedAndPendingTasks(runtime.appContext)
        if (pending.isNotEmpty()) {
            val initialNotification = runtime.notificationController.buildAggregateNotificationOrNull()
                ?: runtime.notificationController.buildNotification("Indexing", "Resuming…", 0, 0, paused = false)
            try {
                runtime.startForegroundCompat(initialNotification)
            } catch (e: Exception) {
                val isFgsStartBlocked = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    e is ForegroundServiceStartNotAllowedException) ||
                    e is SecurityException ||
                    e is IllegalStateException
                if (!isFgsStartBlocked) throw e
                Log.w(IndexingServiceRuntimeState.TAG, "Cannot start foreground on Service.START_STICKY restart; deferring resume", e)
                IndexingResumeWorker.enqueue(runtime.appContext, pending)
                runtime.stopSelfService()
                return Service.START_NOT_STICKY
            }
            runtime.serviceScope.launch {
                IndexingForegroundService.resumePendingTimeoutTasksIfAny(runtime.appContext)
            }
            return Service.START_STICKY
        }
        runtime.stopServiceIfIdle()
        return Service.START_NOT_STICKY
    }

    fun handleCancel(requestedTask: String?): Int {
        val targets = if (requestedTask != null) {
            listOf(requestedTask)
        } else {
            val activeSnapshotKeys = IndexingForegroundService.taskStates.value.filterValues { it.running || it.paused }.keys
            (runtime.taskJobs.keys + activeSnapshotKeys + IndexingForegroundService.getUnfinishedAndPendingTasks(runtime.appContext)).distinct()
        }
        if (requestedTask == null) {
            IndexingStateStore.RESUMABLE_TASKS.forEach {
                IndexingForegroundService.markAutoTask(runtime.appContext, it, false)
                IndexingForegroundService.markTaskUnfinished(runtime.appContext, it, false)
                IndexingForegroundService.removePendingResumeTask(runtime.appContext, it)
            }
            IndexingStateStore.clearVisualGraphMode(runtime.appContext)
            IndexingResumeWorker.cancel(runtime.appContext)
        }
        for (t in targets) {
            synchronized(runtime.jobLock) { runtime.taskJobs.remove(t) }?.cancel()
            IndexingForegroundService.markAutoTask(runtime.appContext, t, false)
            IndexingForegroundService.markTaskUnfinished(runtime.appContext, t, false)
            IndexingForegroundService.removePendingResumeTask(runtime.appContext, t)
            if (t == IndexingForegroundService.TASK_VISUAL_GRAPH) IndexingStateStore.clearVisualGraphMode(runtime.appContext)
            runtime.pauseSignalFor(t).value = false
            runtime.updateState(task = t, running = false, paused = false, error = "Cancelled")
        }
        if (requestedTask != null && IndexingForegroundService.getUnfinishedAndPendingTasks(runtime.appContext).isEmpty()) {
            IndexingResumeWorker.cancel(runtime.appContext)
        }
        runtime.stopServiceIfIdle()
        return Service.START_NOT_STICKY
    }

    fun handlePause(requestedTask: String?): Int {
        val activeTargets = (if (requestedTask != null) listOf(requestedTask) else runtime.taskJobs.keys.toList())
            .filter { runtime.taskJobs[it]?.isActive == true }
        if (activeTargets.isEmpty()) {
            runtime.stopServiceIfIdle()
            return Service.START_NOT_STICKY
        }
        for (t in activeTargets) {
            runtime.pauseSignalFor(t).value = true
            runtime.updateState(task = t, paused = true)
        }
        runtime.updateWakeLockState()
        runtime.notificationController.refreshAggregateNotification(force = true)
        return Service.START_STICKY
    }

    fun handleResume(requestedTask: String?): Int {
        val activeTargets = (if (requestedTask != null) listOf(requestedTask) else runtime.taskJobs.keys.toList())
            .filter { runtime.taskJobs[it]?.isActive == true }
        if (activeTargets.isEmpty()) {
            if (requestedTask != null) {
                runtime.pauseSignalFor(requestedTask).value = false
                runtime.updateState(task = requestedTask, running = false, paused = false)
                if (requestedTask in IndexingStateStore.RESUMABLE_TASKS) {
                    runtime.serviceScope.launch {
                        if (IndexingForegroundService.canAutoRunTask(runtime.appContext, requestedTask)) {
                            IndexingForegroundService.startResumableTask(runtime.appContext, requestedTask)
                        }
                    }
                    return Service.START_STICKY
                }
                runtime.stopServiceIfIdle()
                return Service.START_NOT_STICKY
            }
            val restartTargets = IndexingForegroundService.getUnfinishedAndPendingTasks(runtime.appContext)
            if (restartTargets.isNotEmpty()) {
                IndexingForegroundService.savePendingResumeTasks(runtime.appContext, restartTargets)
                runtime.serviceScope.launch {
                    IndexingForegroundService.resumePendingTimeoutTasksIfAny(runtime.appContext)
                }
                return Service.START_STICKY
            }
            runtime.stopServiceIfIdle()
            return Service.START_NOT_STICKY
        }
        for (t in activeTargets) {
            runtime.pauseSignalFor(t).value = false
            runtime.updateState(task = t, paused = false)
        }
        runtime.updateWakeLockState()
        runtime.notificationController.refreshAggregateNotification(force = true)
        return Service.START_STICKY
    }

    fun handleStatus(): Int {
        val activeKeys = runtime.taskJobs.filterValues { it.isActive }.keys
        if (activeKeys.isEmpty()) {
            IndexingForegroundService.taskStates.value.values.filter { it.running || it.paused }.forEach { snap ->
                runtime.updateState(task = snap.task, running = false, paused = false, error = null)
            }
            runtime.stopServiceIfIdle()
        } else {
            IndexingStateStore.bumpStateVersion()
            runtime.notificationController.refreshAggregateNotification(force = true)
        }
        return Service.START_NOT_STICKY
    }
}
