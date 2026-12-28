package com.amresalehin.emregallery.files.explorer

import android.app.Notification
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
 * Foreground service (`dataSync`) that keeps large File Explorer copy, move, delete,
 * compression, and extraction jobs alive when backgrounded and displays live progress
 * with a Cancel action.
 */
class FileTransferService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super.onCreate()
        AppNotifications.ensureChannels(this)
        val initial = buildNotification(FileTransferManager.state.value)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                initial,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID, initial)
        }

        serviceScope.launch {
            FileTransferManager.state.collectLatest { queueState ->
                if (queueState.activeJob == null && queueState.queuedCount == 0) {
                    stopSelf()
                } else {
                    val notification = buildNotification(queueState)
                    val manager = getSystemService(android.app.NotificationManager::class.java)
                    manager?.notify(NOTIFICATION_ID, notification)
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL_TRANSFER) {
            FileTransferManager.cancelActiveJob()
            return START_NOT_STICKY
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun buildNotification(state: TransferQueueState): Notification {
        val job = state.activeJob
        val title = job?.label ?: "File transfer"
        val detail = when {
            state.pendingConflict != null -> "Waiting for conflict decision: ${state.pendingConflict.sourceName}"
            job == null -> "Finishing…"
            job.totalBytes > 0L -> buildString {
                if (job.currentItemName.isNotBlank()) {
                    append(AppNotifications.trimTitle(job.currentItemName, 28))
                    append(" · ")
                }
                append(AppNotifications.formatCompactBytes(job.bytesTransferred))
                append(" / ")
                append(AppNotifications.formatCompactBytes(job.totalBytes))
            }
            job.totalItems > 0 -> buildString {
                if (job.currentItemName.isNotBlank()) {
                    append(AppNotifications.trimTitle(job.currentItemName, 28))
                    append(" · ")
                }
                append("${job.completedItems}/${job.totalItems}")
            }
            else -> job.currentItemName.ifBlank { "Working…" }
        }

        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            7301,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val cancelIntent = Intent(this, FileTransferService::class.java).apply {
            action = ACTION_CANCEL_TRANSFER
        }
        val cancelPending = PendingIntent.getService(
            this,
            7302,
            cancelIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val indeterminate = job == null || (job.totalBytes <= 0L && job.totalItems <= 0)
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
        const val NOTIFICATION_ID = 4203
        const val ACTION_CANCEL_TRANSFER = "com.amresalehin.emregallery.action.CANCEL_FILE_TRANSFER"
    }
}
