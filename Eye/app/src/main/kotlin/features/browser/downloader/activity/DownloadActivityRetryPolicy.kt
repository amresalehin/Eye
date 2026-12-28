package com.amresalehin.emregallery.browser.downloader

import android.content.Context
import android.util.Log
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

/** Transient failure classification, exponential backoff scheduling, and persisted retry recovery. */
internal object DownloadActivityRetryPolicy {

    fun resumePersistedRetries(context: Context) {
        val now = System.currentTimeMillis()
        val retryingItems = DownloadActivityState.activitiesFlow.value.filter { it.status == DownloadActivityStatus.RETRYING }
        for (item in retryingItems) {
            val nextTime = item.nextRetryTimestampMillis
            if (nextTime != null) {
                val remainingMillis = nextTime - now
                val remainingSec = if (remainingMillis > 0) (remainingMillis + 999L) / 1000L else 0L
                scheduleRetryExecution(context, item.id, remainingSec)
            } else {
                scheduleRetryExecution(context, item.id, 0L)
            }
        }
    }

    /**
     * Determines whether an error is a transient failure eligible for automatic retry.
     * Handles HTTP 429 (Too Many Requests), HTTP 5xx server errors, and network/socket timeouts.
     */
    fun isTemporaryFailure(statusCode: Int, errorMessage: String?): Boolean {
        if (statusCode == 429) return true
        if (statusCode in listOf(500, 502, 503, 504)) return true
        if (statusCode == -1) {
            val msg = errorMessage?.lowercase(Locale.ROOT).orEmpty()
            if (msg.contains("timeout") ||
                msg.contains("reset") ||
                msg.contains("connection") ||
                msg.contains("failed to connect") ||
                msg.contains("network") ||
                msg.contains("socket") ||
                msg.contains("broken pipe") ||
                msg.contains("429")
            ) {
                return true
            }
        }
        return false
    }

    /**
     * Calculates retry delay respecting server Retry-After header if present;
     * otherwise applies exponential backoff with jitter on the schedule:
     * Attempt 1: 2s
     * Attempt 2: 4s
     * Attempt 3: 8s
     * Attempt 4: 16s
     * Attempt 5: 32s
     * Jitter adds random duration (up to 50% of base), preventing server thundering-herd.
     */
    fun calculateRetryDelaySeconds(attempt: Int, retryAfterSeconds: Long?): Long {
        if (retryAfterSeconds != null && retryAfterSeconds > 0L) {
            return retryAfterSeconds.coerceIn(1L, 300L)
        }
        val baseDelays = listOf(2L, 4L, 8L, 16L, 32L)
        val index = (attempt - 1).coerceIn(0, baseDelays.size - 1)
        val base = baseDelays[index]
        val maxJitter = (base * 0.5).toLong().coerceAtLeast(1L)
        val jitter = (0..maxJitter).random()
        return base + jitter
    }

