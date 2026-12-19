package com.amresalehin.emregallery.imagetoolbox

import android.content.Context
import android.net.Uri
import com.amresalehin.emregallery.data.MediaItem
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Unified entry-point facade for launching the full bundled T8RIN/ImageToolbox
 * activity from Emre Gallery (Discovery tile, Viewer Edit button, Home/Albums
 * multi-select toolbar, and Side Navigation Drawer) and triggering an automatic
 * MediaStore refresh when the user returns.
 */
object ImageToolboxLauncher {

    private val pendingRefresh = AtomicBoolean(false)

    val isBundled: Boolean
        get() = ImageToolboxPlatformBridge.isBundled

    fun openHub(context: Context): Boolean {
        val launched = ImageToolboxPlatformBridge.openHub(context)
        if (launched) pendingRefresh.set(true)
        return launched
    }

    fun openSingleEdit(context: Context, item: MediaItem): Boolean {
        if (item.isVideo) return false
        val uri = runCatching { Uri.parse(item.uri) }.getOrNull() ?: return false
        val launched = ImageToolboxPlatformBridge.openSingleEdit(context, uri)
        if (launched) pendingRefresh.set(true)
        return launched
    }

    fun openBatchEdit(context: Context, items: List<MediaItem>): Boolean {
        val imageUris = items
            .asSequence()
            .filter { !it.isVideo }
            .mapNotNull { runCatching { Uri.parse(it.uri) }.getOrNull() }
            .toList()
        if (imageUris.isEmpty()) return false
        val launched = if (imageUris.size == 1) {
            ImageToolboxPlatformBridge.openSingleEdit(context, imageUris.first())
        } else {
            ImageToolboxPlatformBridge.openBatchEdit(context, imageUris)
        }
        if (launched) pendingRefresh.set(true)
        return launched
    }

    /**
     * Returns true once after returning from ImageToolbox so GalleryApp can
     * immediately refresh MediaStore and pick up any newly saved/edited media.
     */
    fun consumePendingRefresh(): Boolean = pendingRefresh.getAndSet(false)
}
