package com.amresalehin.emre.ai.indexing.service

import android.app.Service
import android.content.Intent
import android.util.Log
import com.amresalehin.emre.ai.connections.GraphAiBehaviorSettings
import com.amresalehin.emre.ai.documents.KnowledgeIndexingSettings
import com.amresalehin.emre.ai.indexing.service.IndexingNotificationController
import com.amresalehin.emre.ai.indexing.service.IndexingStateStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Promotes [IndexingForegroundService] to foreground, guards per-task concurrency slots,
 * and launches each indexing action as a managed coroutine job.
 */
internal class IndexingServiceTaskLauncher(
    private val runtime: IndexingServiceRuntimeState
) {
    fun launchTask(action: String, intent: Intent): Int {
        val taskKey = runtime.taskExecutor.taskKeyForAction(action) ?: return Service.START_NOT_STICKY
        val title = IndexingNotificationController.taskDisplayName(taskKey)
        val initialNotification = runtime.notificationController.buildAggregateNotificationOrNull()
            ?: runtime.notificationController.buildNotification(title, "Starting…", 0, 0, paused = false)
        val hadActiveJobs = synchronized(runtime.jobLock) { runtime.taskJobs.values.any { it.isActive } }
        try {
            runtime.startForegroundCompat(initialNotification)
        } catch (e: Throwable) {
            Log.w(IndexingServiceRuntimeState.TAG, "startForeground rejected for $action: ${e.message}", e)
            if (!hadActiveJobs) {
                if (taskKey in IndexingStateStore.RESUMABLE_TASKS) {
                    IndexingResumeWorker.enqueue(runtime.appContext, listOf(taskKey))
                }
                runtime.updateState(
                    task = taskKey,
                    running = false,
                    paused = false,
                    error = "Deferred until app is in foreground"
                )
                runtime.stopServiceIfIdle()
                return Service.START_NOT_STICKY
            }
        }

        // Allow different indexers to run concurrently; guard only against duplicate launches of the same task slot.
        synchronized(runtime.jobLock) {
            if (runtime.taskJobs[taskKey]?.isActive == true) {
                runtime.notificationController.refreshAggregateNotification(force = true)
                return Service.START_STICKY
            }
        }

        runtime.pauseSignalFor(taskKey).value = false
        runtime.updateState(task = taskKey, running = true, paused = false, error = null)
        if (taskKey in IndexingStateStore.RESUMABLE_TASKS) {
            val allowAutoEnroll = when (taskKey) {
                IndexingForegroundService.TASK_SPEECH -> false
                IndexingForegroundService.TASK_VISUAL_GRAPH ->
                    GraphAiBehaviorSettings.load(runtime.appContext).autoIndexEnabled
                IndexingForegroundService.TASK_KNOWLEDGE ->
                    KnowledgeIndexingSettings.load(runtime.appContext).autoIndexEnabled
                else -> true
            }
            if (allowAutoEnroll) {
                IndexingForegroundService.markAutoTask(runtime.appContext, taskKey, true)
            }
            IndexingForegroundService.markTaskUnfinished(runtime.appContext, taskKey, true)
            IndexingForegroundService.removePendingResumeTask(runtime.appContext, taskKey)
        }

        val job = runtime.serviceScope.launch(start = CoroutineStart.LAZY) {
            try {
                val finalError = runtime.taskExecutor.executeTaskAction(action, intent)
                if (taskKey in IndexingStateStore.RESUMABLE_TASKS && finalError == null) {
                    IndexingForegroundService.markTaskUnfinished(runtime.appContext, taskKey, false)
                }
                if (taskKey == IndexingForegroundService.TASK_VISUAL_GRAPH && finalError == null) {
                    IndexingStateStore.clearVisualGraphMode(runtime.appContext)
                }
                runtime.updateState(task = taskKey, running = false, paused = false, error = finalError)
            } catch (cancelled: CancellationException) {
                val wasTimedOut = runtime.timedOutTasks.remove(taskKey) ||
                    cancelled.message == IndexingServiceRuntimeState.TIMEOUT_CANCEL_REASON
                if (!wasTimedOut) {
                    runtime.updateState(task = taskKey, running = false, paused = false, error = "Cancelled")
                }
                throw cancelled
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                if (e is OutOfMemoryError) {
                    runtime.releaseIdleNativeSessions()
                }
                Log.e(IndexingServiceRuntimeState.TAG, "Task $taskKey failed", e)
                runtime.updateState(
                    task = taskKey,
                    running = false,
                    paused = false,
                    error = if (e is OutOfMemoryError) {
                        "Low memory — released caches, tap Resume to continue"
                    } else {
                        e.localizedMessage ?: e.javaClass.simpleName
                    }
                )
            } finally {
                val selfJob = coroutineContext[Job]
                synchronized(runtime.jobLock) {
                    if (selfJob != null) {
                        runtime.taskJobs.remove(taskKey, selfJob)
                    } else {
                        runtime.taskJobs.remove(taskKey)
                    }
                }
                runtime.pauseSignalFor(taskKey).value = false
                runtime.stopServiceIfIdle()
            }
        }

        synchronized(runtime.jobLock) {
            if (runtime.taskJobs[taskKey]?.isActive == true) {
                job.cancel()
                return Service.START_STICKY
            }
            runtime.taskJobs[taskKey] = job
        }
        runtime.updateWakeLockState()
        runtime.notificationController.refreshAggregateNotification(force = true)
        job.start()
        return Service.START_STICKY
    }
}
