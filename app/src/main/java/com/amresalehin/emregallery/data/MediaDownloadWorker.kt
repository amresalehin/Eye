package com.amresalehin.emregallery.data

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import kotlin.math.abs

/**
 * Persistent background downloader worker powered by Android Jetpack WorkManager.
 * Runs as a foreground service with a unique notification ID to ensure uninterrupted downloading.
 * Incorporates byte-level progress reporting, HTTP Range resumable downloading, headers/cookies propagation,
 * and social video remuxing with yt-dlp and AndroidMediaMuxer.
 */
class MediaDownloadWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    private fun getWorkerNotificationId(key: String): Int {
        return 4001 + ((key.hashCode() and 0x7fffffff) % 50000)
    }

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val itemId = inputData.getString(KEY_ITEM_ID) ?: id.toString()
        val title = inputData.getString(KEY_TITLE) ?: inputData.getString(KEY_FILE_NAME) ?: "Media"
        return createSilentForegroundInfo(title, getWorkerNotificationId(itemId))
    }

    private fun createSilentForegroundInfo(title: String, notificationId: Int): ForegroundInfo {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val notificationManager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (notificationManager.getNotificationChannel(SILENT_CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    SILENT_CHANNEL_ID,
                    "Media Downloads",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Silent background media downloads"
                    setSound(null, null)
                    enableVibration(false)
                    setShowBadge(false)
                }
                notificationManager.createNotificationChannel(channel)
            }
        }

        val notification = NotificationCompat.Builder(applicationContext, SILENT_CHANNEL_ID)
            .setContentTitle("Downloading media")
            .setContentText(title)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setSilent(true)
            .setOngoing(true)
            .setAutoCancel(false)
            .build()

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(notificationId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(notificationId, notification)
        }
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val mediaUrl = inputData.getString(KEY_MEDIA_URL) ?: return@withContext Result.failure()
        val fileName = inputData.getString(KEY_FILE_NAME) ?: "media_${System.currentTimeMillis()}"
        val referer = inputData.getString(KEY_REFERER)
        val itemId = inputData.getString(KEY_ITEM_ID) ?: "item_${System.currentTimeMillis()}"
        val title = inputData.getString(KEY_TITLE) ?: fileName
        val isVideo = inputData.getBoolean(KEY_IS_VIDEO, false)
        val isAudio = inputData.getBoolean(KEY_IS_AUDIO, false)
        val isStream = inputData.getBoolean(KEY_IS_STREAM, false)
        val format = inputData.getString(KEY_FORMAT) ?: ""
        val mediaKind = MediaKind.fromStorage(inputData.getString(KEY_MEDIA_KIND),
            MediaKind.infer(mediaUrl, null, isVideo, isAudio, isStream))
        val deliveryProtocol = DeliveryProtocol.fromStorage(inputData.getString(KEY_DELIVERY_PROTOCOL),
            DeliveryProtocol.infer(mediaUrl, null, isStream))
        val liveStatus = LiveStatus.fromStorage(inputData.getString(KEY_LIVE_STATUS))
        val thumbnailUrl = inputData.getString(KEY_THUMBNAIL_URL)?.takeIf { it.isNotBlank() }
        val durationMillis = inputData.getLong(KEY_DURATION_MILLIS, -1L).takeIf { it > 0L }
        val stackId = inputData.getString(KEY_STACK_ID) ?: "stack_${System.currentTimeMillis()}"
        val stackTitle = inputData.getString(KEY_STACK_TITLE) ?: "Discovered Media"
        val sourceDomain = inputData.getString(KEY_SOURCE_DOMAIN) ?: ""
        val sourceUrl = inputData.getString(KEY_SOURCE_URL) ?: mediaUrl
        val sourceEngine = inputData.getString(KEY_SOURCE_ENGINE) ?: ""
        val headersJson = inputData.getString(KEY_HEADERS_JSON)

        val downloadHeaders: Map<String, String> = runCatching {
            if (!headersJson.isNullOrBlank()) {
                val obj = JSONObject(headersJson)
                val map = mutableMapOf<String, String>()
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    map[k] = obj.getString(k)
                }
                map
            } else emptyMap()
        }.getOrDefault(emptyMap())

        val cookieString = if (mediaUrl.startsWith("file:", ignoreCase = true)) {
            null
        } else {
            // Prefer the cookie captured from the actual browser request. The shared
            // jar can contain older cookies for the same CDN host and must not override the
            // authenticated session that produced this signed HLS manifest.
            downloadHeaders["Cookie"]?.takeIf { it.isNotBlank() }
                ?: OkHttpDownloader.sharedCookieJar.getCookieString(mediaUrl).takeIf { it.isNotBlank() }
        }
        val resolvedSubfolder = com.amresalehin.emregallery.data.preferences.DownloaderPreferencesManager.resolveSubfolderName(
            context = applicationContext,
            sourceDomain = sourceDomain,
            stackTitle = stackTitle
        )

        try {
            setForeground(getForegroundInfo())
        } catch (e: Exception) {
            Log.w(TAG, "Could not set silent foreground service notification: ${e.message}")
        }

        setProgress(workDataOf(KEY_PROGRESS to 0.05f, KEY_STATUS to "Initializing download for $title..."))

        fun reportLiveProgress(bytesRead: Long, totalBytes: Long, speedBytesPerSec: Long) {
            val pct = if (totalBytes > 0) (bytesRead.toFloat() / totalBytes.toFloat()).coerceIn(0.05f, 0.99f) else 0.5f
            DownloadActivityManager.updateProgress(itemId, pct, bytesRead, totalBytes, speedBytesPerSec)
            setProgressAsync(
                workDataOf(
                    KEY_PROGRESS to pct,
                    KEY_BYTES_READ to bytesRead,
                    KEY_TOTAL_BYTES to totalBytes,
                    KEY_STATUS to "Downloading $title (${bytesRead / 1024} KB)"
                )
            )
        }

        try {
            setProgress(workDataOf(KEY_PROGRESS to 0.1f, KEY_STATUS to "Downloading via yt-dlp / gallery-dl: $title..."))
            val downloadResult = GalleryDlEngine.downloadMediaDetailed(
                context = applicationContext,
                mediaUrl = mediaUrl,
                fileName = fileName,
                referer = referer ?: sourceUrl,
                downloadId = itemId,
                headers = downloadHeaders,
                cookies = cookieString,
                subfolder = resolvedSubfolder,
                sourceEngine = sourceEngine,
                isVideo = isVideo,
                isAudio = isAudio,
                isStream = isStream,
                onProgress = { bytesRead, totalBytes, speed ->
                    reportLiveProgress(bytesRead, totalBytes, speed)
                }
            )
            val downloadedFile: File? = downloadResult.file
            val errorDiagnostic: String? = downloadResult.errorMessage

            if (isStopped) {
                Log.d(TAG, "MediaDownloadWorker was stopped for $mediaUrl")
                return@withContext Result.failure()
            }

            if (downloadResult.isSuccessful && downloadedFile != null && downloadedFile.exists() && downloadedFile.length() > 0L) {
                setProgress(workDataOf(KEY_PROGRESS to 1.0f, KEY_STATUS to "Saved successfully"))

                // Derive a local still frame and authoritative duration from the completed
                // file. This runs on the worker's IO dispatcher, not on a scrolling/UI path.
                val extractedPreview = if (mediaKind == MediaKind.VIDEO) {
                    VideoPreviewExtractor.extract(
                        context = applicationContext,
                        videoFile = downloadedFile,
                        itemId = itemId,
                        fallbackDurationMillis = durationMillis,
                        fallbackThumbnailUrl = thumbnailUrl,
                        requestHeaders = downloadHeaders
                    )
                } else {
                    ExtractedVideoPreview(null, durationMillis)
                }
                val finalDurationMillis = extractedPreview.durationMillis ?: durationMillis
                val finalThumbnailUri = extractedPreview.thumbnailPath
                    ?: thumbnailUrl?.takeUnless { MediaClassifier.isStreamManifestUrl(it) }

                val inboxItem = MediaInboxItem(
                    id = itemId,
                    title = title,
                    localUri = downloadedFile.absolutePath,
                    sourceUrl = mediaUrl,
                    thumbnailUri = finalThumbnailUri,
                    durationMillis = finalDurationMillis,
                    isVideo = isVideo,
                    isAudio = isAudio,
                    isStream = isStream,
                    format = format,
                    mediaKind = mediaKind,
                    deliveryProtocol = deliveryProtocol,
                    liveStatus = liveStatus,
                    sizeBytes = downloadedFile.length(),
                    dateAddedMillis = System.currentTimeMillis()
                )

                MediaInboxRepository.getInstance(applicationContext).addItemToStack(
                    stackId = stackId,
                    item = inboxItem,
                    stackTitle = stackTitle,
                    sourceDomain = sourceDomain,
                    sourceUrl = sourceUrl
                )

                DownloadActivityManager.markFinished(
                    itemId = itemId,
                    localUri = downloadedFile.absolutePath,
                    sizeBytes = downloadedFile.length(),
                    thumbnailUrl = finalThumbnailUri,
                    durationMillis = finalDurationMillis
                )

                Result.success(
                    workDataOf(
                        KEY_LOCAL_URI to downloadedFile.absolutePath,
                        KEY_SIZE_BYTES to downloadedFile.length(),
                        KEY_ITEM_ID to itemId
                    )
                )
            } else {
                val finalError = errorDiagnostic ?: "Download failed for $mediaUrl"
                val statusCode = downloadResult.statusCode
                val retryAfter = downloadResult.retryAfterSeconds

                val currentItem = DownloadActivityManager.activities.value.firstOrNull { it.id == itemId }
                val isPausedOrCancelled = isStopped ||
                    currentItem?.status == DownloadActivityStatus.PAUSED ||
                    currentItem?.errorMessage == "Cancelled by user"

                if (!isPausedOrCancelled) {
                    DownloadActivityManager.handleDownloadFailure(
                        context = applicationContext,
                        itemId = itemId,
                        statusCode = statusCode,
                        errorMessage = finalError,
                        retryAfterSeconds = retryAfter
                    )
                }
                Result.failure(workDataOf(KEY_ERROR to finalError))
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Log.e(TAG, "Error in MediaDownloadWorker for $mediaUrl", e)
            val err = e.message ?: "Unknown error"
            val currentItem = DownloadActivityManager.activities.value.firstOrNull { it.id == itemId }
            val isPausedOrCancelled = isStopped ||
                currentItem?.status == DownloadActivityStatus.PAUSED ||
                currentItem?.errorMessage == "Cancelled by user"

            if (!isPausedOrCancelled) {
                DownloadActivityManager.handleDownloadFailure(
                    context = applicationContext,
                    itemId = itemId,
                    statusCode = -1,
                    errorMessage = err,
                    retryAfterSeconds = null
                )
            }
            Result.failure(workDataOf(KEY_ERROR to err))
        } finally {
            DownloadQueueManager.markDownloadCompleted(itemId)
        }
    }

    companion object {
        const val TAG = "MediaDownloadWorker"
        const val WORK_TAG_DOWNLOAD = "media_download"

        const val KEY_MEDIA_URL = "media_url"
        const val KEY_FILE_NAME = "file_name"
        const val KEY_REFERER = "referer"
        const val KEY_ITEM_ID = "item_id"
        const val KEY_TITLE = "title"
        const val KEY_IS_VIDEO = "is_video"
        const val KEY_IS_AUDIO = "is_audio"
        const val KEY_IS_STREAM = "is_stream"
        const val KEY_FORMAT = "format"
        const val KEY_MEDIA_KIND = "media_kind"
        const val KEY_DELIVERY_PROTOCOL = "delivery_protocol"
        const val KEY_LIVE_STATUS = "live_status"
        const val KEY_THUMBNAIL_URL = "thumbnail_url"
        const val KEY_DURATION_MILLIS = "duration_millis"
        const val KEY_STACK_ID = "stack_id"
        const val KEY_STACK_TITLE = "stack_title"
        const val KEY_SOURCE_DOMAIN = "source_domain"
        const val KEY_SOURCE_URL = "source_url"
        const val KEY_SOURCE_ENGINE = "source_engine"
        const val KEY_HEADERS_JSON = "headers_json"

        const val KEY_PROGRESS = "progress"
        const val KEY_BYTES_READ = "bytes_read"
        const val KEY_TOTAL_BYTES = "total_bytes"
        const val KEY_STATUS = "status"
        const val KEY_LOCAL_URI = "local_uri"
        const val KEY_SIZE_BYTES = "size_bytes"
        const val KEY_ERROR = "error"

        const val SILENT_CHANNEL_ID = "media_download_silent_channel"
        const val NOTIFICATION_ID = 4001
    }
}
