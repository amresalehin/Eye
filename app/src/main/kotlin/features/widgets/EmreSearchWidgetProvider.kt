package com.amresalehin.emre.widgets

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.widget.RemoteViews
import com.amresalehin.emre.R

class EmreSearchWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        for (appWidgetId in appWidgetIds) {
            appWidgetManager.updateAppWidget(appWidgetId, buildRemoteViews(context, appWidgetId))
        }
    }

    companion object {
        internal fun buildRemoteViews(context: Context, appWidgetId: Int): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_search_bar)
            val base = 10_000 + (appWidgetId and 0x0FFF) * 10
            views.setOnClickPendingIntent(
                R.id.widget_search_bar_tap,
                WidgetIntent.createPendingIntent(context, base + 1, WidgetTarget.SEARCH)
            )
            views.setOnClickPendingIntent(
                R.id.widget_search_btn_files,
                WidgetIntent.createPendingIntent(context, base + 2, WidgetTarget.FILES)
            )
            views.setOnClickPendingIntent(
                R.id.widget_search_btn_notes,
                WidgetIntent.createPendingIntent(context, base + 3, WidgetTarget.NOTES)
            )
            views.setOnClickPendingIntent(
                R.id.widget_search_btn_ask,
                WidgetIntent.createPendingIntent(context, base + 4, WidgetTarget.ASK_EMRE)
            )
            return views
        }
    }
}
