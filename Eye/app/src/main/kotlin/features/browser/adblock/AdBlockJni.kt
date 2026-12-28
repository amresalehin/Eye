package com.amresalehin.emregallery.browser.adblock

import android.util.Log

/**
 * JNI bridge to Brave's native adblock-rust engine (libemre_adblock.so).
 * Gracefully degrades to unavailable when running in JVM unit tests or builds
 * without the native shared library.
 */
object BraveAdBlockNative {
    private const val TAG = "BraveAdBlockNative"

    @Volatile
    private var loadAttempted = false

    @Volatile
    var isAvailable: Boolean = false
        private set

    fun ensureLoaded(): Boolean {
        if (loadAttempted) return isAvailable
        synchronized(this) {
            if (loadAttempted) return isAvailable
            loadAttempted = true
            isAvailable = try {
                System.loadLibrary("emre_adblock")
                true
            } catch (t: Throwable) {
                Log.w(TAG, "libemre_adblock.so not available; using built-in fallback blocklist", t)
                false
            }
            return isAvailable
        }
    }

    @JvmStatic
    external fun nativeInitFromFilterLists(listsText: String): Int

    @JvmStatic
    external fun nativeInitFromSerialized(serialized: ByteArray): Boolean

    @JvmStatic
    external fun nativeSerialize(): ByteArray?

    @JvmStatic
    external fun nativeCheckNetworkRequest(
        url: String,
        sourceUrl: String,
        requestType: String,
        method: String
    ): Boolean

    @JvmStatic
    external fun nativeGetCosmeticHideCss(url: String): String

    @JvmStatic
    external fun nativeGetCosmeticScriptlet(url: String): String

    @JvmStatic
    external fun nativeIsLoaded(): Boolean

    @JvmStatic
    external fun nativeVersion(): String
}
