package com.amresalehin.emregallery.intelligence.indexing.service

import android.content.Context
import android.os.PowerManager

/**
 * Manages the partial [PowerManager.WakeLock] held while one or more indexing tasks
 * are actively running and unpaused.
 */
internal class IndexingWakeLockManager(
    private val appContext: Context,
    private val tag: String = "emregallery:indexing_wakelock",
    private val leaseDurationMs: Long = 30L * 60L * 1000L
) {
    private val lock = Any()
    private var wakeLock: PowerManager.WakeLock? = null

    fun updateState(anyActiveUnpaused: Boolean, isServiceDestroyed: Boolean) {
        synchronized(lock) {
            if (anyActiveUnpaused && !isServiceDestroyed) {
                runCatching {
                    val wl = wakeLock ?: (appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager)
                        ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, tag)
                        ?.apply { setReferenceCounted(false) }
                        ?.also { wakeLock = it }
                    if (wl != null && !wl.isHeld) {
                        wl.acquire(leaseDurationMs)
                    }
                }
            } else {
                releaseLocked()
            }
        }
    }

    fun refreshLease(anyActive: Boolean, isServiceDestroyed: Boolean) {
        synchronized(lock) {
            runCatching {
                val wl = wakeLock
                if (wl != null && !isServiceDestroyed && anyActive) {
                    wl.acquire(leaseDurationMs)
                }
            }
        }
    }

    fun release() {
        synchronized(lock) {
            releaseLocked()
        }
    }

    private fun releaseLocked() {
        runCatching {
            wakeLock?.let { if (it.isHeld) it.release() }
        }
    }
}
