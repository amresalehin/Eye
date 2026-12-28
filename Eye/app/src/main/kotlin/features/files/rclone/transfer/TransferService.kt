package com.amresalehin.emregallery.files.rclone

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.amresalehin.emregallery.AppNotifications
import com.amresalehin.emregallery.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Foreground service (`dataSync`) that keeps Rclone cloud transfers (`copy`, `sync`, `bisync`,
 * and downloads) alive in the background and renders live progress with a Cancel action.
 */
class RcloneTransferService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super.onCreate()
        AppNotifications.ensureChannels(this)
        val initial = buildNotification(RcloneTransferManager.state.value)
        val started = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    initial,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            } else {
                startForeground(NOTIFICATION_ID, initial)
            }
            true
        }.getOrDefault(false)
        if (!started) {
            stopSelf()
            return
        }

        serviceScope.launch {
            RcloneTransferManager.state.collectLatest { uiState ->
                if (uiState.activeTransfer == null) {
                    stopSelf()
                } else {
                    val notification = buildNotification(uiState)
                    val manager = getSystemService(NotificationManager::class.java)
                    manager?.notify(NOTIFICATION_ID, notification)
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL_RCLONE_TRANSFER) {
            RcloneTransferManager.cancelActiveJob(this)
        }
        if (RcloneTransferManager.state.value.activeTransfer == null) {
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun buildNotification(state: RcloneTransferUiState): Notification {
        val job = state.activeTransfer
        val title = job?.label ?: "Rclone transfer"
        val detail = when {
            job == null -> "Finishing…"
            job.totalBytes > 0L -> buildString {
                append(AppNotifications.formatCompactBytes(job.bytes))
                append(" / ")
                append(AppNotifications.formatCompactBytes(job.totalBytes))
                if (job.speedBytesPerSec > 1.0) {
                    append(" · ")
                    append(AppNotifications.formatCompactBytes(job.speedBytesPerSec.toLong()))
                    append("/s")
                }
            }
            job.totalTransfers > 0 -> "${job.transfers}/${job.totalTransfers} files"
            else -> "Transferring…"
        }

        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            7401,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val cancelIntent = Intent(this, RcloneTransferService::class.java).apply {
            action = ACTION_CANCEL_RCLONE_TRANSFER
        }
        val cancelPending = PendingIntent.getService(
            this,
            7402,
            cancelIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val indeterminate = job == null || (job.totalBytes <= 0L && job.totalTransfers <= 0)
        val pct = ((job?.fraction ?: 0f) * 100f).toInt().coerceIn(0, 100)

        return NotificationCompat.Builder(this, AppNotifications.CHANNEL_SYSTEM_TASKS)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setColor(AppNotifications.BRAND_ACCENT_COLOR)
            .setContentTitle(title)
            .setContentText(detail)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openPending)
            .setProgress(100, pct, indeterminate)
            .addAction(0, "Cancel", cancelPending)
            .build()
    }

    companion object {
        const val NOTIFICATION_ID = 4204
        const val ACTION_CANCEL_RCLONE_TRANSFER = "com.amresalehin.emregallery.action.CANCEL_RCLONE_TRANSFER"
    }
}
