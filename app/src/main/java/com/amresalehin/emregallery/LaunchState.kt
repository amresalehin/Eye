package com.amresalehin.emregallery

import android.content.Context

/**
 * Tiny startup snapshot so the first frame does not wait on DataStore.
 * SharedPreferences is the same file already used for the welcome flag.
 */
object LaunchState {
    const val PREFS_NAME = "emre_gallery_prefs"
    private const val KEY_THEME = "theme"
    private const val KEY_WELCOME = "welcome_completed"

    @Volatile
    var theme: String = "system"
        private set

    @Volatile
    var welcomeCompleted: Boolean = false
        private set

    fun warm(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        theme = prefs.getString(KEY_THEME, "system") ?: "system"
        welcomeCompleted = prefs.getBoolean(KEY_WELCOME, false)
    }

    fun persistTheme(context: Context, value: String) {
        theme = value
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_THEME, value)
            .apply()
    }

    fun persistWelcome(context: Context, completed: Boolean) {
        welcomeCompleted = completed
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_WELCOME, completed)
            .apply()
    }
}
