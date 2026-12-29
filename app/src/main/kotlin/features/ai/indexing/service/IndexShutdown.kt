package com.amresalehin.emre.ai.indexing.service

import android.util.Log
import com.amresalehin.emre.ai.indexing.service.IndexingStateStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import com.amresalehin.emre.*

/**
 * Handles foreground-service timeout, task removal, and service destruction teardown,
 * scheduling WorkManager resumption for interrupted resumable indexing tasks.
 */
internal class IndexingServiceShutdownHandler(
    private val runtime: IndexingServiceRuntimeState
) {
    fun onTimeout(startId: Int, fgsType: Int) {
        Log.w(IndexingServiceRuntimeState.TAG, "Foreground service timeout reached (type=$fgsType); stopping gracefully")
        val resumableTasks = mutableListOf<String>()
        for ((taskKey, job) in runtime.taskJobs.entries.toList()) {
            val wasPaused = runtime.pauseSignalFor(taskKey).value
            runtime.timedOutTasks.add(taskKey)
            runtime.taskJobs.remove(taskKey, job)
            job.cancel(CancellationException(IndexingServiceRuntimeState.TIMEOUT_CANCEL_REASON))
            runtime.pauseSignalFor(taskKey).value = false
            runtime.updateState(
                task = taskKey,
                running = false,
                paused = false,
                error = if (wasPaused) null else "Paused by Android background time limit"
            )
            if (wasPaused) {
                IndexingForegroundService.markTaskUnfinished(runtime.appContext, taskKey, false)
            } else if (taskKey in IndexingStateStore.RESUMABLE_TASKS) {
                resumableTasks.add(taskKey)
            }
        }
        if (resumableTasks.isNotEmpty()) {
            IndexingResumeWorker.enqueue(runtime.appContext, resumableTasks)
        }
        runtime.releaseIdleNativeSessions()
        runCatching { runtime.stopForegroundRemove() }
        AppNotifications.safeCancel(runtime.serviceContext, AppNotifications.INDEXING_NOTIFICATION_ID)
        runtime.stopSelfWithStartId(startId)
    }

    fun onTaskRemoved() {
        val activeResumable = synchronized(runtime.jobLock) {
            runtime.taskJobs.entries
                .filter {
                    it.value.isActive &&
                        it.key in IndexingStateStore.RESUMABLE_TASKS &&
                        !runtime.pauseSignalFor(it.key).value
                }
                .map { it.key }
        }
        if (activeResumable.isNotEmpty()) {
            IndexingForegroundService.savePendingResumeTasks(runtime.appContext, activeResumable)
            IndexingResumeWorker.enqueue(runtime.appContext, activeResumable)
        }
    }

    fun onDestroy() {
        runtime.isServiceDestroyed = true
        val (activeResumable, pausedTasks) = synchronized(runtime.jobLock) {
            val resumable = runtime.taskJobs.entries
                .filter {
                    it.value.isActive &&
                        it.key in IndexingStateStore.RESUMABLE_TASKS &&
                        !runtime.pauseSignalFor(it.key).value
                }
                .map { it.key }
            val paused = runtime.taskJobs.entries
                .filter { it.value.isActive && runtime.pauseSignalFor(it.key).value }
                .map { it.key }
            runtime.taskJobs.values.forEach { it.cancel() }
            runtime.taskJobs.clear()
            runtime.wakeLockManager.release()
            resumable to paused
        }
        for (pausedTask in pausedTasks) {
            IndexingForegroundService.markTaskUnfinished(runtime.appContext, pausedTask, false)
        }
        if (activeResumable.isNotEmpty()) {
            IndexingForegroundService.savePendingResumeTasks(runtime.appContext, activeResumable)
            IndexingResumeWorker.enqueue(runtime.appContext, activeResumable)
        }
        val activeKeys = IndexingForegroundService.taskStates.value.values.filter { it.running }.map { it.task }
        for (taskKey in activeKeys) {
            runtime.pauseSignalFor(taskKey).value = false
            runtime.updateState(task = taskKey, running = false, paused = false)
        }
        runtime.releaseIdleNativeSessions()
        AppNotifications.safeCancel(runtime.serviceContext, AppNotifications.INDEXING_NOTIFICATION_ID)
        runtime.serviceScope.cancel()
    }
}
