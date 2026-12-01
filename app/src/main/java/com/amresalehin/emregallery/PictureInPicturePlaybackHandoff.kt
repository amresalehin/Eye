package com.amresalehin.emregallery

import com.amresalehin.emregallery.ui.ViewerVideoState

/**
 * Passes the in-memory VLC state between the viewer and the dedicated PiP activity.
 * Keeping the same player instance avoids a second decoder, audio overlap, and seek drift.
 */
internal object PictureInPicturePlaybackHandoff {
    private data class PendingHandoff(
        val state: ViewerVideoState,
        val onEntered: () -> Unit
    )

    @Volatile
    private var pending: PendingHandoff? = null

    @Synchronized
    fun offer(state: ViewerVideoState, onEntered: () -> Unit) {
        pending = PendingHandoff(state, onEntered)
    }

    @Synchronized
    fun stateForPlayerActivity(): ViewerVideoState? = pending?.state

    fun notifyEntered(state: ViewerVideoState) {
        val callback = synchronized(this) {
            val current = pending?.takeIf { it.state === state } ?: return
            pending = null
            current.onEntered
        }
        callback()
    }

    fun notifyFailed(state: ViewerVideoState) {
        synchronized(this) {
            if (pending?.state === state) pending = null
        }
        state.cancelPictureInPictureHandoff()
    }

    @Synchronized
    fun clear(state: ViewerVideoState) {
        if (pending?.state === state) pending = null
    }
}