    /**
     * Handles download failure. Returns true if an automatic retry has been scheduled.
     * Stops automatic retries once max retries (5) are exhausted and permits manual retry.
     */
    fun handleDownloadFailure(
        context: Context,
        itemId: String,
        statusCode: Int,
        errorMessage: String?,
        retryAfterSeconds: Long?
    ): Boolean {
        val current = DownloadActivityState.activitiesFlow.value.toMutableList()
        val index = current.indexOfFirst { it.id == itemId }
        if (index < 0) return false

        val item = current[index]
        if (item.status == DownloadActivityStatus.PAUSED ||
            item.status == DownloadActivityStatus.FINISHED ||
            item.errorMessage == "Cancelled by user"
        ) {
            Log.d(DownloadActivityState.TAG, "Ignoring failure callback for item $itemId with status ${item.status}")
            return false
        }

        val isTransient = isTemporaryFailure(statusCode, errorMessage)
        val nextAttempt = item.retryCount + 1

        if (isTransient && nextAttempt <= item.maxRetries) {
            val delaySec = calculateRetryDelaySeconds(nextAttempt, retryAfterSeconds)
            val nextRetryEpoch = System.currentTimeMillis() + (delaySec * 1000L)
            current[index] = item.copy(
                status = DownloadActivityStatus.RETRYING,
                retryCount = nextAttempt,
                maxRetries = 5,
                nextRetryTimestampMillis = nextRetryEpoch,
                retryDelaySeconds = delaySec,
                errorMessage = null // Never mark as failed until all 5 automatic retries conclude
            )
            DownloadActivityState.activitiesFlow.value = current
            DownloadActivityPersistence.persistActivities()
            scheduleRetryExecution(context, itemId, delaySec)
            return true
        } else {
            // Retries exhausted or non-transient error: stop automatic attempts, allow manual retry
            DownloadActivityState.activeRetryJobs[itemId]?.cancel()
            DownloadActivityState.activeRetryJobs.remove(itemId)
            current[index] = item.copy(
                status = DownloadActivityStatus.FAILED,
                nextRetryTimestampMillis = null,
                retryDelaySeconds = null,
                errorMessage = errorMessage ?: "Download failed"
            )
            DownloadActivityState.activitiesFlow.value = current
            DownloadActivityPersistence.persistActivities(immediate = true)
            return false
        }
    }

    /**
     * Schedules retry execution with deduplication, preventing duplicate retry jobs.
     */
    fun scheduleRetryExecution(context: Context, itemId: String, delaySeconds: Long) {
        // Prevent duplicate retry requests
        DownloadActivityState.activeRetryJobs[itemId]?.cancel()

        val job = DownloadActivityState.scope.launch {
            if (delaySeconds > 0L) {
                delay(delaySeconds * 1000L)
            }
            val current = DownloadActivityState.activitiesFlow.value.firstOrNull { it.id == itemId }
            if (current != null && current.status == DownloadActivityStatus.RETRYING) {
                executeScheduledRetry(context, current)
            }
            DownloadActivityState.activeRetryJobs.remove(itemId)
        }
        DownloadActivityState.activeRetryJobs[itemId] = job
    }

    private fun executeScheduledRetry(context: Context, item: DownloadActivityItem) {
        val current = DownloadActivityState.activitiesFlow.value.toMutableList()
        val index = current.indexOfFirst { it.id == item.id }
        if (index < 0) return

        val existing = current[index]
        if (existing.status == DownloadActivityStatus.DOWNLOADING) return

        current[index] = existing.copy(
            status = DownloadActivityStatus.DOWNLOADING,
            nextRetryTimestampMillis = null,
            retryDelaySeconds = null
        )
        DownloadActivityState.activitiesFlow.value = current
        DownloadActivityPersistence.persistActivities()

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
        val workId = DownloadQueueManager.enqueueDownload(
            context = context,
            item = scraped,
            referer = item.sourceUrl,
            stackId = item.stackId,
            stackTitle = item.stackTitle,
            sourceDomain = item.sourceDomain,
            sourceUrl = item.sourceUrl,
            isRetry = true
        )
        val reloaded = DownloadActivityState.activitiesFlow.value.toMutableList()
        val idx = reloaded.indexOfFirst { it.id == item.id }
        if (idx >= 0) {
            reloaded[idx] = reloaded[idx].copy(workId = workId.toString())
            DownloadActivityState.activitiesFlow.value = reloaded
            DownloadActivityPersistence.persistActivities()
        }
    }

    fun markFailed(
        itemId: String,
        errorMessage: String
    ) {
        val current = DownloadActivityState.activitiesFlow.value.toMutableList()
        val index = current.indexOfFirst { it.id == itemId }
        if (index >= 0) {
            val existing = current[index]
            current[index] = existing.copy(
                status = DownloadActivityStatus.FAILED,
                errorMessage = errorMessage
            )
        }
        DownloadActivityState.activitiesFlow.value = current
        DownloadActivityPersistence.persistActivities(immediate = true)
    }
}
