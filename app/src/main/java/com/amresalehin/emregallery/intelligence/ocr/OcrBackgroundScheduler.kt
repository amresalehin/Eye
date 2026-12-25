package com.amresalehin.emregallery.intelligence.ocr

import android.content.Context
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
 * Requests use WorkManager's battery-not-low constraint ([androidx.work.Constraints.Builder.setRequiresBatteryNotLow])
 * and are not gated by device charging or idle state.
 */
object OcrBackgroundScheduler {

    const val UNIQUE_PERIODIC_WORK_NAME = "emre_ocr_background_indexer"
    const val UNIQUE_CATCHUP_WORK_NAME = "emre_ocr_background_catchup"
    const val WORK_TAG = "emre_ocr_background"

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
            .setInputData(workDataOf(OcrBackgroundWorker.KEY_MAX_ITEMS_PER_RUN to maxItemsPerRun))
            .setConstraints(batteryConstraints())
            .addTag(WORK_TAG)
            .build()

    private fun batteryConstraints() = androidx.work.Constraints.Builder()
        .setRequiresBatteryNotLow(true)
        .build()

    fun buildIdleCatchUpRequest(
        maxItemsPerRun: Int = OcrBackgroundWorker.DEFAULT_MAX_ITEMS_PER_RUN
    ): OneTimeWorkRequest =
        OneTimeWorkRequestBuilder<OcrBackgroundWorker>()
            .setInputData(workDataOf(OcrBackgroundWorker.KEY_MAX_ITEMS_PER_RUN to maxItemsPerRun))
            .setConstraints(batteryConstraints())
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
