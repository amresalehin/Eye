package com.amresalehin.emre.browser.downloader

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.amresalehin.emre.AppNotifications
import com.amresalehin.emre.backup.BackupRestoreUiController

/**
 * Handles interactive notification action controls (download Pause/Resume/Cancel and backup Cancel),
 * keeping WorkManager, DownloadActivityManager, BackupRestoreUiController, and notification state synchronized.
 */
class DownloadNotificationActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val appCtx = context.applicationContext

        if (action == AppNotifications.ACTION_BACKUP_CANCEL) {
            BackupRestoreUiController.cancelActiveOperation(appCtx)
            return
        }
        if (action == AppNotifications.ACTION_AI_LOCATION_CANCEL) {
            com.amresalehin.emre.gallery.map.AiLocationEstimationManager.cancelBatch(appCtx)
            return
        }

        val itemId = intent.getStringExtra(AppNotifications.EXTRA_DOWNLOAD_ITEM_ID)
            ?.takeIf { it.isNotBlank() }
            ?: return
        DownloadActivityManager.initialize(appCtx)

        when (action) {
            AppNotifications.ACTION_DOWNLOAD_PAUSE -> {
                DownloadActivityManager.pauseDownload(appCtx, itemId)
            }
            AppNotifications.ACTION_DOWNLOAD_RESUME -> {
                DownloadActivityManager.resumeDownload(appCtx, itemId)
            }
            AppNotifications.ACTION_DOWNLOAD_CANCEL -> {
                DownloadActivityManager.cancelDownload(appCtx, itemId)
            }
        }
    }
}
