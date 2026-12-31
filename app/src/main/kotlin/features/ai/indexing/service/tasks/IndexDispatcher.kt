package com.amresalehin.emre.ai.indexing.service

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import com.amresalehin.emre.ai.indexing.service.IndexingStateStore
import com.amresalehin.emre.ai.ocr.MlKitLanguage
import com.amresalehin.emre.people.engine.YoloFaceConstants
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Intent action/extra schema and client-side command dispatcher for [IndexingForegroundService].
 */
internal object IndexingServiceCommandDispatcher {

    const val ACTION_PAUSE = "com.amresalehin.emre.indexing.PAUSE"
    const val ACTION_RESUME = "com.amresalehin.emre.indexing.RESUME"
    const val ACTION_CANCEL = "com.amresalehin.emre.indexing.CANCEL"

    const val ACTION_START_OCR = "com.amresalehin.emre.indexing.START_OCR"
    const val ACTION_START_FACE = "com.amresalehin.emre.indexing.START_FACE"
    const val ACTION_START_LOCATION = "com.amresalehin.emre.indexing.START_LOCATION"
    const val ACTION_DOWNLOAD_MODEL = "com.amresalehin.emre.indexing.DOWNLOAD_MODEL"
    const val ACTION_START_AI = "com.amresalehin.emre.indexing.START_AI"
    const val ACTION_START_SEMANTIC = "com.amresalehin.emre.indexing.START_SEMANTIC"
    const val ACTION_DOWNLOAD_SEMANTIC_MODEL = "com.amresalehin.emre.indexing.DOWNLOAD_SEMANTIC_MODEL"
    const val ACTION_START_KNOWLEDGE = "com.amresalehin.emre.indexing.START_KNOWLEDGE"
    const val ACTION_START_SPEECH = "com.amresalehin.emre.indexing.START_SPEECH"
    const val ACTION_START_VISUAL_GRAPH = "com.amresalehin.emre.indexing.START_VISUAL_GRAPH"
    const val ACTION_START_BOOKMARKS = "com.amresalehin.emre.indexing.START_BOOKMARKS"
    const val ACTION_START_OCR_ENRICH = "com.amresalehin.emre.indexing.START_OCR_ENRICH"
    const val ACTION_STATUS = "com.amresalehin.emre.indexing.STATUS"

