package com.amresalehin.emre.widgets

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.amresalehin.emre.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class EmrePulseWidgetProvider : AppWidgetProvider() {

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_REFRESH_PULSE) {
            val appWidgetId = intent.getIntExtra(
                AppWidgetManager.EXTRA_APPWIDGET_ID,
                AppWidgetManager.INVALID_APPWIDGET_ID
            )
            val manager = AppWidgetManager.getInstance(context)
            val ids = if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                intArrayOf(appWidgetId)
            } else {
                EmreWidgetUpdater.getWidgetIds(context, EmrePulseWidgetProvider::class.java)
            }
            if (ids.isNotEmpty()) {
                refreshAsync(context, manager, ids)
            }
        }
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        if (appWidgetIds.isEmpty()) return
        refreshAsync(context, appWidgetManager, appWidgetIds)
    }

    private fun refreshAsync(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        val pendingResult = runCatching { goAsync() }.getOrNull()
        val appContext = context.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val snapshot = WidgetMediaDataSource.loadLibrarySnapshot(appContext)
                for (appWidgetId in appWidgetIds) {
                    appWidgetManager.updateAppWidget(
                        appWidgetId,
                        buildRemoteViews(appContext, appWidgetId, snapshot)
                    )
                }
            } finally {
                runCatching { pendingResult?.finish() }
            }
        }
    }

    companion object {
        const val ACTION_REFRESH_PULSE = "com.amresalehin.emre.widgets.ACTION_REFRESH_PULSE"

        internal fun buildRemoteViews(
            context: Context,
            appWidgetId: Int,
            snapshot: WidgetLibrarySnapshot
        ): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_library_pulse)
            val base = 30_000 + (appWidgetId and 0x0FFF) * 10

            views.setTextViewText(
                R.id.widget_pulse_photos_count,
                if (snapshot.hasPermission) WidgetMediaDataSource.formatCompactCount(snapshot.photoCount) else "–"
            )
            views.setTextViewText(
                R.id.widget_pulse_videos_count,
                if (snapshot.hasPermission) WidgetMediaDataSource.formatCompactCount(snapshot.videoCount) else "–"
            )
            views.setTextViewText(
                R.id.widget_pulse_favourites_count,
                WidgetMediaDataSource.formatCompactCount(snapshot.favouriteCount)
            )

            views.setOnClickPendingIntent(
                R.id.widget_pulse_metric_photos,
                WidgetIntent.createPendingIntent(context, base + 1, WidgetTarget.HOME)
            )
            views.setOnClickPendingIntent(
                R.id.widget_pulse_metric_videos,
                WidgetIntent.createPendingIntent(context, base + 2, WidgetTarget.VIDEOS)
            )
            views.setOnClickPendingIntent(
                R.id.widget_pulse_metric_favourites,
                WidgetIntent.createPendingIntent(context, base + 3, WidgetTarget.FAVOURITES)
            )
            views.setOnClickPendingIntent(
                R.id.widget_pulse_btn_ask,
                WidgetIntent.createPendingIntent(context, base + 4, WidgetTarget.ASK_EMRE)
            )
            views.setOnClickPendingIntent(
                R.id.widget_pulse_btn_search,
                WidgetIntent.createPendingIntent(context, base + 5, WidgetTarget.SEARCH)
            )
            views.setOnClickPendingIntent(
                R.id.widget_pulse_btn_indexing,
                WidgetIntent.createPendingIntent(context, base + 6, WidgetTarget.INDEXING_STATUS)
            )

            val refreshIntent = Intent(context, EmrePulseWidgetProvider::class.java).apply {
                action = ACTION_REFRESH_PULSE
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            }
            val refreshPending = PendingIntent.getBroadcast(
                context,
                base + 7,
                refreshIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_pulse_btn_refresh, refreshPending)
            return views
        }
    }
}
