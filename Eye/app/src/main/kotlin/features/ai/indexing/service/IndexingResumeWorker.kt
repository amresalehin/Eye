package com.amresalehin.emregallery.ai.indexing.service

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
import com.amresalehin.emregallery.ai.ocr.MlKitLanguage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit
import com.amresalehin.emregallery.*

/**
 * Resumes interrupted background indexing tasks after Android 15+ enforces the
 * foreground-service dataSync time limit via [IndexingForegroundService.onTimeout].
 */
class IndexingResumeWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        // Only resume tasks still marked pending/unfinished in prefs so explicitly cancelled tasks
        // are never resurrected from stale WorkManager inputData.
        val persistedTasks = IndexingForegroundService.getUnfinishedAndPendingTasks(applicationContext)
        if (persistedTasks.isEmpty()) return Result.success()

        val remaining = persistedTasks.toMutableList()
        val deferred = mutableListOf<String>()
        return try {
            for (task in persistedTasks) {
                if (IndexingForegroundService.isTaskActiveInProcess(task)) {
                    remaining.remove(task)
                    continue
                }
                if (!IndexingForegroundService.canAutoRunTask(applicationContext, task)) {
                    remaining.remove(task)
                    continue
                }
                val started = IndexingForegroundService.startResumableTask(applicationContext, task)
                if (!started) {
                    deferred.add(task)
                }
                remaining.remove(task)
            }
            if (deferred.isNotEmpty()) {
                Log.i(TAG, "Deferring foreground indexing resume until app returns to foreground: $deferred")
                IndexingForegroundService.savePendingResumeTasks(applicationContext, deferred)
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

        fun cancel(context: Context) {
            runCatching {
                WorkManager.getInstance(context.applicationContext)
                    .cancelUniqueWork(UNIQUE_WORK_NAME)
            }
        }
    }
}
