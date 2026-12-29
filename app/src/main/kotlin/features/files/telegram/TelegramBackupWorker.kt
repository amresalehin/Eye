package com.amresalehin.emre.files.telegram

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

class TelegramMediaBackupWorker(
    context: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(context, workerParams) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        try {
            runCatching { setForeground(createForegroundInfo(0, 0)) }

            val graph = TelegramDriveGraph.get(applicationContext)
            val repo = graph.driveRepository
            val db = graph.database
            val isFullPhone = inputData.getBoolean(EXTRA_FULL_PHONE_BACKUP, false)

            val folders = if (isFullPhone) {
                TelegramDriveFileUtils.defaultPhoneBackupFolders().map { it.second }.distinct()
            } else {
                repo.secureStore.getStringList(TelegramSecureStore.KEY_BACKUP_FOLDERS)
            }
            if (folders.isEmpty()) return@withContext Result.success()

            val lastBackupTime = if (isFullPhone) {
                0L
            } else {
                inputData.getLong(
                    TelegramSecureStore.KEY_LAST_BACKUP_TIME,
                    repo.secureStore.getLong(TelegramSecureStore.KEY_LAST_BACKUP_TIME, 0L)
                )
            }
            val candidates = scanNewFiles(lastBackupTime, folders)
            val pendingFiles = candidates.mapNotNull { file ->
                val hash = runCatching { TelegramDriveFileUtils.computeQuickFileHash(file) }.getOrNull()
                    ?: return@mapNotNull null
                if (db.isFileBackedUpSync(hash)) null else (file to hash)
            }
            if (pendingFiles.isEmpty()) return@withContext Result.success()

            val destChatId = repo.backupDestinationChatId.value.takeIf { it != 0L }
            val freeUpAfter = repo.freeUpSpaceAfterUpload.value
            val extRoot = runCatching { Environment.getExternalStorageDirectory() }.getOrNull()

            pendingFiles.forEachIndexed { index, (file, fileHash) ->
                val current = index + 1
                val total = pendingFiles.size
                setProgress(
                    workDataOf(
                        "progress" to (index.toFloat() / total.toFloat()),
                        "fileName" to file.name,
                        "current" to current,
                        "total" to total
                    )
                )
                runCatching { setForeground(createForegroundInfo(current, total)) }

                val virtualFolderId = if (destChatId == null || destChatId == repo.getSavedMessagesChatId()) {
                    val segments = buildList {
                        add("Phone Backup")
                        val relParent = if (extRoot != null) {
                            file.parentFile?.relativeToOrNull(extRoot)?.path
                        } else {
                            file.parentFile?.name
                        }
                        relParent?.split('/', '\\')
                            ?.filter { it.isNotBlank() && it != "." }
                            ?.forEach { add(it) }
                    }
                    repo.ensureVirtualFolderPath(segments, rootParentId = "0")
                } else {
                    null
                }

                val uploaded = repo.uploadFileAndAwait(
                    filePath = file.absolutePath,
                    originalFileName = file.name,
                    chatId = destChatId,
                    virtualFolderId = virtualFolderId,
                    deleteSourceAfter = false
                )
                if (uploaded) {
                    db.markFileBackedUp(
                        fileHash = fileHash,
                        localPath = file.absolutePath,
                        fileName = file.name,
                        fileSize = file.length(),
                        chatId = destChatId ?: repo.getSavedMessagesChatId()
                    )
                    if (freeUpAfter) {
                        runCatching { file.delete() }
                    }
                }
            }

            repo.recordBackupCompleted(System.currentTimeMillis())
            Result.success()
        } catch (e: Exception) {
            Result.retry()
        }
    }

    private fun createForegroundInfo(current: Int, total: Int): ForegroundInfo {
        createNotificationChannel()
        val content = if (total > 0) {
            "Backing up file $current of $total"
        } else {
            "Scanning backup folders..."
        }
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setContentTitle("Emre Telegram Backup")
            .setContentText(content)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setOngoing(true)
            .setProgress(total, current, total == 0)
            .build()

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Telegram Drive Auto Backup",
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    private fun scanNewFiles(sinceTimestamp: Long, folders: List<String>): List<File> {
        val found = linkedMapOf<String, File>()

        @Suppress("DEPRECATION")
        val projection = arrayOf(MediaStore.MediaColumns.DATA)
        val selection = "${MediaStore.MediaColumns.DATE_MODIFIED} > ?"
        val selectionArgs = arrayOf((sinceTimestamp / 1000L).toString())
        val uris = listOf(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        )
        uris.forEach { uri ->
            runCatching {
                applicationContext.contentResolver.query(uri, projection, selection, selectionArgs, null)?.use { cursor ->
                    @Suppress("DEPRECATION")
                    val idx = cursor.getColumnIndex(MediaStore.MediaColumns.DATA)
                    if (idx >= 0) {
                        while (cursor.moveToNext()) {
                            val path = cursor.getString(idx) ?: continue
                            if (folders.any { path.startsWith(it) }) {
                                val file = File(path)
                                if (file.isFile) found[file.absolutePath] = file
                            }
                        }
                    }
                }
            }
        }

        folders.forEach { folderPath ->
            val root = File(folderPath)
            if (root.exists() && root.isDirectory) {
                scanRecursive(root, sinceTimestamp, found)
            }
        }

        return found.values.sortedBy { it.lastModified() }
    }

    private fun scanRecursive(dir: File, sinceTimestamp: Long, out: MutableMap<String, File>) {
        val children = dir.listFiles() ?: return
        for (child in children) {
            if (child.name.startsWith(".")) continue
            if (child.isDirectory) {
                scanRecursive(child, sinceTimestamp, out)
            } else if (child.isFile && (sinceTimestamp <= 0L || child.lastModified() > sinceTimestamp)) {
                out[child.absolutePath] = child
            }
        }
    }

    companion object {
        private const val NOTIFICATION_ID = 4102
        private const val CHANNEL_ID = "emre_telegram_backup"
        const val EXTRA_FULL_PHONE_BACKUP = "full_phone_backup"
    }
}

