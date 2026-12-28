package com.amresalehin.emregallery.browser.downloader

import android.content.Context
import java.util.UUID
import com.amresalehin.emregallery.core.media.DeliveryProtocol
import com.amresalehin.emregallery.core.media.LiveStatus
import com.amresalehin.emregallery.core.media.MediaClassifier
import com.amresalehin.emregallery.core.media.MediaKind

/** Queueing, progress updates, pause/cancel/resume/retry controls, and history pruning for [DownloadActivityManager]. */
internal object DownloadActivityLifecycleController {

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
    ) {
        val current = DownloadActivityState.activitiesFlow.value.toMutableList()
        val existing = current.firstOrNull { it.id == id }
        current.removeAll { it.id == id }
        current.add(
            0,
            DownloadActivityItem(
                id = id,
                workId = workId,
                title = title,
                mediaUrl = mediaUrl,
                thumbnailUrl = thumbnailUrl?.takeIf { it.isNotBlank() }
                    ?: existing?.thumbnailUrl?.takeUnless { MediaClassifier.isStreamManifestUrl(it) }
                    ?: if (!isVideo && !isStream) mediaUrl else null,
                isVideo = isVideo,
                isAudio = isAudio,
                isStream = isStream,
                format = format.ifBlank { if (isVideo) "MP4" else "JPG" },
                status = DownloadActivityStatus.DOWNLOADING,
                progress = existing?.progress ?: 0.05f,
                bytesRead = existing?.bytesRead ?: 0L,
                totalBytes = existing?.totalBytes ?: 0L,
                retryCount = if (isRetry) (existing?.retryCount ?: 0) else 0,
                maxRetries = existing?.maxRetries ?: 5,
                timestampMillis = System.currentTimeMillis(),
                stackId = stackId ?: existing?.stackId,
                stackTitle = stackTitle ?: existing?.stackTitle,
                sourceDomain = sourceDomain ?: existing?.sourceDomain,
                sourceUrl = sourceUrl ?: existing?.sourceUrl,
                downloadHeaders = downloadHeaders.ifEmpty { existing?.downloadHeaders.orEmpty() },
                durationMillis = durationMillis ?: existing?.durationMillis,
                mediaKind = mediaKind ?: existing?.mediaKind ?: MediaKind.infer(mediaUrl, null, isVideo, isAudio, isStream),
                deliveryProtocol = deliveryProtocol ?: existing?.deliveryProtocol ?: DeliveryProtocol.infer(mediaUrl, null, isStream),
                liveStatus = liveStatus ?: existing?.liveStatus ?: LiveStatus.UNKNOWN
            )
        )
        DownloadActivityState.activitiesFlow.value = current
        DownloadActivityPersistence.persistActivities()
    }

    fun recordBatchQueued(
        items: List<ScrapedMediaItem>,
        workIds: List<UUID>? = null,
        stackId: String? = null,
        stackTitle: String? = null,
        sourceDomain: String? = null,
        sourceUrl: String? = null
    ) {
        val current = DownloadActivityState.activitiesFlow.value.toMutableList()
        val newItems = items.mapIndexed { index, item ->
            val wId = workIds?.getOrNull(index)?.toString()
            DownloadActivityItem(
                id = item.id,
                workId = wId,
                title = item.title,
                mediaUrl = item.url,
                thumbnailUrl = item.thumbnailUrl?.takeIf { it.isNotBlank() }
                    ?: if (!item.isVideo && !item.isStream) item.url else null,
                isVideo = item.isVideo,
                isAudio = item.isAudio,
                isStream = item.isStream,
                format = item.format.ifBlank { if (item.isVideo) "MP4" else "JPG" },
                status = DownloadActivityStatus.DOWNLOADING,
                progress = 0.05f,
                timestampMillis = System.currentTimeMillis(),
                stackId = stackId,
                stackTitle = stackTitle,
                sourceDomain = sourceDomain,
                sourceUrl = sourceUrl,
                downloadHeaders = item.downloadHeaders,
                durationMillis = item.durationMillis,
                mediaKind = item.mediaKind,
                deliveryProtocol = item.deliveryProtocol,
                liveStatus = item.liveStatus
            )
        }
        val newIds = newItems.map { it.id }.toSet()
        current.removeAll { it.id in newIds }
        current.addAll(0, newItems)
        DownloadActivityState.activitiesFlow.value = current
        DownloadActivityPersistence.persistActivities()
    }

    fun updateProgress(
        itemId: String,
        progress: Float,
        bytesRead: Long,
        totalBytes: Long,
        speedBytesPerSec: Long = 0L
    ) {
        val current = DownloadActivityState.activitiesFlow.value
        val index = current.indexOfFirst { it.id == itemId }
        if (index >= 0) {
            val existing = current[index]
            if (existing.status == DownloadActivityStatus.PAUSED ||
                existing.status == DownloadActivityStatus.FINISHED ||
                existing.errorMessage == "Cancelled by user"
            ) {
                return
            }
            val updated = current.toMutableList()
            updated[index] = existing.copy(
                status = DownloadActivityStatus.DOWNLOADING,
                progress = progress.coerceIn(0f, 1f),
                bytesRead = bytesRead,
                totalBytes = if (totalBytes > 0) totalBytes else existing.totalBytes,
                speedBytesPerSec = speedBytesPerSec
            )
            DownloadActivityState.activitiesFlow.value = updated
        }
    }

    fun markFinished(
        itemId: String,
        localUri: String,
        sizeBytes: Long,
        thumbnailUrl: String? = null,
        durationMillis: Long? = null
    ) {
        val current = DownloadActivityState.activitiesFlow.value.toMutableList()
        val index = current.indexOfFirst { it.id == itemId }
        if (index >= 0) {
            val existing = current[index]
            current[index] = existing.copy(
                status = DownloadActivityStatus.FINISHED,
                progress = 1.0f,
                localUri = localUri,
                thumbnailUrl = thumbnailUrl ?: existing.thumbnailUrl ?: localUri,
                durationMillis = durationMillis ?: existing.durationMillis,
                bytesRead = sizeBytes,
                totalBytes = sizeBytes,
                timestampMillis = System.currentTimeMillis()
            )
        }
        DownloadActivityState.activitiesFlow.value = current
        DownloadActivityState.appContext?.let { ctx ->
            com.amresalehin.emregallery.AppNotifications.safeCancel(
                ctx,
                com.amresalehin.emregallery.AppNotifications.downloadNotificationId(itemId)
            )
        }
        DownloadActivityPersistence.persistActivities(immediate = true)
        DownloadActivityPersistence.syncWithInboxRepository()
    }

    fun pauseDownload(context: Context, itemId: String) {
        DownloadActivityState.activeRetryJobs[itemId]?.cancel()
        DownloadActivityState.activeRetryJobs.remove(itemId)
        val current = DownloadActivityState.activitiesFlow.value.toMutableList()
        val index = current.indexOfFirst { it.id == itemId }
        if (index >= 0) {
            val existing = current[index]
            existing.workId?.let { wId ->
                runCatching {
                    DownloadQueueManager.cancelDownload(context, UUID.fromString(wId))
                }
            }
            runCatching {
                androidx.work.WorkManager.getInstance(context.applicationContext)
                    .cancelAllWorkByTag("item_$itemId")
            }
            val pausedItem = existing.copy(
                status = DownloadActivityStatus.PAUSED,
                speedBytesPerSec = 0L,
                nextRetryTimestampMillis = null,
                retryDelaySeconds = null
            )
            current[index] = pausedItem
            DownloadActivityState.activitiesFlow.value = current
            DownloadActivityPersistence.persistActivities(immediate = true)
            com.amresalehin.emregallery.AppNotifications.showPausedDownloadNotification(
                context = context,
                itemId = pausedItem.id,
                title = pausedItem.title,
                bytesRead = pausedItem.bytesRead,
                totalBytes = pausedItem.totalBytes
            )
        }
    }

    fun cancelDownload(context: Context, itemId: String) {
        DownloadActivityState.activeRetryJobs[itemId]?.cancel()
        DownloadActivityState.activeRetryJobs.remove(itemId)
        val current = DownloadActivityState.activitiesFlow.value.toMutableList()
        val index = current.indexOfFirst { it.id == itemId }
        if (index >= 0) {
            val existing = current[index]
            existing.workId?.let { wId ->
                runCatching {
                    DownloadQueueManager.cancelDownload(context, UUID.fromString(wId))
                }
            }
            current[index] = existing.copy(
                status = DownloadActivityStatus.FAILED,
                speedBytesPerSec = 0L,
                errorMessage = "Cancelled by user",
                nextRetryTimestampMillis = null,
                retryDelaySeconds = null
            )
            DownloadActivityState.activitiesFlow.value = current
            DownloadActivityPersistence.persistActivities(immediate = true)
        }
        runCatching {
            androidx.work.WorkManager.getInstance(context.applicationContext)
                .cancelAllWorkByTag("item_$itemId")
        }
        DownloadQueueManager.markDownloadCompleted(itemId)
        com.amresalehin.emregallery.AppNotifications.safeCancel(
            context,
            com.amresalehin.emregallery.AppNotifications.downloadNotificationId(itemId)
        )
    }

    fun resumeDownload(context: Context, itemId: String) {
        retryDownload(context, itemId)
    }

    fun retryDownload(context: Context, itemId: String) {
        val current = DownloadActivityState.activitiesFlow.value.toMutableList()
        val index = current.indexOfFirst { it.id == itemId }
        if (index >= 0) {
            val item = current[index]
            // Cancel any pending automatic retry to prevent duplicate requests
            DownloadActivityState.activeRetryJobs[itemId]?.cancel()
            DownloadActivityState.activeRetryJobs.remove(itemId)

            val scraped = ScrapedMediaItem(
                id = item.id,
                url = item.mediaUrl,
                title = item.title,
                thumbnailUrl = item.thumbnailUrl,
                isVideo = item.isVideo,
                isAudio = item.isAudio,
                isStream = item.isStream,
                format = item.format,
                downloadHeaders = item.downloadHeaders,
                durationMillis = item.durationMillis,
                mediaKind = item.mediaKind,
                deliveryProtocol = item.deliveryProtocol,
                liveStatus = item.liveStatus
            )
            val newWorkId = DownloadQueueManager.enqueueDownload(
                context = context,
                item = scraped,
                referer = item.sourceUrl,
                stackId = item.stackId,
                stackTitle = item.stackTitle,
                sourceDomain = item.sourceDomain,
                sourceUrl = item.sourceUrl,
                isRetry = true
            )
            current[index] = item.copy(
                status = DownloadActivityStatus.DOWNLOADING,
                workId = newWorkId.toString(),
                progress = if (item.bytesRead > 0 && item.totalBytes > 0) item.bytesRead.toFloat() / item.totalBytes.toFloat() else 0.05f,
                errorMessage = null,
                retryCount = 0, // Reset attempt count on manual retry
                nextRetryTimestampMillis = null,
                retryDelaySeconds = null,
                timestampMillis = System.currentTimeMillis()
            )
            DownloadActivityState.activitiesFlow.value = current
            DownloadActivityPersistence.persistActivities()
        }
    }

    fun retryAllFailed(context: Context) {
        val failed = DownloadActivityState.activitiesFlow.value.filter { it.isFailed }
        for (f in failed) {
            retryDownload(context, f.id)
        }
    }

    fun deleteActivity(itemId: String) {
        DownloadActivityState.activeRetryJobs[itemId]?.cancel()
        DownloadActivityState.activeRetryJobs.remove(itemId)
        val current = DownloadActivityState.activitiesFlow.value.toMutableList()
        val removed = current.filter { it.id == itemId }
        current.removeAll { it.id == itemId }
        DownloadActivityState.activitiesFlow.value = current
        DownloadActivityState.appContext?.let { ctx ->
            com.amresalehin.emregallery.AppNotifications.safeCancel(
                ctx,
                com.amresalehin.emregallery.AppNotifications.downloadNotificationId(itemId)
            )
        }
        DownloadActivityPersistence.persistActivities(immediate = true)
        DownloadThumbnailCleanupManager.deleteManagedThumbnailsAsync(removed)
    }

    fun cancelAllActive(context: Context) {
        for ((_, job) in DownloadActivityState.activeRetryJobs) {
            job.cancel()
        }
        DownloadActivityState.activeRetryJobs.clear()
        DownloadQueueManager.cancelAll(context)
        val current = DownloadActivityState.activitiesFlow.value.toMutableList()
        for (i in current.indices) {
            if (current[i].status == DownloadActivityStatus.DOWNLOADING ||
                current[i].status == DownloadActivityStatus.RETRYING ||
                current[i].status == DownloadActivityStatus.PAUSED
            ) {
                com.amresalehin.emregallery.AppNotifications.safeCancel(
                    context,
                    com.amresalehin.emregallery.AppNotifications.downloadNotificationId(current[i].id)
                )
                current[i] = current[i].copy(
                    status = DownloadActivityStatus.FAILED,
                    speedBytesPerSec = 0L,
                    errorMessage = "Cancelled by user",
                    nextRetryTimestampMillis = null,
                    retryDelaySeconds = null
                )
            }
        }
        DownloadActivityState.activitiesFlow.value = current
        DownloadActivityPersistence.persistActivities(immediate = true)
    }

    fun clearFinished() {
        val current = DownloadActivityState.activitiesFlow.value.toMutableList()
        val removed = current.filter { it.status == DownloadActivityStatus.FINISHED }
        current.removeAll { it.status == DownloadActivityStatus.FINISHED }
        DownloadActivityState.activitiesFlow.value = current
        DownloadActivityPersistence.persistActivities(immediate = true)
        DownloadThumbnailCleanupManager.deleteManagedThumbnailsAsync(removed)
    }
}
