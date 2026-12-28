package com.amresalehin.emre.widgets

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.amresalehin.emre.MainActivity

enum class WidgetTarget(val wireKey: String) {
    HOME("home"),
    SEARCH("search"),
    ASK_EMRE("ask_emre"),
    FILES("files"),
    NOTES("notes"),
    PEOPLE("people"),
    FAVOURITES("favourites"),
    VIDEOS("videos"),
    MAP("map"),
    BOOKMARKS("bookmarks"),
    INDEXING_STATUS("indexing_status"),
    MEDIA_VIEWER("media_viewer");

    companion object {
        fun fromWireKey(raw: String?): WidgetTarget? {
            if (raw.isNullOrBlank()) return null
            val normalized = raw.trim().lowercase()
            return entries.firstOrNull { it.wireKey == normalized }
        }
    }
}

data class WidgetTargetOpenRequest(
    val requestId: Long,
    val target: WidgetTarget,
    val mediaUri: String? = null
)

object WidgetIntent {
    const val ACTION_OPEN_WIDGET_TARGET = "com.amresalehin.emre.action.OPEN_WIDGET_TARGET"
    const val EXTRA_WIDGET_TARGET = "com.amresalehin.emre.extra.WIDGET_TARGET"
    const val EXTRA_MEDIA_URI = "com.amresalehin.emre.extra.WIDGET_MEDIA_URI"

    fun create(
        context: Context,
        target: WidgetTarget,
        mediaUri: String? = null
    ): Intent = Intent(context, MainActivity::class.java).apply {
        action = ACTION_OPEN_WIDGET_TARGET
        putExtra(EXTRA_WIDGET_TARGET, target.wireKey)
        mediaUri?.trim()?.takeIf { it.isNotEmpty() }?.let { putExtra(EXTRA_MEDIA_URI, it) }
        addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        )
    }

    fun createPendingIntent(
        context: Context,
        requestCode: Int,
        target: WidgetTarget,
        mediaUri: String? = null
    ): PendingIntent = PendingIntent.getActivity(
        context,
        requestCode,
        create(context, target, mediaUri),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    fun parse(intent: Intent?, requestId: Long): WidgetTargetOpenRequest? {
        if (intent?.action != ACTION_OPEN_WIDGET_TARGET) return null
        val target = WidgetTarget.fromWireKey(intent.getStringExtra(EXTRA_WIDGET_TARGET)) ?: return null
        val mediaUri = intent.getStringExtra(EXTRA_MEDIA_URI)?.trim()?.takeIf { it.isNotEmpty() }
        return WidgetTargetOpenRequest(
            requestId = requestId,
            target = target,
            mediaUri = mediaUri
        )
    }

    fun clearExtras(intent: Intent) {
        intent.removeExtra(EXTRA_WIDGET_TARGET)
        intent.removeExtra(EXTRA_MEDIA_URI)
    }
}
