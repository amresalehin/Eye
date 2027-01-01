package com.amresalehin.emre

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.amresalehin.emre.browser.downloader.DownloadNotificationActionReceiver
import java.util.Locale
import com.amresalehin.emre.ai.indexing.service.*

/**
 * Centralized notification channels, disjoint notification IDs, monochrome brand styling,
 * deep-link PendingIntents, and permission/channel-safe notification dispatchers.
 */
object AppNotifications {
    private const val TAG = "AppNotifications"

    // Strictly monochrome neutral ink matching EmreTheme (Theme.kt)
    const val BRAND_ACCENT_COLOR = 0xFF202020.toInt()

    // Notification channels
    const val CHANNEL_INDEXING = "media_indexing"
    const val CHANNEL_DOWNLOADS = "media_download_silent_channel"
    const val CHANNEL_SYSTEM_TASKS = "media_system_tasks"

    // Disjoint notification IDs and ranges to prevent collisions across all app tasks.
    const val INDEXING_NOTIFICATION_ID = 4107
    const val BACKUP_NOTIFICATION_ID = 4201
    const val VAULT_NOTIFICATION_ID = 4202
    const val AI_LOCATION_NOTIFICATION_ID = 4203
    const val DOWNLOAD_NOTIFICATION_ID_BASE = 10_000
    const val DOWNLOAD_NOTIFICATION_ID_RANGE = 50_000
    const val MODEL_DOWNLOAD_NOTIFICATION_ID_BASE = 60_000
    const val MODEL_DOWNLOAD_NOTIFICATION_ID_RANGE = 10_000

    // Notification tap deep-link contract
    const val ACTION_OPEN_NOTIFICATION_TARGET = "com.amresalehin.emre.action.OPEN_NOTIFICATION_TARGET"
    const val EXTRA_NOTIFICATION_TARGET = "com.amresalehin.emre.extra.NOTIFICATION_TARGET"
    const val TARGET_INDEXING_STATUS = "indexing_status"
    const val TARGET_DOWNLOAD_ACTIVITY = "download_activity"
    const val TARGET_BACKUP_RESTORE = "backup_restore"
    const val TARGET_OCR_SETTINGS = "ocr_settings"
    const val TARGET_LOCKED_FOLDER = "locked_folder"

    // Notification action controls
    const val ACTION_DOWNLOAD_PAUSE = "com.amresalehin.emre.action.DOWNLOAD_PAUSE"
    const val ACTION_DOWNLOAD_RESUME = "com.amresalehin.emre.action.DOWNLOAD_RESUME"
    const val ACTION_DOWNLOAD_CANCEL = "com.amresalehin.emre.action.DOWNLOAD_CANCEL"
    const val ACTION_BACKUP_CANCEL = "com.amresalehin.emre.action.BACKUP_CANCEL"
    const val ACTION_AI_LOCATION_CANCEL = "com.amresalehin.emre.action.AI_LOCATION_CANCEL"
    const val EXTRA_DOWNLOAD_ITEM_ID = "com.amresalehin.emre.extra.DOWNLOAD_ITEM_ID"

    private const val REQ_CODE_OPEN_INDEXING = 7101
    private const val REQ_CODE_OPEN_DOWNLOADS = 7102
    private const val REQ_CODE_OPEN_BACKUP = 7103
    private const val REQ_CODE_OPEN_OCR_SETTINGS = 7104
    private const val REQ_CODE_OPEN_VAULT = 7105
    private const val REQ_CODE_BACKUP_CANCEL = 7201
    private const val REQ_CODE_AI_LOCATION_CANCEL = 7202

    fun downloadNotificationId(key: String): Int {
        return DOWNLOAD_NOTIFICATION_ID_BASE + ((key.hashCode() and 0x7fffffff) % DOWNLOAD_NOTIFICATION_ID_RANGE)
    }

    fun modelDownloadNotificationId(key: String): Int {
        return MODEL_DOWNLOAD_NOTIFICATION_ID_BASE + ((key.hashCode() and 0x7fffffff) % MODEL_DOWNLOAD_NOTIFICATION_ID_RANGE)
    }

