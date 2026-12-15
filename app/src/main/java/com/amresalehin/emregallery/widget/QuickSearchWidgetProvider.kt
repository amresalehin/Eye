package com.amresalehin.emregallery.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.widget.RemoteViews
import com.amresalehin.emregallery.AppNotifications
import com.amresalehin.emregallery.R

/**
 * Home Screen Widget offering one-tap access to Semantic/OCR Search, Ask Your Library (RAG),
 * and Locked Vault.
 */
class QuickSearchWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        for (appWidgetId in appWidgetIds) {
            val views = RemoteViews(context.packageName, R.layout.widget_quick_search)

            val searchPi = PendingIntent.getActivity(
                context,
                8402,
                AppNotifications.createOpenTargetIntent(context, AppNotifications.TARGET_QUICK_SEARCH),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val chatPi = PendingIntent.getActivity(
                context,
                8403,
                AppNotifications.createOpenTargetIntent(context, AppNotifications.TARGET_LIBRARY_CHAT),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val vaultPi = PendingIntent.getActivity(
                context,
                8404,
                AppNotifications.createOpenTargetIntent(context, AppNotifications.TARGET_LOCKED_FOLDER),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            views.setOnClickPendingIntent(R.id.widget_search_bar, searchPi)
            views.setOnClickPendingIntent(R.id.widget_btn_chat, chatPi)
            views.setOnClickPendingIntent(R.id.widget_btn_vault, vaultPi)
            appWidgetManager.updateAppWidget(appWidgetId, views)
        }
    }
}
