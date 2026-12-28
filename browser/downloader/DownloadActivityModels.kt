package com.amresalehin.emregallery.browser.downloader

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import com.amresalehin.emregallery.core.media.DeliveryProtocol
import com.amresalehin.emregallery.core.media.LiveStatus
import com.amresalehin.emregallery.core.media.MediaKind

enum class DownloadActivityStatus {
    DOWNLOADING,
    RETRYING,
    PAUSED,
    FAILED,
    FINISHED
}

data class DownloadActivityItem(
    val id: String,
    val workId: String? = null,
    val title: String,
    val mediaUrl: String,
    val thumbnailUrl: String? = null,
    val localUri: String? = null,
    val isVideo: Boolean = false,
    val isAudio: Boolean = false,
    val isStream: Boolean = false,
    val format: String = "MP4",
    val mediaKind: MediaKind = MediaKind.infer(mediaUrl, null, isVideo, isAudio, isStream),
    val deliveryProtocol: DeliveryProtocol = DeliveryProtocol.infer(mediaUrl, null, isStream),
    val liveStatus: LiveStatus = LiveStatus.UNKNOWN,
    val status: DownloadActivityStatus = DownloadActivityStatus.DOWNLOADING,
    val progress: Float = 0f,
    val bytesRead: Long = 0L,
    val totalBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val errorMessage: String? = null,
    val timestampMillis: Long = System.currentTimeMillis(),
    val durationHint: String? = null,
    val durationMillis: Long? = null,
    val retryCount: Int = 0,
    val maxRetries: Int = 5,
    val nextRetryTimestampMillis: Long? = null,
    val retryDelaySeconds: Long? = null,
    val stackId: String? = null,
    val stackTitle: String? = null,
    val sourceDomain: String? = null,
    val sourceUrl: String? = null,
    val downloadHeaders: Map<String, String> = emptyMap()
) {
    val isFailed: Boolean get() = status == DownloadActivityStatus.FAILED
    val isDownloading: Boolean get() = status == DownloadActivityStatus.DOWNLOADING
    val isFinished: Boolean get() = status == DownloadActivityStatus.FINISHED
    val isPaused: Boolean get() = status == DownloadActivityStatus.PAUSED
    val isRetrying: Boolean get() = status == DownloadActivityStatus.RETRYING
}

/** Shared in-memory runtime state for [DownloadActivityManager] modules. */
internal object DownloadActivityState {
    const val TAG = "DownloadActivityManager"

    val activitiesFlow = MutableStateFlow<List<DownloadActivityItem>>(emptyList())
    val activities: StateFlow<List<DownloadActivityItem>> = activitiesFlow.asStateFlow()

    @Volatile
    var appContext: Context? = null

    val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    val activeRetryJobs = ConcurrentHashMap<String, Job>()
}

/** Display formatters for download byte counts, transfer speeds, and timestamps. */
internal object DownloadActivityFormatters {

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0) return "0 B"
        val kb = bytes / 1024.0
        val mb = kb / 1024.0
        val gb = mb / 1024.0
        return when {
            gb >= 1.0 -> String.format(Locale.US, "%.2fGB", gb)
            mb >= 1.0 -> String.format(Locale.US, "%.2fMB", mb)
            kb >= 1.0 -> String.format(Locale.US, "%.1fKB", kb)
            else -> "$bytes B"
        }
    }

    fun formatSpeed(speedBytesPerSec: Long): String {
        if (speedBytesPerSec <= 0) return "0.00MB/s"
        val mb = speedBytesPerSec / (1024.0 * 1024.0)
        return if (mb >= 0.05) {
            String.format(Locale.US, "%.2fMB/s", mb)
        } else {
            val kb = speedBytesPerSec / 1024.0
            String.format(Locale.US, "%.1fKB/s", kb)
        }
    }

    fun formatDate(timestampMillis: Long): String {
        if (timestampMillis <= 0L) return "Recent"
        val now = System.currentTimeMillis()
        val diff = now - timestampMillis
        val timeFormat = SimpleDateFormat("HH:mm", Locale.getDefault())
        val timeStr = runCatching { timeFormat.format(Date(timestampMillis)) }.getOrDefault("")

        return when {
            diff in 0..(24 * 3600 * 1000L) -> if (timeStr.isNotBlank()) "Today, $timeStr" else "Today"
            diff in (24 * 3600 * 1000L)..(48 * 3600 * 1000L) -> if (timeStr.isNotBlank()) "Yesterday, $timeStr" else "Yesterday"
            else -> {
                runCatching {
                    val dateFormat = SimpleDateFormat("MMM d, HH:mm", Locale.getDefault())
                    dateFormat.format(Date(timestampMillis))
                }.getOrDefault("Recent")
            }
        }
    }
}
