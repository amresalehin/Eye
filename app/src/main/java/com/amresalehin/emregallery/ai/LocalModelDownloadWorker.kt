package com.amresalehin.emregallery.ai

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlin.math.abs

/**
 * Foreground WorkManager worker for downloading large on-device GGUF + mmproj
 * vision models reliably even when the user backgrounds the app or locks the screen.
 */
class LocalModelDownloadWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val modelId = inputData.getString(KEY_MODEL_ID).orEmpty()
        val displayName = LocalVlmRegistry.findById(applicationContext, modelId)?.displayName
            ?: "Local AI model"
        return buildForegroundInfo(
            modelId = modelId,
            title = "Downloading $displayName",
            text = "Preparing download…",
            progressPercent = 0,
            indeterminate = true
        )
    }

    override suspend fun doWork(): Result {
        val modelId = inputData.getString(KEY_MODEL_ID)?.takeIf { it.isNotBlank() }
            ?: return Result.failure()
        val spec = LocalVlmRegistry.findById(applicationContext, modelId)
            ?: return Result.failure()

        runCatching {
            setForeground(
                buildForegroundInfo(
                    modelId = modelId,
                    title = "Downloading ${spec.displayName}",
                    text = "Starting…",
                    progressPercent = 0,
                    indeterminate = true
                )
            )
        }

        var lastNotifyMs = 0L
        return try {
            LocalAiModelManager.executeDownloadForWorker(
                context = applicationContext,
                modelId = modelId,
                onNotificationProgress = { state ->
                    val now = System.currentTimeMillis()
                    if (now - lastNotifyMs >= 800L || state.progressPercent >= 100) {
                        lastNotifyMs = now
                        val text = if (state.totalBytes > 0L) {
                            "${state.stageLabel} · ${state.progressPercent}%"
                        } else {
                            state.stageLabel.ifBlank { "Downloading…" }
                        }
                        runCatching {
                            setForegroundAsync(
                                buildForegroundInfo(
                                    modelId = modelId,
                                    title = "Downloading ${spec.displayName}",
                                    text = text,
                                    progressPercent = state.progressPercent,
                                    indeterminate = state.totalBytes <= 0L
                                )
                            )
                        }
                    }
                }
            )
            Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: java.io.IOException) {
            // Network drop / timeout / interrupted stream: the .part file is preserved, so a
            // retry resumes with an HTTP Range request instead of leaving the user to tap Retry.
            if (runAttemptCount < MAX_AUTO_RETRIES) Result.retry() else Result.failure()
        } catch (_: Exception) {
            Result.failure()
        }
    }

    private fun buildForegroundInfo(
        modelId: String,
        title: String,
        text: String,
        progressPercent: Int,
        indeterminate: Boolean
    ): ForegroundInfo {
        val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Local AI Model Downloads",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Background downloads for on-device AI models"
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }

        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(text)
            .setProgress(100, progressPercent.coerceIn(0, 100), indeterminate)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setSilent(true)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()

        val notificationId = 58000 + (abs(modelId.hashCode()) % 1000)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(notificationId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(notificationId, notification)
        }
    }

    companion object {
        const val KEY_MODEL_ID = "local_vlm_model_id"
        private const val CHANNEL_ID = "emre_local_vlm_downloads"
        private const val MAX_AUTO_RETRIES = 3

        fun uniqueWorkName(modelId: String): String = "local_vlm_download_$modelId"
    }
}