    const val EXTRA_LANGUAGES = "languages"
    const val EXTRA_MLKIT_LANGUAGES = "mlkit_languages"
    const val EXTRA_PPOCR_PACKS = "ppocr_packs"
    const val EXTRA_RESCAN_ALL = "rescan_all"
    const val EXTRA_MODEL = "ocr_model"
    const val EXTRA_FORCE = "force"
    const val EXTRA_VISUAL_GRAPH_MODE = "visual_graph_mode"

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
                Log.w("IndexingService", "Ignored background startService for $action: ${err.message}")
            }.getOrDefault(false)
        } else {
            runCatching {
                ContextCompat.startForegroundService(context, intent)
                true
            }.onFailure { err ->
                Log.w("IndexingService", "startForegroundService failed for $action: ${err.message}", err)
            }.getOrElse {
                runCatching {
                    context.startService(intent)
                    true
                }.getOrDefault(false)
            }
        }
    }

    private fun dispatchStart(
        context: Context,
        action: String,
        taskKey: String,
        engineId: String? = null,
        statusText: String = "Starting…",
        configure: Intent.() -> Unit = {}
    ): Boolean {
        val previous = IndexingStateStore.markOptimisticRunning(
            task = taskKey,
            engineId = engineId,
            statusText = statusText
        )
        val ok = command(context, action, configure)
        if (!ok) {
            IndexingStateStore.rollbackOptimisticState(taskKey, previous)
        }
        return ok
    }

    fun startOcr(
        context: Context,
        languages: List<String>,
        rescanAll: Boolean = false,
        modelId: String = "fast",
        engineId: String = "tesseract",
        mlKitLanguages: List<String> = listOf(MlKitLanguage.LATIN.code),
        ppOcrPacks: List<String> = listOf("en")
    ) = dispatchStart(
        context = context,
        action = ACTION_START_OCR,
        taskKey = IndexingForegroundService.TASK_OCR,
        engineId = engineId
    ) {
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
    ) = dispatchStart(
        context = context,
        action = ACTION_START_FACE,
        taskKey = IndexingForegroundService.TASK_FACE,
        engineId = engineId
    ) {
        putExtra(EXTRA_RESCAN_ALL, rescanAll)
        putExtra(EXTRA_ENGINE_ID, engineId)
        if (folders != null) {
            putStringArrayListExtra(EXTRA_FOLDERS, ArrayList(folders))
        }
    }

    fun retryFailedFaces(
        context: Context,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ) = dispatchStart(
        context = context,
        action = ACTION_START_FACE,
        taskKey = IndexingForegroundService.TASK_FACE,
        engineId = engineId
    ) {
        putExtra(EXTRA_RETRY_FAILED_ONLY, true)
        putExtra(EXTRA_ENGINE_ID, engineId)
    }

    fun startLocation(context: Context, rescanAll: Boolean = false) =
        dispatchStart(
            context = context,
            action = ACTION_START_LOCATION,
            taskKey = IndexingForegroundService.TASK_LOCATION
        ) {
            putExtra(EXTRA_RESCAN_ALL, rescanAll)
        }

    fun downloadModel(
        context: Context,
        force: Boolean = false,
        engineId: String = YoloFaceConstants.ENGINE_ID
    ) = dispatchStart(
        context = context,
        action = ACTION_DOWNLOAD_MODEL,
        taskKey = IndexingForegroundService.TASK_MODEL,
        engineId = engineId,
        statusText = "Preparing download…"
    ) {
        putExtra(EXTRA_FORCE, force)
        putExtra(EXTRA_ENGINE_ID, engineId)
    }

    fun startBookmarks(
        context: Context,
        rescanAll: Boolean = false
    ) = dispatchStart(
        context = context,
        action = ACTION_START_BOOKMARKS,
        taskKey = IndexingForegroundService.TASK_BOOKMARKS
    ) {
        putExtra(EXTRA_RESCAN_ALL, rescanAll)
    }

    fun startOcrEnrich(
        context: Context,
        rescanAll: Boolean = false
    ) = dispatchStart(
        context = context,
        action = ACTION_START_OCR_ENRICH,
        taskKey = IndexingForegroundService.TASK_OCR_ENRICH
    ) {
        putExtra(EXTRA_RESCAN_ALL, rescanAll)
    }

    fun startAi(
        context: Context,
        rescanAll: Boolean = false,
        retryFailedOnly: Boolean = false
    ) = dispatchStart(
        context = context,
        action = ACTION_START_AI,
        taskKey = IndexingForegroundService.TASK_AI
    ) {
        putExtra(EXTRA_RESCAN_ALL, rescanAll)
        putExtra(EXTRA_RETRY_FAILED_ONLY, retryFailedOnly)
    }

    fun startSemantic(
        context: Context,
        rescanAll: Boolean = false
    ) = dispatchStart(
        context = context,
        action = ACTION_START_SEMANTIC,
        taskKey = IndexingForegroundService.TASK_SEMANTIC
    ) {
        putExtra(EXTRA_RESCAN_ALL, rescanAll)
    }

    fun startKnowledge(
        context: Context,
        rescanAll: Boolean = false
    ) = dispatchStart(
        context = context,
        action = ACTION_START_KNOWLEDGE,
        taskKey = IndexingForegroundService.TASK_KNOWLEDGE
    ) {
        putExtra(EXTRA_RESCAN_ALL, rescanAll)
    }

    fun startSpeechTranscription(
        context: Context,
        rescanAll: Boolean = false,
        retryFailedOnly: Boolean = false
    ) = dispatchStart(
        context = context,
        action = ACTION_START_SPEECH,
        taskKey = IndexingForegroundService.TASK_SPEECH
    ) {
        putExtra(EXTRA_RESCAN_ALL, rescanAll)
        putExtra(EXTRA_RETRY_FAILED_ONLY, retryFailedOnly)
    }

    fun startVisualGraph(context: Context, mode: String? = null): Boolean {
        val appCtx = context.applicationContext
        if (mode != null) {
            IndexingStateStore.saveVisualGraphMode(appCtx, mode)
        }
        val selectedMode = IndexingStateStore.getVisualGraphMode(appCtx)
        return dispatchStart(
            context = appCtx,
            action = ACTION_START_VISUAL_GRAPH,
            taskKey = IndexingForegroundService.TASK_VISUAL_GRAPH
        ) {
            putExtra(EXTRA_VISUAL_GRAPH_MODE, selectedMode)
        }
    }

    fun getVisualGraphMode(context: Context): String =
        IndexingStateStore.getVisualGraphMode(context)

    fun downloadSemanticModel(
        context: Context,
        force: Boolean = false
    ) = dispatchStart(
        context = context,
        action = ACTION_DOWNLOAD_SEMANTIC_MODEL,
        taskKey = IndexingForegroundService.TASK_SEMANTIC_MODEL,
        statusText = "Preparing download…"
    ) {
        putExtra(EXTRA_FORCE, force)
    }

    fun pause(context: Context, task: String? = null): Boolean {
        IndexingStateStore.markOptimisticPaused(task, paused = true)
        return command(context, ACTION_PAUSE) {
            if (task != null) putExtra(EXTRA_TASK, task)
        }
    }

    fun resume(context: Context, task: String? = null): Boolean {
        IndexingStateStore.markOptimisticPaused(task, paused = false)
        return command(context, ACTION_RESUME) {
            if (task != null) putExtra(EXTRA_TASK, task)
        }
    }

    fun cancel(context: Context, task: String? = null) {
        val appCtx = context.applicationContext
        IndexingStateStore.markOptimisticCancelled(task)
        if (task == null) {
            IndexingStateStore.RESUMABLE_TASKS.forEach {
                IndexingForegroundService.markAutoTask(appCtx, it, false)
                IndexingForegroundService.markTaskUnfinished(appCtx, it, false)
                IndexingForegroundService.removePendingResumeTask(appCtx, it)
            }
            IndexingStateStore.clearVisualGraphMode(appCtx)
            IndexingResumeWorker.cancel(appCtx)
        } else {
            IndexingForegroundService.markAutoTask(appCtx, task, false)
            IndexingForegroundService.markTaskUnfinished(appCtx, task, false)
            IndexingForegroundService.removePendingResumeTask(appCtx, task)
            if (task == IndexingForegroundService.TASK_VISUAL_GRAPH) IndexingStateStore.clearVisualGraphMode(appCtx)
            if (IndexingForegroundService.getUnfinishedAndPendingTasks(appCtx).isEmpty()) {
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
        val hadActive = IndexingForegroundService.taskStates.value.values.any { it.running }
        cancel(context)
        if (hadActive) {
            withTimeoutOrNull(timeoutMs) {
                IndexingForegroundService.taskStates.first { states -> states.values.none { it.running } }
            }
            delay(100L)
        }
    }

    fun status(context: Context) = command(context, ACTION_STATUS)
}
