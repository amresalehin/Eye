package com.amresalehin.emre.ai.indexing.service

import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import com.amresalehin.emre.ai.indexing.service.IndexingResumeCoordinator
import com.amresalehin.emre.ai.indexing.service.IndexingStateStore
import com.amresalehin.emre.ai.ocr.MlKitLanguage
import com.amresalehin.emre.people.engine.YoloFaceConstants
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.StateFlow
import com.amresalehin.emre.*

/**
 * Thin Android [Service] shell for background indexing.
 *
 * Delegates to focused internal modules:
 * - [IndexingServiceLifecycleController] (job registry, WakeLocks, notifications, timeout/destroy handling)
 * - [IndexingServiceTaskExecutor] (lazy indexing runners and Intent action dispatch)
 * - [IndexingServiceCommandDispatcher] (Intent action/extra schema and client-side command builders)
 * - [IndexingStateStore] & [IndexingResumeCoordinator] (state persistence and auto-resumption)
 */
class IndexingForegroundService : Service() {

    private val controller by lazy {
        IndexingServiceLifecycleController(
            serviceContext = this,
            appContext = applicationContext,
            startForegroundCompat = { notification -> startForegroundCompat(notification) },
            stopForegroundRemove = { runCatching { stopForeground(STOP_FOREGROUND_REMOVE) } },
            stopSelfService = { stopSelf() },
            stopSelfWithStartId = { startId -> stopSelf(startId) }
        )
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        controller.onCreate()
        AppNotifications.ensureChannels(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int =
        controller.onStartCommand(intent, flags, startId)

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
        controller.onTimeout(startId, fgsType)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        controller.onTaskRemoved()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        controller.onDestroy()
        super.onDestroy()
    }

    companion object {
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
        const val TASK_OCR_ENRICH = "ocr_enrich"

        const val VISUAL_GRAPH_MODE_REBUILD = "rebuild"
        const val VISUAL_GRAPH_MODE_ENRICH = "enrich"
        const val VISUAL_GRAPH_MODE_DEDUPE = "dedupe"

        internal const val ACTION_PAUSE = IndexingServiceCommandDispatcher.ACTION_PAUSE
        internal const val ACTION_RESUME = IndexingServiceCommandDispatcher.ACTION_RESUME
        internal const val ACTION_CANCEL = IndexingServiceCommandDispatcher.ACTION_CANCEL

        const val EXTRA_ENGINE_ID = IndexingServiceCommandDispatcher.EXTRA_ENGINE_ID
        const val EXTRA_RETRY_FAILED_ONLY = IndexingServiceCommandDispatcher.EXTRA_RETRY_FAILED_ONLY
        const val EXTRA_FOLDERS = IndexingServiceCommandDispatcher.EXTRA_FOLDERS
        const val EXTRA_TASK = IndexingServiceCommandDispatcher.EXTRA_TASK

        fun startOcr(
            context: Context,
            languages: List<String>,
            rescanAll: Boolean = false,
            modelId: String = "fast",
            engineId: String = "tesseract",
            mlKitLanguages: List<String> = listOf(MlKitLanguage.LATIN.code),
            ppOcrPacks: List<String> = listOf("en")
        ) = IndexingServiceCommandDispatcher.startOcr(
            context = context,
            languages = languages,
            rescanAll = rescanAll,
            modelId = modelId,
            engineId = engineId,
            mlKitLanguages = mlKitLanguages,
            ppOcrPacks = ppOcrPacks
        )

        fun startFace(
            context: Context,
            rescanAll: Boolean = false,
            engineId: String = YoloFaceConstants.ENGINE_ID,
            folders: List<String>? = null
        ) = IndexingServiceCommandDispatcher.startFace(
            context = context,
            rescanAll = rescanAll,
            engineId = engineId,
            folders = folders
        )

        fun retryFailedFaces(
            context: Context,
            engineId: String = YoloFaceConstants.ENGINE_ID
        ) = IndexingServiceCommandDispatcher.retryFailedFaces(
            context = context,
            engineId = engineId
        )

        fun startLocation(context: Context, rescanAll: Boolean = false) =
            IndexingServiceCommandDispatcher.startLocation(context = context, rescanAll = rescanAll)

        fun downloadModel(
            context: Context,
            force: Boolean = false,
            engineId: String = YoloFaceConstants.ENGINE_ID
        ) = IndexingServiceCommandDispatcher.downloadModel(
            context = context,
            force = force,
            engineId = engineId
        )

        fun startBookmarks(
            context: Context,
            rescanAll: Boolean = false
        ) = IndexingServiceCommandDispatcher.startBookmarks(context = context, rescanAll = rescanAll)

        fun startOcrEnrich(
            context: Context,
            rescanAll: Boolean = false
        ) = IndexingServiceCommandDispatcher.startOcrEnrich(context = context, rescanAll = rescanAll)

        fun startAi(
            context: Context,
            rescanAll: Boolean = false,
            retryFailedOnly: Boolean = false
        ) = IndexingServiceCommandDispatcher.startAi(
            context = context,
            rescanAll = rescanAll,
            retryFailedOnly = retryFailedOnly
        )

        fun startSemantic(
            context: Context,
            rescanAll: Boolean = false
        ) = IndexingServiceCommandDispatcher.startSemantic(context = context, rescanAll = rescanAll)

        fun startKnowledge(
            context: Context,
            rescanAll: Boolean = false
        ) = IndexingServiceCommandDispatcher.startKnowledge(context = context, rescanAll = rescanAll)

        fun startSpeechTranscription(
            context: Context,
            rescanAll: Boolean = false,
            retryFailedOnly: Boolean = false
        ) = IndexingServiceCommandDispatcher.startSpeechTranscription(
            context = context,
            rescanAll = rescanAll,
            retryFailedOnly = retryFailedOnly
        )

        fun startVisualGraph(context: Context, mode: String? = null): Boolean =
            IndexingServiceCommandDispatcher.startVisualGraph(context = context, mode = mode)

        fun getVisualGraphMode(context: Context): String =
            IndexingStateStore.getVisualGraphMode(context)

        fun downloadSemanticModel(
            context: Context,
            force: Boolean = false
        ) = IndexingServiceCommandDispatcher.downloadSemanticModel(context = context, force = force)

        fun pause(context: Context, task: String? = null) =
            IndexingServiceCommandDispatcher.pause(context = context, task = task)

        fun resume(context: Context, task: String? = null) =
            IndexingServiceCommandDispatcher.resume(context = context, task = task)

        fun cancel(context: Context, task: String? = null) =
            IndexingServiceCommandDispatcher.cancel(context = context, task = task)

        suspend fun cancelAndAwaitIdle(context: Context, timeoutMs: Long = 10_000L) =
            IndexingServiceCommandDispatcher.cancelAndAwaitIdle(context = context, timeoutMs = timeoutMs)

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

        fun status(context: Context) =
            IndexingServiceCommandDispatcher.status(context = context)
    }
}
