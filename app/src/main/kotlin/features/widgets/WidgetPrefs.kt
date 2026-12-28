package com.amresalehin.emre.widgets

import android.content.Context

enum class PhotoWidgetSource(val wireKey: String, val label: String) {
    RECENT("recent", "Recent"),
    FAVOURITES("favourites", "Favourites"),
    ON_THIS_DAY("on_this_day", "On this day"),
    RANDOM("random", "Random");

    companion object {
        fun fromWireKey(raw: String?): PhotoWidgetSource {
            if (raw.isNullOrBlank()) return RECENT
            val normalized = raw.trim().lowercase()
            return entries.firstOrNull { it.wireKey == normalized } ?: RECENT
        }
    }
}

data class PhotoWidgetConfig(
    val source: PhotoWidgetSource = PhotoWidgetSource.RECENT,
    val showCaption: Boolean = true,
    val currentUri: String? = null,
    val currentIndex: Int = 0
)

object WidgetPrefs {
    private const val PREFS_NAME = "emre_widgets_prefs"

    private fun keySource(id: Int) = "photo_${id}_source"
    private fun keyCaption(id: Int) = "photo_${id}_caption"
    private fun keyUri(id: Int) = "photo_${id}_uri"
    private fun keyIndex(id: Int) = "photo_${id}_index"

    fun loadPhotoConfig(context: Context, appWidgetId: Int): PhotoWidgetConfig {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return PhotoWidgetConfig(
            source = PhotoWidgetSource.fromWireKey(prefs.getString(keySource(appWidgetId), null)),
            showCaption = prefs.getBoolean(keyCaption(appWidgetId), true),
            currentUri = prefs.getString(keyUri(appWidgetId), null)?.takeIf { it.isNotBlank() },
            currentIndex = prefs.getInt(keyIndex(appWidgetId), 0).coerceAtLeast(0)
        )
    }

    fun savePhotoConfig(context: Context, appWidgetId: Int, config: PhotoWidgetConfig) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(keySource(appWidgetId), config.source.wireKey)
            .putBoolean(keyCaption(appWidgetId), config.showCaption)
            .putString(keyUri(appWidgetId), config.currentUri)
            .putInt(keyIndex(appWidgetId), config.currentIndex.coerceAtLeast(0))
            .apply()
    }

    fun updateDisplayedPhoto(
        context: Context,
        appWidgetId: Int,
        uri: String?,
        index: Int
    ) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(keyUri(appWidgetId), uri)
            .putInt(keyIndex(appWidgetId), index.coerceAtLeast(0))
            .apply()
    }

    fun deletePhotoConfig(context: Context, appWidgetId: Int) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(keySource(appWidgetId))
            .remove(keyCaption(appWidgetId))
            .remove(keyUri(appWidgetId))
            .remove(keyIndex(appWidgetId))
            .apply()
    }
}
