package com.amresalehin.emre.widgets

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.widget.RemoteViews
import com.amresalehin.emre.R

class EmreQuickActionsWidgetProvider : AppWidgetProvider() {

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
            val views = RemoteViews(context.packageName, R.layout.widget_quick_actions)
            val base = 20_000 + (appWidgetId and 0x0FFF) * 10
            views.setOnClickPendingIntent(
                R.id.widget_qa_gallery,
                WidgetIntent.createPendingIntent(context, base + 1, WidgetTarget.HOME)
            )
            views.setOnClickPendingIntent(
                R.id.widget_qa_search,
                WidgetIntent.createPendingIntent(context, base + 2, WidgetTarget.SEARCH)
            )
            views.setOnClickPendingIntent(
                R.id.widget_qa_ask,
                WidgetIntent.createPendingIntent(context, base + 3, WidgetTarget.ASK_EMRE)
            )
            views.setOnClickPendingIntent(
                R.id.widget_qa_files,
                WidgetIntent.createPendingIntent(context, base + 4, WidgetTarget.FILES)
            )
            views.setOnClickPendingIntent(
                R.id.widget_qa_notes,
                WidgetIntent.createPendingIntent(context, base + 5, WidgetTarget.NOTES)
            )
            views.setOnClickPendingIntent(
                R.id.widget_qa_people,
                WidgetIntent.createPendingIntent(context, base + 6, WidgetTarget.PEOPLE)
            )
            return views
        }
    }
}
