package com.amresalehin.emre.ai.indexing.service

import android.content.Context
import android.util.Log
import com.amresalehin.emre.core.preferences.AiFeatureSlot
import com.amresalehin.emre.core.preferences.AiPreferencesManager
import com.amresalehin.emre.core.preferences.PreferencesRepository
import com.amresalehin.emre.ai.ocr.MlKitLanguage
import com.amresalehin.emre.ai.ocr.aireader.AiOcrEnricher
import com.amresalehin.emre.ai.connections.ConnectionGraphAiEngine
import com.amresalehin.emre.ai.connections.GraphAiBehaviorSettings
import com.amresalehin.emre.ai.documents.KnowledgeIndexingSettings
import com.amresalehin.emre.ai.embeddings.SemanticModelManager
import com.amresalehin.emre.ai.speech.AndroidLiveSpeechEngine
import com.amresalehin.emre.ai.speech.SpeechEngineMode
import com.amresalehin.emre.ai.speech.SpeechToTextEngine
import com.amresalehin.emre.ai.speech.SpeechToTextSettings
import com.amresalehin.emre.ai.speech.WhisperOnnxEngine
import com.amresalehin.emre.people.data.FaceRecognitionSettings
import com.amresalehin.emre.people.engine.FaceEngineRegistry
import com.amresalehin.emre.bookmarks.WebClipperEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first

/**
 * Evaluates preconditions and resumes timed-out, interrupted, or periodic auto-catchup
 * indexing tasks.
 */
object IndexingResumeCoordinator {
    private const val TAG = "IndexingService"

    /** Cheap preconditions so auto catch-up never produces avoidable error states. */
    suspend fun canAutoRunTask(context: Context, task: String): Boolean {
        val appCtx = context.applicationContext
        return runCatching {
            when (task) {
                IndexingForegroundService.TASK_AI ->
                    AiPreferencesManager(appCtx).currentConfigFor(AiFeatureSlot.MEDIA_ANALYSIS).isConfigured
                IndexingForegroundService.TASK_SEMANTIC ->
                    SemanticModelManager.isInstalled(appCtx)
                IndexingForegroundService.TASK_KNOWLEDGE ->
                    KnowledgeIndexingSettings.load(appCtx).autoIndexEnabled &&
                        SemanticModelManager.isKnowledgeModelInstalled(appCtx)
                IndexingForegroundService.TASK_VISUAL_GRAPH ->
                    GraphAiBehaviorSettings.load(appCtx).autoIndexEnabled &&
                        ConnectionGraphAiEngine.isAnyAiAvailable(appCtx)
                IndexingForegroundService.TASK_BOOKMARKS ->
                    WebClipperEngine.isAiEnrichmentReady(appCtx)
                IndexingForegroundService.TASK_OCR_ENRICH ->
                    AiOcrEnricher.isEnrichmentReady(appCtx)
                IndexingForegroundService.TASK_FACE ->
                    FaceEngineRegistry.getFactory(FaceRecognitionSettings.getActiveEngine(appCtx))
                        ?.isInstalled(appCtx) == true
                IndexingForegroundService.TASK_SPEECH -> {
                    val speechConfig = SpeechToTextSettings.current(appCtx)
                    val localReady = WhisperOnnxEngine.anyTierInstalled(appCtx) != null
                    val cloudReady = SpeechToTextEngine.isCloudSttConfigured(appCtx)
                    val deviceReady = AndroidLiveSpeechEngine.supportsAudioSourcePipe(appCtx)
                    when (speechConfig.engineMode) {
                        SpeechEngineMode.AUTO -> localReady || cloudReady || deviceReady
                        SpeechEngineMode.DEVICE -> deviceReady
                        SpeechEngineMode.LOCAL -> localReady
                        SpeechEngineMode.CLOUD -> cloudReady
                    }
                }
                else -> true
            }
        }.getOrDefault(false)
    }

