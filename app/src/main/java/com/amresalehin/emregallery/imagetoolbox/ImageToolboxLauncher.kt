package com.amresalehin.emregallery.imagetoolbox

import android.content.Context
import com.amresalehin.emregallery.data.MediaItem
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Compatibility facade retained for callers or tests referencing ImageToolboxLauncher.
 * Emre Gallery launches the built-in native ImageToolboxScreen via Destination.IMAGE_TOOLBOX.
 */
object ImageToolboxLauncher {

    private val pendingRefresh = AtomicBoolean(false)

    val isBundled: Boolean
        get() = true

    fun openHub(@Suppress("UNUSED_PARAMETER") context: Context): Boolean = false

    fun openSingleEdit(
        @Suppress("UNUSED_PARAMETER") context: Context,
        item: MediaItem
    ): Boolean = !item.isVideo

    fun openBatchEdit(
        @Suppress("UNUSED_PARAMETER") context: Context,
        items: List<MediaItem>
    ): Boolean = items.any { !it.isVideo }

    fun consumePendingRefresh(): Boolean = pendingRefresh.getAndSet(false)
}
