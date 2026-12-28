package com.amresalehin.emregallery.gallery.viewer

import android.content.Context
import org.videolan.libvlc.LibVLC

/**
 * One LibVLC core per app process.
 *
 * Recreating LibVLC for every opened video repeats native module discovery and
 * engine initialization. Keeping the core warm lets each viewer create only
 * its lightweight MediaPlayer and Media objects.
 */
internal object SharedLibVlcEngine {
    internal const val LOCAL_FILE_CACHING_MS = 300
    internal const val NETWORK_CACHING_MS = 600

    @Volatile
    private var instance: LibVLC? = null

    fun get(context: Context): LibVLC {
        instance?.let { return it }
        return synchronized(this) {
            instance ?: LibVLC(
                context.applicationContext,
                arrayListOf(
                    "--no-video-title-show",
                    "--network-caching=$NETWORK_CACHING_MS"
                )
            ).also { instance = it }
        }
    }

    /** Called from an application IO coroutine so the first video avoids cold-init cost. */
    fun warmUp(context: Context) {
        runCatching { get(context.applicationContext) }
    }
}