    fun trimTitle(raw: String, maxLen: Int = 40): String {
        val clean = raw.trim().replace(Regex("\\s+"), " ")
        if (clean.length <= maxLen) return clean
        return clean.take(maxLen - 1).trimEnd() + "…"
    }

    fun formatCompactBytes(bytes: Long): String = when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
        bytes < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
        else -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
    }

    fun formatDownloadDetail(bytesRead: Long, totalBytes: Long, speedBytesPerSec: Long = 0L): String {
        val sizePart = when {
            totalBytes > 0L -> "${formatCompactBytes(bytesRead)} / ${formatCompactBytes(totalBytes)}"
            bytesRead > 0L -> formatCompactBytes(bytesRead)
            else -> ""
        }
        val speedPart = if (speedBytesPerSec > 0L) "${formatCompactBytes(speedBytesPerSec)}/s" else ""
        return listOf(sizePart, speedPart).filter { it.isNotEmpty() }.joinToString(" · ")
            .ifEmpty { "Starting…" }
    }

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val appCtx = context.applicationContext
        val manager = appCtx.getSystemService(NotificationManager::class.java) ?: return

        val indexingChannel = NotificationChannel(
            CHANNEL_INDEXING,
            "Media indexing",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Live progress and controls for on-device indexing"
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
        }

        val downloadsChannel = NotificationChannel(
            CHANNEL_DOWNLOADS,
            "Media & model downloads",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Live progress, controls, and status for media and AI model downloads"
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
        }

        val systemTasksChannel = NotificationChannel(
            CHANNEL_SYSTEM_TASKS,
            "Backup & storage",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Progress and status for backups, restores, and storage operations"
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
        }

        runCatching {
            manager.createNotificationChannel(indexingChannel)
            manager.createNotificationChannel(downloadsChannel)
            manager.createNotificationChannel(systemTasksChannel)
        }.onFailure { err ->
            Log.w(TAG, "Failed to register notification channels: ${err.message}")
        }
    }

    fun canPostNotifications(context: Context): Boolean {
        val appCtx = context.applicationContext
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(appCtx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                return false
            }
        }
        return runCatching { NotificationManagerCompat.from(appCtx).areNotificationsEnabled() }.getOrDefault(true)
    }

    fun isChannelEnabled(context: Context, channelId: String): Boolean {
        if (!canPostNotifications(context)) return false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return true
        val manager = context.applicationContext.getSystemService(NotificationManager::class.java) ?: return true
        val channel = manager.getNotificationChannel(channelId) ?: return true
        return channel.importance != NotificationManager.IMPORTANCE_NONE
    }

    fun safeNotify(context: Context, notificationId: Int, notification: Notification): Boolean {
        val appCtx = context.applicationContext
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(appCtx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return runCatching {
            val manager = appCtx.getSystemService(NotificationManager::class.java) ?: return false
            manager.notify(notificationId, notification)
            true
        }.onFailure { err ->
            Log.w(TAG, "Unable to post notification $notificationId: ${err.message}")
        }.getOrDefault(false)
    }

    fun safeCancel(context: Context, notificationId: Int) {
        runCatching {
            context.applicationContext
                .getSystemService(NotificationManager::class.java)
                ?.cancel(notificationId)
        }.onFailure { err ->
            Log.w(TAG, "Unable to cancel notification $notificationId: ${err.message}")
        }
    }

    fun createOpenTargetIntent(context: Context, target: String): Intent =
        Intent(context.applicationContext, MainActivity::class.java).apply {
            action = ACTION_OPEN_NOTIFICATION_TARGET
            putExtra(EXTRA_NOTIFICATION_TARGET, target)
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
        }

    fun createOpenIndexingStatusPendingIntent(context: Context): PendingIntent =
        PendingIntent.getActivity(
            context.applicationContext,
            REQ_CODE_OPEN_INDEXING,
            createOpenTargetIntent(context, TARGET_INDEXING_STATUS),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    fun createOpenDownloadActivityPendingIntent(context: Context): PendingIntent =
        PendingIntent.getActivity(
            context.applicationContext,
            REQ_CODE_OPEN_DOWNLOADS,
            createOpenTargetIntent(context, TARGET_DOWNLOAD_ACTIVITY),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    fun createOpenBackupRestorePendingIntent(context: Context): PendingIntent =
        PendingIntent.getActivity(
            context.applicationContext,
            REQ_CODE_OPEN_BACKUP,
            createOpenTargetIntent(context, TARGET_BACKUP_RESTORE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    fun createOpenOcrSettingsPendingIntent(context: Context): PendingIntent =
        PendingIntent.getActivity(
            context.applicationContext,
            REQ_CODE_OPEN_OCR_SETTINGS,
            createOpenTargetIntent(context, TARGET_OCR_SETTINGS),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    fun createOpenLockedFolderPendingIntent(context: Context): PendingIntent =
        PendingIntent.getActivity(
            context.applicationContext,
            REQ_CODE_OPEN_VAULT,
            createOpenTargetIntent(context, TARGET_LOCKED_FOLDER),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    fun createBackupCancelPendingIntent(context: Context): PendingIntent {
        val appCtx = context.applicationContext
        val intent = Intent(appCtx, DownloadNotificationActionReceiver::class.java).apply {
            action = ACTION_BACKUP_CANCEL
        }
        return PendingIntent.getBroadcast(
            appCtx,
            REQ_CODE_BACKUP_CANCEL,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun createAiLocationCancelPendingIntent(context: Context): PendingIntent {
        val appCtx = context.applicationContext
        val intent = Intent(appCtx, DownloadNotificationActionReceiver::class.java).apply {
            action = ACTION_AI_LOCATION_CANCEL
        }
        return PendingIntent.getBroadcast(
            appCtx,
            REQ_CODE_AI_LOCATION_CANCEL,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun createDownloadActionPendingIntent(
        context: Context,
        action: String,
        itemId: String
    ): PendingIntent {
        val appCtx = context.applicationContext
        val intent = Intent(appCtx, DownloadNotificationActionReceiver::class.java).apply {
            this.action = action
            putExtra(EXTRA_DOWNLOAD_ITEM_ID, itemId)
        }
        val actionOffset = when (action) {
            ACTION_DOWNLOAD_PAUSE -> 1
            ACTION_DOWNLOAD_RESUME -> 2
            ACTION_DOWNLOAD_CANCEL -> 3
            else -> 0
        }
        val requestCode = ((itemId.hashCode() and 0x0fffffff) * 4) + actionOffset
        return PendingIntent.getBroadcast(
            appCtx,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun baseMonochromeBuilder(
        context: Context,
        channelId: String,
        title: String,
        detailText: String,
        contentIntent: PendingIntent
    ): NotificationCompat.Builder {
        val appCtx = context.applicationContext
        ensureChannels(appCtx)
        return NotificationCompat.Builder(appCtx, channelId)
            .setSmallIcon(R.drawable.ic_app_logo)
            .setColor(BRAND_ACCENT_COLOR)
            .setContentTitle(trimTitle(title))
            .setContentText(detailText)
            .setContentIntent(contentIntent)
            .setShowWhen(false)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
    }

    fun buildDownloadNotification(
        context: Context,
        itemId: String,
        title: String,
        progressPercent: Int,
        detailText: String,
        paused: Boolean
    ): Notification {
        val appCtx = context.applicationContext
        val toggleAction = if (paused) {
            NotificationCompat.Action.Builder(
                R.drawable.ic_pip_play,
                "Resume",
                createDownloadActionPendingIntent(appCtx, ACTION_DOWNLOAD_RESUME, itemId)
            ).build()
        } else {
            NotificationCompat.Action.Builder(
                R.drawable.ic_pip_pause,
                "Pause",
                createDownloadActionPendingIntent(appCtx, ACTION_DOWNLOAD_PAUSE, itemId)
            ).build()
        }
        val cancelAction = NotificationCompat.Action.Builder(
            R.drawable.ic_notif_cancel,
            "Cancel",
            createDownloadActionPendingIntent(appCtx, ACTION_DOWNLOAD_CANCEL, itemId)
        ).build()

        val builder = baseMonochromeBuilder(
            context = appCtx,
            channelId = CHANNEL_DOWNLOADS,
            title = title.ifBlank { "Download" },
            detailText = detailText,
            contentIntent = createOpenDownloadActivityPendingIntent(appCtx)
        )
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(toggleAction)
            .addAction(cancelAction)
            .setOngoing(!paused)
            .setAutoCancel(false)

        if (progressPercent in 0..100) {
            builder.setProgress(100, progressPercent, false)
            builder.setSubText(if (paused) "Paused · $progressPercent%" else "$progressPercent%")
        } else if (paused) {
            builder.setProgress(0, 0, false)
            builder.setSubText("Paused")
        } else {
            builder.setProgress(0, 0, true)
        }
        return builder.build()
    }

    fun showPausedDownloadNotification(
        context: Context,
        itemId: String,
        title: String,
        bytesRead: Long,
        totalBytes: Long
    ) {
        val pct = if (totalBytes > 0L) ((bytesRead * 100L) / totalBytes).toInt().coerceIn(0, 100) else -1
        val detail = if (bytesRead > 0L || totalBytes > 0L) {
            formatDownloadDetail(bytesRead, totalBytes, 0L)
        } else {
            "Paused"
        }
        val notification = buildDownloadNotification(
            context = context,
            itemId = itemId,
            title = title,
            progressPercent = pct,
            detailText = detail,
            paused = true
        )
        safeNotify(context, downloadNotificationId(itemId), notification)
    }

    fun showDownloadCompletedNotification(
        context: Context,
        itemId: String,
        title: String,
        sizeBytes: Long
    ) {
        val detail = if (sizeBytes > 0L) "Saved · ${formatCompactBytes(sizeBytes)}" else "Saved"
        showTaskResultNotification(
            context = context,
            channelId = CHANNEL_DOWNLOADS,
            notificationId = downloadNotificationId(itemId),
            title = title.ifBlank { "Download" },
            detailText = detail,
            contentIntent = createOpenDownloadActivityPendingIntent(context)
        )
    }

    fun showDownloadFailedNotification(
        context: Context,
        itemId: String,
        title: String
    ) {
        val retryAction = NotificationCompat.Action.Builder(
            R.drawable.ic_pip_play,
            "Retry",
            createDownloadActionPendingIntent(context, ACTION_DOWNLOAD_RESUME, itemId)
        ).build()
        showTaskResultNotification(
            context = context,
            channelId = CHANNEL_DOWNLOADS,
            notificationId = downloadNotificationId(itemId),
            title = title.ifBlank { "Download" },
            detailText = "Download failed",
            contentIntent = createOpenDownloadActivityPendingIntent(context),
            action = retryAction
        )
    }

    fun showTaskProgressNotification(
        context: Context,
        channelId: String,
        notificationId: Int,
        title: String,
        detailText: String,
        progressPercent: Int = -1,
        contentIntent: PendingIntent,
        cancelIntent: PendingIntent? = null
    ) {
        val builder = baseMonochromeBuilder(
            context = context,
            channelId = channelId,
            title = title,
            detailText = detailText,
            contentIntent = contentIntent
        )
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setOngoing(true)
            .setAutoCancel(false)

        if (cancelIntent != null) {
            builder.addAction(
                NotificationCompat.Action.Builder(
                    R.drawable.ic_notif_cancel,
                    "Cancel",
                    cancelIntent
                ).build()
            )
        }

        if (progressPercent in 0..100) {
            builder.setProgress(100, progressPercent, false)
            builder.setSubText("$progressPercent%")
        } else {
            builder.setProgress(0, 0, true)
        }
        safeNotify(context, notificationId, builder.build())
    }

    fun showTaskResultNotification(
        context: Context,
        channelId: String,
        notificationId: Int,
        title: String,
        detailText: String,
        contentIntent: PendingIntent,
        action: NotificationCompat.Action? = null
    ) {
        val builder = baseMonochromeBuilder(
            context = context,
            channelId = channelId,
            title = title,
            detailText = detailText,
            contentIntent = contentIntent
        )
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setOngoing(false)
            .setAutoCancel(true)

        if (action != null) {
            builder.addAction(action)
        }
        safeNotify(context, notificationId, builder.build())
    }
}

data class NotificationTargetOpenRequest(
    val requestId: Long,
    val target: String
)
