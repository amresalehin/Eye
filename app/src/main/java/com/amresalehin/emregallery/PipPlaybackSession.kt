package com.amresalehin.emregallery

import android.graphics.Rect
import com.amresalehin.emregallery.ui.ViewerVideoState

/**
 * Process-scoped handoff store that transfers a live [ViewerVideoState] from [MainActivity]'s
 * viewer into [PlayerPipActivity] so native PiP runs in its own task without re-buffering or
 * locking the main gallery app behind the PiP window.
 */
internal object PipPlaybackSession {
    data class Payload(
        val sessionId: Long,
        val state: ViewerVideoState,
        val videoWidth: Int,
        val videoHeight: Int,
        val videoRotationDegrees: Int,
        val containerBounds: Rect?
    )

    private val lock = Any()
    private var nextSessionId = 0L
    private var pendingPayload: Payload? = null

    fun stage(
        state: ViewerVideoState,
        videoWidth: Int,
        videoHeight: Int,
        videoRotationDegrees: Int,
        containerBounds: Rect?
    ): Long {
        val replaced: Payload?
        val sessionId: Long
        synchronized(lock) {
            replaced = pendingPayload
            sessionId = ++nextSessionId
            pendingPayload = Payload(
                sessionId = sessionId,
                state = state,
                videoWidth = videoWidth,
                videoHeight = videoHeight,
                videoRotationDegrees = videoRotationDegrees,
                containerBounds = containerBounds?.let(::Rect)
            )
        }
        if (replaced != null && replaced.state !== state) {
            replaced.state.releasePlayback()
        }
        return sessionId
    }

    fun consume(sessionId: Long): Payload? = synchronized(lock) {
        val current = pendingPayload ?: return null
        if (sessionId != 0L && current.sessionId != sessionId) return null
        pendingPayload = null
        current
    }

    fun cancel(sessionId: Long): Boolean = synchronized(lock) {
        val current = pendingPayload ?: return false
        if (current.sessionId != sessionId) return false
        pendingPayload = null
        true
    }

    internal fun clearForTesting() {
        synchronized(lock) {
            pendingPayload = null
        }
    }
}
