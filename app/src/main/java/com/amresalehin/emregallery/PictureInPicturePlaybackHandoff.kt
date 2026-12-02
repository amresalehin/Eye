package com.amresalehin.emregallery

import com.amresalehin.emregallery.ui.ViewerVideoState

/**
 * Passes the in-memory VLC state between the viewer and the dedicated PiP activity.
 * Keeping the same player instance avoids a second decoder, audio overlap, and seek drift.
 */
internal object PictureInPicturePlaybackHandoff {
    private data class PendingHandoff(
        val state: ViewerVideoState,
        val onEntered: () -> Unit,
        val claimedByPlayer: Boolean = false
    )

    @Volatile
    private var pending: PendingHandoff? = null

    @Volatile
    private var retainedAcrossConfigChange: ViewerVideoState? = null

    fun offer(state: ViewerVideoState, onEntered: () -> Unit) {
        val replaced = synchronized(this) {
            val previous = pending?.takeIf { it.state !== state }
            pending = PendingHandoff(state, onEntered, claimedByPlayer = false)
            previous
        }
        // If an earlier handoff never completed, release its handoff lock so its viewer can recover.
        replaced?.state?.cancelPictureInPictureHandoff()
    }

    @Synchronized
    fun stateForPlayerActivity(): ViewerVideoState? {
        val current = pending
        if (current != null) {
            pending = current.copy(claimedByPlayer = true)
            return current.state
        }
        return retainedAcrossConfigChange.also { retainedAcrossConfigChange = null }
    }

    @Synchronized
    fun isPending(state: ViewerVideoState): Boolean = pending?.state === state

    /**
     * Returns true only when the handoff is still waiting for PlayerPipActivity to even launch
     * (e.g., if Android's BAL protection silently dropped startActivity). Once PlayerPipActivity
     * claims the state, PlayerPipActivity owns failure/cleanup without racing the watchdog.
     */
    @Synchronized
    fun isUnclaimedPending(state: ViewerVideoState): Boolean =
        pending?.let { it.state === state && !it.claimedByPlayer } == true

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
