package com.amresalehin.emregallery.capcraft

import android.content.Context
import android.net.Uri
import com.amresalehin.emregallery.data.MediaItem
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Host facade for launching the bundled CapCraft video editor from Emre Gallery's
 * Discover hub, navigation drawer, media viewer, and multi-select toolbar.
 */
object CapCraftLauncher {
    private val pendingRefresh = AtomicBoolean(false)

    val isBundled: Boolean
        get() = CapCraftPlatformBridge.isBundled

    fun consumePendingRefresh(): Boolean = pendingRefresh.getAndSet(false)

    fun openHub(context: Context): Boolean {
        val launched = CapCraftPlatformBridge.openHub(context)
        if (launched) pendingRefresh.set(true)
        return launched
    }

    fun openSingleVideo(context: Context, item: MediaItem): Boolean {
        if (!item.isVideo) return false
        val uri = runCatching { Uri.parse(item.uri) }.getOrNull() ?: return false
        val launched = CapCraftPlatformBridge.openMedia(
            context = context,
            uris = listOf(uri),
            mimeType = item.mimeType?.takeIf { it.isNotBlank() } ?: "video/*"
        )
        if (launched) pendingRefresh.set(true)
        return launched
    }

    fun openMediaBatch(context: Context, items: List<MediaItem>): Boolean {
        val uris = items.mapNotNull { item ->
            runCatching { Uri.parse(item.uri) }.getOrNull()
        }
        if (uris.isEmpty()) return false
        val allVideos = items.all { it.isVideo }
        val allImages = items.all { !it.isVideo }
        val mime = when {
            allVideos -> "video/*"
            allImages -> "image/*"
            else -> "*/*"
        }
        val launched = CapCraftPlatformBridge.openMedia(
            context = context,
            uris = uris,
            mimeType = mime
        )
        if (launched) pendingRefresh.set(true)
        return launched
    }
}
