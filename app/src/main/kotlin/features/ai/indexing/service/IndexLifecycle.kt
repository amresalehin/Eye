package com.amresalehin.emregallery.ai.indexing.service

import android.app.Notification
import android.content.Context
import android.content.Intent

/**
 * Thin lifecycle coordinator for [IndexingForegroundService].
 *
 * Delegates to focused collaborators in the same package:
 * - [IndexingServiceRuntimeState] & [IndexingServiceRunnerBridge] (shared job registry, pause signals, WakeLock, VLM ref-counting)
 * - [IndexingServiceActionHandlers] (null-intent restart, cancel, pause, resume, status)
 * - [IndexingServiceTaskLauncher] (foreground promotion, slot guarding, coroutine task execution)
 * - [IndexingServiceShutdownHandler] (timeout, task-removed, and destroy teardown)
 */
internal class IndexingServiceLifecycleController(
    serviceContext: Context,
    appContext: Context,
    startForegroundCompat: (Notification) -> Unit,
    stopForegroundRemove: () -> Unit,
    stopSelfService: () -> Unit,
    stopSelfWithStartId: (Int) -> Unit
) {
    private val runtime = IndexingServiceRuntimeState(
        serviceContext = serviceContext,
        appContext = appContext,
        startForegroundCompat = startForegroundCompat,
        stopForegroundRemove = stopForegroundRemove,
        stopSelfService = stopSelfService,
        stopSelfWithStartId = stopSelfWithStartId
    )
    private val actions = IndexingServiceActionHandlers(runtime)
    private val launcher = IndexingServiceTaskLauncher(runtime)
    private val shutdown = IndexingServiceShutdownHandler(runtime)

    fun onCreate() {
        runtime.isServiceDestroyed = false
    }

    fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) {
            return actions.handleNullIntentRestart()
        }
        val action = intent.action ?: IndexingServiceCommandDispatcher.ACTION_STATUS
        val requestedTask = intent.getStringExtra(IndexingServiceCommandDispatcher.EXTRA_TASK)
        return when (action) {
            IndexingServiceCommandDispatcher.ACTION_CANCEL -> actions.handleCancel(requestedTask)
            IndexingServiceCommandDispatcher.ACTION_PAUSE -> actions.handlePause(requestedTask)
            IndexingServiceCommandDispatcher.ACTION_RESUME -> actions.handleResume(requestedTask)
            IndexingServiceCommandDispatcher.ACTION_STATUS -> actions.handleStatus()
            else -> launcher.launchTask(action, intent)
        }
    }

    fun onTimeout(startId: Int, fgsType: Int) = shutdown.onTimeout(startId, fgsType)

    fun onTaskRemoved() = shutdown.onTaskRemoved()

    fun onDestroy() = shutdown.onDestroy()
}
