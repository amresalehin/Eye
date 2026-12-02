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

    @Volatile
    private var retainedAcrossConfigChange: ViewerVideoState? = null

    fun offer(state: ViewerVideoState, onEntered: () -> Unit) {
        val replaced = synchronized(this) {
            val previous = pending?.takeIf { it.state !== state }
            pending = PendingHandoff(state, onEntered)
            previous
        }
        // If an earlier handoff never completed, release its handoff lock so its viewer can recover.
        replaced?.state?.cancelPictureInPictureHandoff()
    }

    @Synchronized
    fun stateForPlayerActivity(): ViewerVideoState? =
        pending?.state ?: retainedAcrossConfigChange.also { retainedAcrossConfigChange = null }

    @Synchronized
    fun isPending(state: ViewerVideoState): Boolean = pending?.state === state

    @Synchronized
    fun retainAcrossConfigChange(state: ViewerVideoState) {
        retainedAcrossConfigChange = state
    }

    fun notifyEntered(state: ViewerVideoState) {
        val callback = synchronized(this) {
            val current = pending?.takeIf { it.state === state } ?: return
            pending = null
            current.onEntered
        }
        state.detachViewerCallbacks()
        callback()
    }

    fun notifyFailed(state: ViewerVideoState) {
        synchronized(this) {
            if (pending?.state === state) pending = null
            if (retainedAcrossConfigChange === state) retainedAcrossConfigChange = null
        }
        state.cancelPictureInPictureHandoff()
    }

    @Synchronized
    fun clear(state: ViewerVideoState) {
        if (pending?.state === state) pending = null
        if (retainedAcrossConfigChange === state) retainedAcrossConfigChange = null
    }
}
