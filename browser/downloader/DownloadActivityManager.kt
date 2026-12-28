package com.amresalehin.emregallery.browser.downloader

import android.content.Context
import kotlinx.coroutines.flow.StateFlow
import java.util.UUID
import com.amresalehin.emregallery.core.media.DeliveryProtocol
import com.amresalehin.emregallery.core.media.LiveStatus
import com.amresalehin.emregallery.core.media.MediaKind
import com.amresalehin.emregallery.core.storage.StorageCleanupResult

object DownloadActivityManager {
    val activities: StateFlow<List<DownloadActivityItem>> = DownloadActivityState.activities

    fun initialize(context: Context) {
        if (DownloadActivityState.appContext == null) {
            DownloadActivityState.appContext = context.applicationContext
            DownloadActivityPersistence.loadPersistedActivities()
            // 1. Sanitize any stale false 4K labels from persisted items
            // 2. Ensure any items marked failed prematurely from temporary 429 errors resume as RETRYING under downloading filter
            val cleaned = DownloadActivityState.activitiesFlow.value.map { item ->
                var updated = item
                if (!item.isVideo && item.format.contains("4K", ignoreCase = true)) {
                    val clean = if (item.mediaUrl.lowercase().contains(".png") || item.title.lowercase().endsWith(".png")) "PNG" else "JPG"
                    updated = updated.copy(format = clean)
                }
                if (updated.status == DownloadActivityStatus.FAILED && DownloadActivityRetryPolicy.isTemporaryFailure(-1, updated.errorMessage) && updated.retryCount < updated.maxRetries) {
                    val nextAttempt = updated.retryCount + 1
                    val delaySec = DownloadActivityRetryPolicy.calculateRetryDelaySeconds(nextAttempt, null)
                    updated = updated.copy(
                        status = DownloadActivityStatus.RETRYING,
                        retryCount = nextAttempt,
                        maxRetries = 5,
                        nextRetryTimestampMillis = System.currentTimeMillis() + (delaySec * 1000L),
                        retryDelaySeconds = delaySec,
                        errorMessage = null
                    )
                }
                updated
            }
            DownloadActivityState.activitiesFlow.value = cleaned
            DownloadActivityPersistence.persistActivities(immediate = true)
            DownloadActivityPersistence.syncWithInboxRepository()
            DownloadThumbnailCleanupManager.pruneOrphanedMediaThumbnails(context.applicationContext)
            DownloadActivityRetryPolicy.resumePersistedRetries(context.applicationContext)
        }
    }

    // Persistence & inbox sync

    fun syncWithInboxRepository() = DownloadActivityPersistence.syncWithInboxRepository()


    // Queueing, progress & user controls

    fun recordQueued(
        id: String,
        title: String,
        mediaUrl: String,
        thumbnailUrl: String? = null,
        isVideo: Boolean = false,
        isAudio: Boolean = false,
        isStream: Boolean = false,
        format: String = "JPG",
        workId: String? = null,
        isRetry: Boolean = false,
        stackId: String? = null,
        stackTitle: String? = null,
        sourceDomain: String? = null,
        sourceUrl: String? = null,
        downloadHeaders: Map<String, String> = emptyMap(),
        durationMillis: Long? = null,
        mediaKind: MediaKind? = null,
        deliveryProtocol: DeliveryProtocol? = null,
        liveStatus: LiveStatus? = null
    ) = DownloadActivityLifecycleController.recordQueued(id = id, title = title, mediaUrl = mediaUrl, thumbnailUrl = thumbnailUrl, isVideo = isVideo, isAudio = isAudio, isStream = isStream, format = format, workId = workId, isRetry = isRetry, stackId = stackId, stackTitle = stackTitle, sourceDomain = sourceDomain, sourceUrl = sourceUrl, downloadHeaders = downloadHeaders, durationMillis = durationMillis, mediaKind = mediaKind, deliveryProtocol = deliveryProtocol, liveStatus = liveStatus)

