package com.amresalehin.emregallery.ocr

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequest
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import java.util.concurrent.TimeUnit

/**
 * Schedules or cancels automatic Tier-1 background OCR indexing via [WorkManager].
 *
 * Requests are gated by charging + device-idle constraints by default so bulk indexing
 * preserves battery life and thermal headroom.
 */
object OcrBackgroundScheduler {

    const val UNIQUE_PERIODIC_WORK_NAME = "emre_ocr_background_indexer"
    const val UNIQUE_CATCHUP_WORK_NAME = "emre_ocr_background_catchup"
    const val WORK_TAG = "emre_ocr_background"

    fun buildBackgroundConstraints(
        requireCharging: Boolean = true,
        requireDeviceIdle: Boolean = true
    ): Constraints = Constraints.Builder()
        .setRequiresCharging(requireCharging)
        .setRequiresDeviceIdle(requireDeviceIdle)
        .build()

    fun buildPeriodicRequest(
        repeatIntervalHours: Long = 6L,
        maxItemsPerRun: Int = OcrBackgroundWorker.DEFAULT_MAX_ITEMS_PER_RUN,
        requireCharging: Boolean = true,
        requireDeviceIdle: Boolean = true
    ): PeriodicWorkRequest =
        PeriodicWorkRequestBuilder<OcrBackgroundWorker>(
            repeatIntervalHours.coerceAtLeast(1L),
            TimeUnit.HOURS,
            1L,
            TimeUnit.HOURS
        )
            .setConstraints(buildBackgroundConstraints(requireCharging, requireDeviceIdle))
            .setInputData(workDataOf(OcrBackgroundWorker.KEY_MAX_ITEMS_PER_RUN to maxItemsPerRun))
            .addTag(WORK_TAG)
            .build()

    fun buildIdleCatchUpRequest(
        maxItemsPerRun: Int = OcrBackgroundWorker.DEFAULT_MAX_ITEMS_PER_RUN,
        requireCharging: Boolean = true,
        requireDeviceIdle: Boolean = true
    ): OneTimeWorkRequest =
        OneTimeWorkRequestBuilder<OcrBackgroundWorker>()
            .setConstraints(buildBackgroundConstraints(requireCharging, requireDeviceIdle))
            .setInputData(workDataOf(OcrBackgroundWorker.KEY_MAX_ITEMS_PER_RUN to maxItemsPerRun))
            .addTag(WORK_TAG)
            .build()

    fun syncSchedule(context: Context, enabled: Boolean, enqueueCatchUp: Boolean = false) {
        val workManager = runCatching { WorkManager.getInstance(context.applicationContext) }
            .getOrNull() ?: return
        if (enabled) {
            workManager.enqueueUniquePeriodicWork(
                UNIQUE_PERIODIC_WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                buildPeriodicRequest()
            )
            if (enqueueCatchUp) {
                workManager.enqueueUniqueWork(
                    UNIQUE_CATCHUP_WORK_NAME,
                    ExistingWorkPolicy.KEEP,
                    buildIdleCatchUpRequest()
                )
            }
        } else {
            workManager.cancelUniqueWork(UNIQUE_PERIODIC_WORK_NAME)
            workManager.cancelUniqueWork(UNIQUE_CATCHUP_WORK_NAME)
        }
    }
}
