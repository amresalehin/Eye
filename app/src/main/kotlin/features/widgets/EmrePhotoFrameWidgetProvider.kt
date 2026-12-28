package com.amresalehin.emre.widgets

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import com.amresalehin.emre.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class EmrePhotoFrameWidgetProvider : AppWidgetProvider() {

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_NEXT_PHOTO) {
            val appWidgetId = intent.getIntExtra(
                AppWidgetManager.EXTRA_APPWIDGET_ID,
                AppWidgetManager.INVALID_APPWIDGET_ID
            )
            if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                updateWidgetsAsync(
                    context = context,
                    appWidgetManager = AppWidgetManager.getInstance(context),
                    appWidgetIds = intArrayOf(appWidgetId),
                    advance = true
                )
            }
        }
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        if (appWidgetIds.isEmpty()) return
        updateWidgetsAsync(context, appWidgetManager, appWidgetIds, advance = true)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        updateWidgetsAsync(context, appWidgetManager, intArrayOf(appWidgetId), advance = false)
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        for (appWidgetId in appWidgetIds) {
            WidgetPrefs.deletePhotoConfig(context, appWidgetId)
        }
    }

    private fun updateWidgetsAsync(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
        advance: Boolean
    ) {
        val pendingResult = runCatching { goAsync() }.getOrNull()
        val appContext = context.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                for (appWidgetId in appWidgetIds) {
                    updateSingleWidget(appContext, appWidgetManager, appWidgetId, advance)
                }
            } finally {
                runCatching { pendingResult?.finish() }
            }
        }
    }

    companion object {
        const val ACTION_NEXT_PHOTO = "com.amresalehin.emre.widgets.ACTION_NEXT_PHOTO"

        suspend fun updateSingleWidget(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int,
            advance: Boolean
        ) {
            val config = WidgetPrefs.loadPhotoConfig(context, appWidgetId)
            val selection = WidgetMediaDataSource.selectPhotoForWidget(
                context = context,
                config = config,
                advance = advance
            )

            val density = context.resources.displayMetrics.density.coerceAtLeast(1f)
            val options = runCatching { appWidgetManager.getAppWidgetOptions(appWidgetId) }.getOrNull()
            val widthDp = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 220)?.takeIf { it > 0 } ?: 220
            val heightDp = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 220)?.takeIf { it > 0 } ?: 220
            val targetW = (widthDp * density).toInt().coerceIn(220, 720)
            val targetH = (heightDp * density).toInt().coerceIn(220, 720)

            val bitmap = if (selection is WidgetPhotoSelection.Selected) {
                WidgetPrefs.updateDisplayedPhoto(context, appWidgetId, selection.uri, selection.index)
                WidgetMediaDataSource.decodeWidgetBitmap(context, selection.uri, targetW, targetH)
            } else {
                null
            }

            val views = buildRemoteViews(
                context = context,
                appWidgetId = appWidgetId,
                config = config,
                selection = selection,
                bitmap = bitmap
            )
            appWidgetManager.updateAppWidget(appWidgetId, views)
        }

        internal fun buildRemoteViews(
            context: Context,
            appWidgetId: Int,
            config: PhotoWidgetConfig,
            selection: WidgetPhotoSelection,
            bitmap: Bitmap?
        ): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_photo_frame)
            val base = 40_000 + (appWidgetId and 0x0FFF) * 10

            if (selection is WidgetPhotoSelection.Selected && bitmap != null) {
                views.setViewVisibility(R.id.widget_photo_image, View.VISIBLE)
                views.setViewVisibility(R.id.widget_photo_empty_state, View.GONE)
                views.setViewVisibility(R.id.widget_photo_overlay, View.VISIBLE)
                views.setImageViewBitmap(R.id.widget_photo_image, bitmap)

                if (config.showCaption) {
                    views.setViewVisibility(R.id.widget_photo_caption, View.VISIBLE)
                    views.setTextViewText(R.id.widget_photo_caption, selection.caption)
                } else {
                    views.setViewVisibility(R.id.widget_photo_caption, View.GONE)
                }

                views.setOnClickPendingIntent(
                    R.id.widget_photo_image,
                    WidgetIntent.createPendingIntent(
                        context = context,
                        requestCode = base + 1,
                        target = WidgetTarget.MEDIA_VIEWER,
                        mediaUri = selection.uri
                    )
                )

                val nextIntent = Intent(context, EmrePhotoFrameWidgetProvider::class.java).apply {
                    action = ACTION_NEXT_PHOTO
                    putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                }
                val nextPending = PendingIntent.getBroadcast(
                    context,
                    base + 2,
                    nextIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                views.setOnClickPendingIntent(R.id.widget_photo_btn_next, nextPending)
            } else {
                views.setViewVisibility(R.id.widget_photo_image, View.GONE)
                views.setViewVisibility(R.id.widget_photo_overlay, View.GONE)
                views.setViewVisibility(R.id.widget_photo_empty_state, View.VISIBLE)

                val emptyMessage = when (selection) {
                    WidgetPhotoSelection.NoPermission -> context.getString(R.string.widget_photo_no_permission)
                    else -> context.getString(R.string.widget_photo_empty)
                }
                views.setTextViewText(R.id.widget_photo_empty_text, emptyMessage)
                views.setOnClickPendingIntent(
                    R.id.widget_photo_empty_state,
                    WidgetIntent.createPendingIntent(context, base + 3, WidgetTarget.HOME)
                )
            }

            return views
        }
    }
}
