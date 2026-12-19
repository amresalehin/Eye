package com.amresalehin.emregallery.capcraft

import android.content.Context
import android.net.Uri

/**
 * Fallback stub used when third_party/capcraft-android is not prepared or -PenableCapCraft=false
 * (such as fast unit-test runs without Rust/FFmpeg/NDK).
 */
object CapCraftPlatformBridge {
    const val isBundled: Boolean = false

    fun onTrimMemory(level: Int) = Unit

    fun openHub(context: Context): Boolean = false

    fun openMedia(context: Context, uris: List<Uri>, mimeType: String = "video/*"): Boolean = false
}
