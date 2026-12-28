package com.amresalehin.emregallery.gallery.viewer.pip

import android.graphics.Rect
import com.amresalehin.emregallery.gallery.viewer.ViewerVideoState
import com.amresalehin.emregallery.*
import com.amresalehin.emregallery.ai.indexing.service.*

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
    private val mainHandler: android.os.Handler? by lazy {
        runCatching { android.os.Looper.getMainLooper()?.let { android.os.Handler(it) } }.getOrNull()
    }
    private const val UNCLAIMED_TIMEOUT_MS = 10_000L
    private var nextSessionId = 0L
    private var pendingPayload: Payload? = null
    private var activePayloads = mutableMapOf<Long, Payload>()
    private var pendingTimeoutRunnable: Runnable? = null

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
            pendingTimeoutRunnable?.let { mainHandler?.removeCallbacks(it) }
            replaced = pendingPayload
            sessionId = ++nextSessionId
            val payload = Payload(
                sessionId = sessionId,
                state = state,
                videoWidth = videoWidth,
                videoHeight = videoHeight,
                videoRotationDegrees = videoRotationDegrees,
                containerBounds = containerBounds?.let(::Rect)
            )
            pendingPayload = payload
            val timeout = Runnable {
                val expired: Payload? = synchronized(lock) {
                    val current = pendingPayload
                    if (current != null && current.sessionId == sessionId) {
                        pendingPayload = null
                        current
                    } else null
                }
                expired?.state?.releasePlayback()
            }
            pendingTimeoutRunnable = timeout
            mainHandler?.postDelayed(timeout, UNCLAIMED_TIMEOUT_MS)
        }
        if (replaced != null && replaced.state !== state) {
            replaced.state.releasePlayback()
        }
        return sessionId
    }

    fun consume(sessionId: Long, allowReclaim: Boolean = false): Payload? = synchronized(lock) {
        if (allowReclaim) {
            val existingActive = if (sessionId != 0L) activePayloads[sessionId] else activePayloads.values.lastOrNull()
            if (existingActive != null) return@synchronized existingActive
        }
        val current = pendingPayload ?: return@synchronized null
        if (sessionId != 0L && current.sessionId != sessionId) return@synchronized null
        pendingPayload = null
        pendingTimeoutRunnable?.let { mainHandler?.removeCallbacks(it) }
        pendingTimeoutRunnable = null
        activePayloads[current.sessionId] = current
        current
    }

    fun release(sessionId: Long) {
        val removed = synchronized(lock) { activePayloads.remove(sessionId) }
        removed?.state?.releasePlayback()
    }

    fun cancel(sessionId: Long): Boolean = synchronized(lock) {
        val current = pendingPayload ?: return false
        if (current.sessionId != sessionId) return false
        pendingPayload = null
        pendingTimeoutRunnable?.let { mainHandler?.removeCallbacks(it) }
        pendingTimeoutRunnable = null
        true
    }

    internal fun clearForTesting() {
        synchronized(lock) {
            pendingTimeoutRunnable?.let { mainHandler?.removeCallbacks(it) }
            pendingTimeoutRunnable = null
            pendingPayload = null
            activePayloads.clear()
        }
    }
}