    fun recordBatchQueued(
        items: List<ScrapedMediaItem>,
        workIds: List<UUID>? = null,
        stackId: String? = null,
        stackTitle: String? = null,
        sourceDomain: String? = null,
        sourceUrl: String? = null
    ) = DownloadActivityLifecycleController.recordBatchQueued(items = items, workIds = workIds, stackId = stackId, stackTitle = stackTitle, sourceDomain = sourceDomain, sourceUrl = sourceUrl)

    fun updateProgress(
        itemId: String,
        progress: Float,
        bytesRead: Long,
        totalBytes: Long,
        speedBytesPerSec: Long = 0L
    ) = DownloadActivityLifecycleController.updateProgress(itemId = itemId, progress = progress, bytesRead = bytesRead, totalBytes = totalBytes, speedBytesPerSec = speedBytesPerSec)

    fun markFinished(
        itemId: String,
        localUri: String,
        sizeBytes: Long,
        thumbnailUrl: String? = null,
        durationMillis: Long? = null
    ) = DownloadActivityLifecycleController.markFinished(itemId = itemId, localUri = localUri, sizeBytes = sizeBytes, thumbnailUrl = thumbnailUrl, durationMillis = durationMillis)

    fun pauseDownload(context: Context, itemId: String) = DownloadActivityLifecycleController.pauseDownload(context = context, itemId = itemId)

    fun cancelDownload(context: Context, itemId: String) = DownloadActivityLifecycleController.cancelDownload(context = context, itemId = itemId)

    fun resumeDownload(context: Context, itemId: String) = DownloadActivityLifecycleController.resumeDownload(context = context, itemId = itemId)

    fun retryDownload(context: Context, itemId: String) = DownloadActivityLifecycleController.retryDownload(context = context, itemId = itemId)

    fun retryAllFailed(context: Context) = DownloadActivityLifecycleController.retryAllFailed(context = context)

    fun deleteActivity(itemId: String) = DownloadActivityLifecycleController.deleteActivity(itemId = itemId)

    fun cancelAllActive(context: Context) = DownloadActivityLifecycleController.cancelAllActive(context = context)

    fun clearFinished() = DownloadActivityLifecycleController.clearFinished()


    // Failure classification & exponential-backoff retries

    fun isTemporaryFailure(statusCode: Int, errorMessage: String?): Boolean = DownloadActivityRetryPolicy.isTemporaryFailure(statusCode = statusCode, errorMessage = errorMessage)

    fun calculateRetryDelaySeconds(attempt: Int, retryAfterSeconds: Long?): Long = DownloadActivityRetryPolicy.calculateRetryDelaySeconds(attempt = attempt, retryAfterSeconds = retryAfterSeconds)

    fun handleDownloadFailure(
        context: Context,
        itemId: String,
        statusCode: Int,
        errorMessage: String?,
        retryAfterSeconds: Long?
    ): Boolean = DownloadActivityRetryPolicy.handleDownloadFailure(context = context, itemId = itemId, statusCode = statusCode, errorMessage = errorMessage, retryAfterSeconds = retryAfterSeconds)

    fun scheduleRetryExecution(context: Context, itemId: String, delaySeconds: Long) = DownloadActivityRetryPolicy.scheduleRetryExecution(context = context, itemId = itemId, delaySeconds = delaySeconds)

    fun markFailed(
        itemId: String,
        errorMessage: String
    ) = DownloadActivityRetryPolicy.markFailed(itemId = itemId, errorMessage = errorMessage)


    // Managed thumbnail orphan cleanup

    internal fun measureOrphanedMediaThumbnails(context: Context): Pair<Long, Int> = DownloadThumbnailCleanupManager.measureOrphanedMediaThumbnails(context = context)

    internal fun pruneOrphanedMediaThumbnails(context: Context): StorageCleanupResult = DownloadThumbnailCleanupManager.pruneOrphanedMediaThumbnails(context = context)


    // Display formatters

    fun formatBytes(bytes: Long): String = DownloadActivityFormatters.formatBytes(bytes = bytes)

    fun formatSpeed(speedBytesPerSec: Long): String = DownloadActivityFormatters.formatSpeed(speedBytesPerSec = speedBytesPerSec)

    fun formatDate(timestampMillis: Long): String = DownloadActivityFormatters.formatDate(timestampMillis = timestampMillis)
}
