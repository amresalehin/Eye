package com.amresalehin.emregallery.ocr

import android.content.Context
import androidx.work.BackoffPolicy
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
 * All scheduled runs require the device to be charging, idle, and not low on battery.
 */
object OcrBackgroundScheduler {

    const val UNIQUE_PERIODIC_WORK_NAME = "emre_ocr_background_indexer"
    const val UNIQUE_CATCHUP_WORK_NAME = "emre_ocr_background_catchup"
    const val WORK_TAG = "emre_ocr_background"

    fun buildConstraints(): Constraints =
        Constraints.Builder()
            .setRequiresCharging(true)
            .setRequiresDeviceIdle(true)
            .setRequiresBatteryNotLow(true)
            .build()

    fun buildPeriodicRequest(
        repeatIntervalHours: Long = 6L,
        maxItemsPerRun: Int = OcrBackgroundWorker.DEFAULT_MAX_ITEMS_PER_RUN
    ): PeriodicWorkRequest =
        PeriodicWorkRequestBuilder<OcrBackgroundWorker>(
            repeatIntervalHours.coerceAtLeast(1L),
            TimeUnit.HOURS,
            1L,
            TimeUnit.HOURS
        )
            .setConstraints(buildConstraints())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30L, TimeUnit.MINUTES)
            .setInputData(workDataOf(OcrBackgroundWorker.KEY_MAX_ITEMS_PER_RUN to maxItemsPerRun))
            .addTag(WORK_TAG)
            .build()

    fun buildIdleCatchUpRequest(
        maxItemsPerRun: Int = OcrBackgroundWorker.DEFAULT_MAX_ITEMS_PER_RUN
    ): OneTimeWorkRequest =
        OneTimeWorkRequestBuilder<OcrBackgroundWorker>()
            .setConstraints(buildConstraints())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30L, TimeUnit.MINUTES)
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
