package com.amresalehin.emre.docviewer

import android.content.Context
import androidx.core.content.edit

/**
 * Persists lightweight document-viewer reading preferences (PDF night mode).
 */
internal object DocumentViewerSettings {
    private const val PREFS = "emre_docviewer"
    private const val KEY_NIGHT = "night"

    fun night(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_NIGHT, false)

    fun setNight(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit { putBoolean(KEY_NIGHT, on) }
    }
}