    suspend fun startResumableTask(context: Context, task: String): Boolean {
        val appCtx = context.applicationContext
        val prefs = PreferencesRepository.getInstance(appCtx)
        return when (task) {
            IndexingForegroundService.TASK_OCR -> {
                val languages = runCatching { prefs.ocrLanguages.first().toList() }.getOrDefault(listOf("eng"))
                val mlKit = runCatching { prefs.mlKitLanguages.first().toList() }
                    .getOrDefault(listOf(MlKitLanguage.LATIN.code))
                val ppOcr = runCatching { prefs.ppOcrScriptPacks.first().toList() }.getOrDefault(listOf("en"))
                val model = runCatching { prefs.ocrModel.first() }.getOrDefault("fast")
                val engine = runCatching { prefs.ocrEngine.first() }.getOrDefault("tesseract")
                IndexingForegroundService.startOcr(
                    context = appCtx,
                    languages = languages,
                    rescanAll = false,
                    modelId = model,
                    engineId = engine,
                    mlKitLanguages = mlKit,
                    ppOcrPacks = ppOcr
                )
            }
            IndexingForegroundService.TASK_FACE -> {
                val engineId = FaceRecognitionSettings.getActiveEngine(appCtx)
                IndexingForegroundService.startFace(context = appCtx, rescanAll = false, engineId = engineId)
            }
            IndexingForegroundService.TASK_LOCATION -> IndexingForegroundService.startLocation(appCtx, rescanAll = false)
            IndexingForegroundService.TASK_AI -> IndexingForegroundService.startAi(appCtx, rescanAll = false)
            IndexingForegroundService.TASK_SEMANTIC -> IndexingForegroundService.startSemantic(appCtx, rescanAll = false)
            IndexingForegroundService.TASK_KNOWLEDGE -> IndexingForegroundService.startKnowledge(appCtx, rescanAll = false)
            IndexingForegroundService.TASK_SPEECH -> IndexingForegroundService.startSpeechTranscription(appCtx, rescanAll = false)
            IndexingForegroundService.TASK_VISUAL_GRAPH -> IndexingForegroundService.startVisualGraph(appCtx)
            IndexingForegroundService.TASK_BOOKMARKS -> IndexingForegroundService.startBookmarks(appCtx, rescanAll = false)
            IndexingForegroundService.TASK_OCR_ENRICH -> IndexingForegroundService.startOcrEnrich(appCtx, rescanAll = false)
            else -> false
        }
    }

    suspend fun resumePendingTimeoutTasksIfAny(context: Context) {
        val appCtx = context.applicationContext
        val (timedOut, unfinished) = IndexingStateStore.consumePendingAndReadUnfinishedTasks(appCtx)
        // Immediately resume timed-out or unexpectedly killed unfinished runs (bypassing cooldown),
        // and also catch up indexers the user enabled earlier for new photos.
        val immediate = (timedOut + unfinished).distinct().filter { canAutoRunTask(appCtx, it) }
        val autoDue = IndexingStateStore.claimDueAutoTasks(appCtx).filter { canAutoRunTask(appCtx, it) }
        val pending = (immediate + autoDue).distinct()
        if (pending.isEmpty()) return

        val failed = mutableListOf<String>()
        for (task in pending) {
            if (IndexingStateStore.isTaskActiveInProcess(task)) continue
            try {
                val started = startResumableTask(appCtx, task)
                if (!started) {
                    failed.add(task)
                }
            } catch (cancelled: CancellationException) {
                failed.add(task)
                IndexingStateStore.savePendingResumeTasks(appCtx, failed)
                throw cancelled
            } catch (e: Exception) {
                Log.w(TAG, "Deferred foreground resume failed for $task", e)
                failed.add(task)
            }
        }
        if (failed.isNotEmpty()) {
            IndexingStateStore.savePendingResumeTasks(appCtx, failed)
        }
    }
}
