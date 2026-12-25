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

    @Volatile
    private var nextAskEmreRequestId: Long = 0L

    @Volatile
    var pendingAskEmreRequest: AskEmreOpenRequest? = null
        private set

    @Synchronized
    fun stageAskEmreRequest(
        initialPrompt: String? = null,
        attachmentUris: List<android.net.Uri> = emptyList(),
        threadId: String? = null,
        autoSend: Boolean = false
    ): AskEmreOpenRequest {
        val req = AskEmreOpenRequest(
            requestId = ++nextAskEmreRequestId,
            initialPrompt = initialPrompt?.trim()?.takeIf { it.isNotEmpty() },
            attachmentUris = attachmentUris,
            threadId = threadId?.trim()?.takeIf { it.isNotEmpty() },
            autoSend = autoSend
        )
        pendingAskEmreRequest = req
        return req
    }

    @Synchronized
    fun stageAskEmreRequest(request: AskEmreOpenRequest): AskEmreOpenRequest {
        val nextId = if (request.requestId > nextAskEmreRequestId) {
            nextAskEmreRequestId = request.requestId
            request.requestId
        } else {
            ++nextAskEmreRequestId
        }
        val req = request.copy(requestId = nextId)
        pendingAskEmreRequest = req
        return req
    }

    @Synchronized
    fun consumeAskEmreRequest(requestId: Long? = null): AskEmreOpenRequest? {
        val current = pendingAskEmreRequest ?: return null
        if (requestId != null && current.requestId != requestId) return null
        pendingAskEmreRequest = null
        return current
    }

    @Synchronized
    fun clearAskEmreRequest() {
        pendingAskEmreRequest = null
    }
}
