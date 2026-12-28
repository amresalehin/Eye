package com.amresalehin.emregallery.intelligence.indexing.service

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import com.amresalehin.emregallery.AppNotifications
import com.amresalehin.emregallery.IndexingForegroundService
import com.amresalehin.emregallery.IndexingTaskSnapshot
import com.amresalehin.emregallery.R

/**
 * Builds and throttles single-task and multi-task aggregate foreground notifications
 * for [IndexingForegroundService].
 */
internal class IndexingNotificationController(
    private val context: Context,
    private val isTaskJobActive: (String) -> Boolean,
    private val hasAnyActiveJob: () -> Boolean,
    private val isTaskPaused: (String) -> Boolean,
    private val isServiceDestroyed: () -> Boolean,
    private val nowElapsedMs: () -> Long = { SystemClock.elapsedRealtime() }
) {
    private val lock = Any()
    private var lastProgressNotificationMs = 0L

    fun buildAggregateNotificationOrNull(): Notification? {
        val active = IndexingStateStore.taskStates.value.values.filter { snap ->
            snap.running && isTaskJobActive(snap.task)
        }
        if (active.isEmpty()) return null
        val allPaused = active.all { it.paused }
        val title = when {
            active.size == 1 && allPaused -> "${taskDisplayName(active.first().task)} paused"
            active.size == 1 -> taskDisplayName(active.first().task)
            allPaused -> "Indexing paused (${active.size})"
            else -> "Indexing (${active.size})"
        }
        val summary = if (active.size == 1) {
            formatTaskSnapshotStatus(active.first())
        } else {
            active.joinToString(" · ") { snap ->
                "${taskDisplayName(snap.task)} ${formatTaskSnapshotStatus(snap)}"
            }
        }
        val expandedText = if (active.size > 1) {
            active.joinToString("\n") { snap ->
                "${taskDisplayName(snap.task)} · ${formatTaskSnapshotStatus(snap)}"
            }
        } else {
            null
        }
        val determinateTasks = active.filter { it.total > 0 }
        val (progressValue, maxValue) = if (determinateTasks.isEmpty()) {
            0 to 0
        } else if (active.size == 1) {
            determinateTasks.first().processed.coerceAtLeast(0) to determinateTasks.first().total
        } else {
            val avgNormalized = determinateTasks
                .map { (it.processed.toDouble() / it.total.toDouble()).coerceIn(0.0, 1.0) }
                .average()
            (avgNormalized * 1000.0).toInt().coerceIn(0, 1000) to 1000
        }
        return buildNotification(
            title = title,
            message = summary,
            progress = progressValue,
            max = maxValue,
            paused = allPaused,
            bigText = expandedText
        )
    }

    fun refreshAggregateNotification(force: Boolean = false) {
        if (isServiceDestroyed()) return
        val notification = synchronized(lock) {
            if (isServiceDestroyed() || !hasAnyActiveJob()) return
            val now = nowElapsedMs()
            if (!force && now - lastProgressNotificationMs < NOTIFICATION_THROTTLE_MS) return
            val built = buildAggregateNotificationOrNull() ?: return
            lastProgressNotificationMs = now
            built
        }
        AppNotifications.safeNotify(context, AppNotifications.INDEXING_NOTIFICATION_ID, notification)
    }

    fun postProgress(
        taskKey: String,
        title: String,
        message: String,
        progress: Int,
        max: Int,
        force: Boolean = false
    ) {
        if (isServiceDestroyed()) return
        if (!isTaskJobActive(taskKey)) return
        if (isTaskPaused(taskKey)) {
            refreshAggregateNotification(force = false)
            return
        }
        val activeCount = IndexingStateStore.taskStates.value.values.count { snap ->
            snap.running && isTaskJobActive(snap.task)
        }
        if (activeCount == 0) return
        if (activeCount > 1) {
            refreshAggregateNotification(force = force)
            return
        }
        val notification = synchronized(lock) {
            if (isServiceDestroyed() || !isTaskJobActive(taskKey)) return
            val now = nowElapsedMs()
            val isCompleted = max > 0 && progress >= max
            if (!force && !isCompleted && now - lastProgressNotificationMs < NOTIFICATION_THROTTLE_MS) return
            lastProgressNotificationMs = now
            buildNotification(title, message, progress, max, paused = false)
        }
        AppNotifications.safeNotify(context, AppNotifications.INDEXING_NOTIFICATION_ID, notification)
    }

    fun buildNotification(
        title: String,
        message: String,
        progress: Int,
        max: Int,
        paused: Boolean = false,
        bigText: String? = null
    ): Notification {
        val openIntent = AppNotifications.createOpenIndexingStatusPendingIntent(context)
        val toggleAction = if (paused) {
            NotificationCompat.Action.Builder(
                R.drawable.ic_pip_play,
                "Resume",
                createServiceActionPendingIntent(IndexingForegroundService.ACTION_RESUME, REQ_CODE_RESUME)
            ).build()
        } else {
            NotificationCompat.Action.Builder(
                R.drawable.ic_pip_pause,
                "Pause",
                createServiceActionPendingIntent(IndexingForegroundService.ACTION_PAUSE, REQ_CODE_PAUSE)
            ).build()
        }
        val cancelAction = NotificationCompat.Action.Builder(
            R.drawable.ic_notif_cancel,
            "Cancel",
            createServiceActionPendingIntent(IndexingForegroundService.ACTION_CANCEL, REQ_CODE_CANCEL)
        ).build()

        val b = NotificationCompat.Builder(context, AppNotifications.CHANNEL_INDEXING)
            .setSmallIcon(R.drawable.ic_app_logo)
            .setColor(AppNotifications.BRAND_ACCENT_COLOR)
            .setContentTitle(title)
            .setContentText(message)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openIntent)
            .addAction(toggleAction)
            .addAction(cancelAction)
            .setShowWhen(false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)

        if (!bigText.isNullOrBlank()) {
            b.setStyle(NotificationCompat.BigTextStyle().bigText(bigText))
        }

        if (progress >= 0 && max > 0) {
            val clamped = progress.coerceIn(0, max)
            val pct = ((clamped.toLong() * 100L) / max.toLong()).toInt().coerceIn(0, 100)
            b.setProgress(max, clamped, false)
            b.setSubText(if (paused) "Paused · $pct%" else "$pct%")
        } else if (paused) {
            b.setProgress(0, 0, false)
            b.setSubText("Paused")
        } else {
            b.setProgress(0, 0, true)
        }
        return b.build()
    }

    private fun createServiceActionPendingIntent(action: String, requestCode: Int): PendingIntent {
        val actionIntent = Intent(context, IndexingForegroundService::class.java).setAction(action)
        return PendingIntent.getService(
            context,
            requestCode,
            actionIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    companion object {
        private const val NOTIFICATION_THROTTLE_MS = 450L
        private const val REQ_CODE_PAUSE = 4111
        private const val REQ_CODE_RESUME = 4112
        private const val REQ_CODE_CANCEL = 4113

        fun taskDisplayName(task: String): String = when (task) {
            IndexingForegroundService.TASK_OCR -> "OCR"
            IndexingForegroundService.TASK_FACE -> "Faces"
            IndexingForegroundService.TASK_LOCATION -> "Map"
            IndexingForegroundService.TASK_MODEL -> "Face Model"
            IndexingForegroundService.TASK_AI -> "AI Vision"
            IndexingForegroundService.TASK_SEMANTIC -> "Semantic"
            IndexingForegroundService.TASK_SEMANTIC_MODEL -> "CLIP Model"
            IndexingForegroundService.TASK_KNOWLEDGE -> "Knowledge"
            IndexingForegroundService.TASK_SPEECH -> "Speech"
            IndexingForegroundService.TASK_VISUAL_GRAPH -> "Graph"
            IndexingForegroundService.TASK_BOOKMARKS -> "Bookmarks"
            else -> "Indexing"
        }

        fun formatTaskSnapshotStatus(snap: IndexingTaskSnapshot): String {
            if (snap.paused) return "Paused"
            if (snap.task == IndexingForegroundService.TASK_MODEL ||
                snap.task == IndexingForegroundService.TASK_SEMANTIC_MODEL
            ) {
                return when {
                    snap.bytesTotal > 0L ->
                        "${AppNotifications.formatCompactBytes(snap.bytes)} / ${AppNotifications.formatCompactBytes(snap.bytesTotal)}"
                    snap.stage.isNotBlank() && snap.stage != "downloading" ->
                        snap.stage.replaceFirstChar { it.uppercase() }
                    else -> "Downloading…"
                }
            }
            return if (snap.total > 0) {
                "${snap.processed} / ${snap.total}"
            } else if (snap.stage.isNotBlank() && snap.stage != "downloading") {
                snap.stage
            } else {
                "Running"
            }
        }
    }
}
