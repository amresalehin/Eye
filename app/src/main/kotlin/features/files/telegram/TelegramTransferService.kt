package com.amresalehin.emre.files.telegram

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.amresalehin.emre.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Foreground notification service tracking active Telegram Drive uploads and downloads.
 * Properly cancels its coroutine scope in [onDestroy] and safely handles Android 14+ FGS types.
 */
class TelegramTransferService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val repo = TelegramDriveGraph.get(applicationContext).transferRepository
        when (intent?.action) {
            ACTION_CANCEL_TRANSFER -> {
                intent.getStringExtra(EXTRA_UNIQUE_ID)?.let { repo.cancelTransfer(it) }
            }
            ACTION_CANCEL_ALL -> repo.cancelAllActive()
        }
        return START_NOT_STICKY
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        val initial = buildNotification("Preparing transfer...", 0f, ongoing = true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, initial, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, initial)
        }

        val transferRepo = TelegramDriveGraph.get(applicationContext).transferRepository
        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        serviceScope.launch {
            delay(800L)
            transferRepo.transfers.collectLatest { all ->
                val active = all.values.filter { !TelegramTransferStatus.isTerminal(it.status) }
                val completedCount = all.values.count { it.status == TelegramTransferStatus.COMPLETED }

                if (active.isEmpty()) {
                    if (completedCount > 0) {
                        notificationManager.notify(
                            NOTIFICATION_ID,
                            buildNotification("All transfers completed", 1f, ongoing = false)
                        )
                    }
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                } else {
                    val totalBytes = active.sumOf { it.totalSize }
                    val doneBytes = active.sumOf { it.downloadedSize }
                    val progress = if (totalBytes > 0L) {
                        (doneBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                    } else {
                        active.map { it.progress }.average().toFloat().coerceIn(0f, 1f)
                    }
                    val pct = (progress * 100).toInt()

                    val notification = if (active.size == 1) {
                        val item = active.first()
                        val prefix = when {
                            item.status.startsWith(TelegramTransferStatus.SPLITTING) -> "Splitting"
                            item.status.startsWith(TelegramTransferStatus.MERGING) -> "Merging"
                            item.status.startsWith(TelegramTransferStatus.ENCRYPTING) -> "Encrypting"
                            item.isDownload -> "Downloading"
                            else -> "Uploading"
                        }
                        buildNotification(
                            content = "$prefix ${item.fileName} ($pct%)",
                            progress = progress,
                            ongoing = true,
                            uniqueId = item.remoteUniqueId
                        )
                    } else {
                        val downloads = active.count { it.isDownload }
                        val uploads = active.size - downloads
                        val summary = when {
                            downloads > 0 && uploads > 0 -> "Transferring ${active.size} files"
                            downloads > 0 -> "Downloading $downloads files"
                            else -> "Uploading $uploads files"
                        }
                        buildNotification(
                            content = "$summary ($pct%)",
                            progress = progress,
                            ongoing = true,
                            isMulti = true
                        )
                    }
                    notificationManager.notify(NOTIFICATION_ID, notification)
                }
            }
        }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun buildNotification(
        content: String,
        progress: Float,
        ongoing: Boolean,
        uniqueId: String? = null,
        isMulti: Boolean = false
    ): Notification {
        val launchIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Emre Telegram Drive")
            .setContentText(content)
            .setSmallIcon(
                if (ongoing) android.R.drawable.stat_sys_download else android.R.drawable.stat_sys_download_done
            )
            .setProgress(100, (progress * 100).toInt(), ongoing && progress <= 0f)
            .setOngoing(ongoing)
            .setAutoCancel(!ongoing)
            .setContentIntent(launchIntent)

        if (ongoing) {
            if (uniqueId != null) {
                val cancelIntent = Intent(this, TelegramTransferService::class.java).apply {
                    action = ACTION_CANCEL_TRANSFER
                    putExtra(EXTRA_UNIQUE_ID, uniqueId)
                }
                val pi = PendingIntent.getService(
                    this,
                    uniqueId.hashCode(),
                    cancelIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                builder.addAction(android.R.drawable.ic_menu_close_clear_cancel, "Cancel", pi)
            } else if (isMulti) {
                val cancelAll = Intent(this, TelegramTransferService::class.java).apply {
                    action = ACTION_CANCEL_ALL
                }
                val pi = PendingIntent.getService(
                    this,
                    1002,
                    cancelAll,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                builder.addAction(android.R.drawable.ic_menu_close_clear_cancel, "Cancel all", pi)
            }
        }
        return builder.build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Telegram Drive Transfers",
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    companion object {
        private const val NOTIFICATION_ID = 4101
        private const val CHANNEL_ID = "emre_telegram_transfers"
        const val ACTION_CANCEL_TRANSFER = "com.amresalehin.emre.telegram.ACTION_CANCEL_TRANSFER"
        const val ACTION_CANCEL_ALL = "com.amresalehin.emre.telegram.ACTION_CANCEL_ALL"
        const val EXTRA_UNIQUE_ID = "extra_unique_id"
    }
}
