package com.amresalehin.emregallery

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.amresalehin.emregallery.core.preferences.PreferencesRepository
import com.amresalehin.emregallery.people.data.FaceRecognitionSettings
import android.app.ForegroundServiceStartNotAllowedException
import android.os.Build
import com.amresalehin.emregallery.intelligence.ocr.MlKitLanguage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

/**
 * Resumes interrupted background indexing tasks after Android 15+ enforces the
 * foreground-service dataSync time limit via [IndexingForegroundService.onTimeout].
 */
class IndexingResumeWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val inputTasks = inputData.getStringArray(KEY_TASKS)?.toList().orEmpty()
        val persistedTasks = IndexingForegroundService.getUnfinishedAndPendingTasks(applicationContext)
        val tasks = (inputTasks + persistedTasks).distinct()
        if (tasks.isEmpty()) return Result.success()

        val remaining = tasks.toMutableList()
        return try {
            val prefs = PreferencesRepository.getInstance(applicationContext)
            for (task in tasks) {
                when (task) {
                    IndexingForegroundService.TASK_OCR -> {
                        val languages = runCatching { prefs.ocrLanguages.first().toList() }.getOrDefault(listOf("eng"))
                        val mlKit = runCatching { prefs.mlKitLanguages.first().toList() }
                            .getOrDefault(listOf(MlKitLanguage.LATIN.code))
                        val ppOcr = runCatching { prefs.ppOcrScriptPacks.first().toList() }.getOrDefault(listOf("en"))
                        val model = runCatching { prefs.ocrModel.first() }.getOrDefault("fast")
                        val engine = runCatching { prefs.ocrEngine.first() }.getOrDefault("tesseract")
                        IndexingForegroundService.startOcr(
                            context = applicationContext,
                            languages = languages,
                            rescanAll = false,
                            modelId = model,
                            engineId = engine,
                            mlKitLanguages = mlKit,
                            ppOcrPacks = ppOcr
                        )
                    }
                    IndexingForegroundService.TASK_FACE -> {
                        val engineId = FaceRecognitionSettings.getActiveEngine(applicationContext)
                        IndexingForegroundService.startFace(
                            context = applicationContext,
                            rescanAll = false,
                            engineId = engineId
                        )
                    }
                    IndexingForegroundService.TASK_LOCATION -> {
                        IndexingForegroundService.startLocation(applicationContext, rescanAll = false)
                    }
                    IndexingForegroundService.TASK_AI -> {
                        IndexingForegroundService.startAi(applicationContext, rescanAll = false)
                    }
                    IndexingForegroundService.TASK_SEMANTIC -> {
                        IndexingForegroundService.startSemantic(applicationContext, rescanAll = false)
                    }
                    IndexingForegroundService.TASK_KNOWLEDGE -> {
                        IndexingForegroundService.startKnowledge(applicationContext, rescanAll = false)
                    }
                    IndexingForegroundService.TASK_SPEECH -> {
                        IndexingForegroundService.startSpeechTranscription(applicationContext, rescanAll = false)
                    }
                    IndexingForegroundService.TASK_VISUAL_GRAPH -> {
                        IndexingForegroundService.startVisualGraph(applicationContext)
                    }
                    IndexingForegroundService.TASK_BOOKMARKS -> {
                        IndexingForegroundService.startBookmarks(applicationContext, rescanAll = false)
                    }
                }
                remaining.remove(task)
            }
            Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            val blockedInBackground = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                e is ForegroundServiceStartNotAllowedException) || e is IllegalStateException
            if (blockedInBackground) {
                // Android 12+ forbids starting a foreground service from a background worker.
                // Persist the remaining tasks so MainActivity resumes them once foregrounded
                // instead of looping forever in WorkManager.
                Log.i(TAG, "Deferring foreground indexing resume until app returns to foreground: $remaining")
                IndexingForegroundService.savePendingResumeTasks(applicationContext, remaining)
                Result.success()
            } else {
                Log.w(TAG, "Deferred indexing resume failed; will retry", e)
                Result.retry()
            }
        }
    }

    companion object {
        private const val TAG = "IndexingResumeWorker"
        private const val UNIQUE_WORK_NAME = "indexing_timeout_resume"
        private const val KEY_TASKS = "tasks"

        fun enqueue(context: Context, tasks: List<String>) {
            if (tasks.isEmpty()) return
            IndexingForegroundService.savePendingResumeTasks(context, tasks)
            val merged = (tasks + IndexingForegroundService.getUnfinishedAndPendingTasks(context)).distinct()
            val data = Data.Builder()
                .putStringArray(KEY_TASKS, merged.toTypedArray())
                .build()
            val request = OneTimeWorkRequestBuilder<IndexingResumeWorker>()
                .setInputData(data)
                .setInitialDelay(10L, TimeUnit.SECONDS)
                .build()
            runCatching {
                WorkManager.getInstance(context.applicationContext)
                    .enqueueUniqueWork(UNIQUE_WORK_NAME, ExistingWorkPolicy.REPLACE, request)
            }.onFailure { err ->
                Log.w(TAG, "Failed to enqueue indexing resume work", err)
            }
        }
    }
}