object TelegramBackupScheduler {
    private const val PERIODIC_WORK_NAME = "emre_telegram_media_backup"
    private const val MANUAL_WORK_NAME = "emre_telegram_manual_backup"
    private const val FULL_PHONE_WORK_NAME = "emre_telegram_full_phone_backup"

    fun schedulePeriodicBackup(context: Context, enabled: Boolean, wifiOnly: Boolean) {
        val wm = WorkManager.getInstance(context.applicationContext)
        if (!enabled) {
            wm.cancelUniqueWork(PERIODIC_WORK_NAME)
            return
        }
        val lastTime = TelegramDriveGraph.get(context).secureStore.getLong(
            TelegramSecureStore.KEY_LAST_BACKUP_TIME,
            0L
        )
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .setRequiresBatteryNotLow(true)
            .build()
        val request = PeriodicWorkRequestBuilder<TelegramMediaBackupWorker>(1, TimeUnit.HOURS)
            .setInputData(Data.Builder().putLong(TelegramSecureStore.KEY_LAST_BACKUP_TIME, lastTime).build())
            .setConstraints(constraints)
            .build()
        wm.enqueueUniquePeriodicWork(PERIODIC_WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    fun triggerOneTimeBackup(context: Context, wifiOnly: Boolean) {
        val wm = WorkManager.getInstance(context.applicationContext)
        val lastTime = TelegramDriveGraph.get(context).secureStore.getLong(
            TelegramSecureStore.KEY_LAST_BACKUP_TIME,
            0L
        )
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .build()
        val request = OneTimeWorkRequestBuilder<TelegramMediaBackupWorker>()
            .setInputData(Data.Builder().putLong(TelegramSecureStore.KEY_LAST_BACKUP_TIME, lastTime).build())
            .setConstraints(constraints)
            .build()
        wm.enqueueUniqueWork(MANUAL_WORK_NAME, ExistingWorkPolicy.REPLACE, request)
    }

    fun triggerFullPhoneBackup(context: Context, wifiOnly: Boolean) {
        val wm = WorkManager.getInstance(context.applicationContext)
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .build()
        val request = OneTimeWorkRequestBuilder<TelegramMediaBackupWorker>()
            .setInputData(
                Data.Builder()
                    .putBoolean(TelegramMediaBackupWorker.EXTRA_FULL_PHONE_BACKUP, true)
                    .putLong(TelegramSecureStore.KEY_LAST_BACKUP_TIME, 0L)
                    .build()
            )
            .setConstraints(constraints)
            .build()
        wm.enqueueUniqueWork(FULL_PHONE_WORK_NAME, ExistingWorkPolicy.REPLACE, request)
    }
}
