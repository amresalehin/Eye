package com.amresalehin.emregallery.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.widget.RemoteViews
import com.amresalehin.emregallery.AppNotifications
import com.amresalehin.emregallery.R
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Home Screen Widget showing "On This Day / Memories" quick launcher that deep-links
 * directly into Emre Gallery's library.
 */
class MemoryStoryWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        for (appWidgetId in appWidgetIds) {
            updateWidget(context, appWidgetManager, appWidgetId)
        }
    }

    companion object {
        fun updateWidget(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int
        ) {
            val views = RemoteViews(context.packageName, R.layout.widget_memory_story)
            val dateLabel = SimpleDateFormat("MMMM d", Locale.getDefault()).format(Date())
            views.setTextViewText(R.id.widget_memory_title, "Memories · $dateLabel")
            views.setTextViewText(R.id.widget_memory_subtitle, "Tap to explore your library & smart albums")

            val openIntent = AppNotifications.createOpenTargetIntent(context, AppNotifications.TARGET_LIBRARY_CHAT)
            val pending = PendingIntent.getActivity(
                context,
                8401,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_memory_root, pending)
            appWidgetManager.updateAppWidget(appWidgetId, views)
        }
    }
}
