package com.amresalehin.emregallery.ui

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import coil.Coil
import coil.memory.MemoryCache
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Precision
import kotlin.math.max

/**
 * Common thumbnail and image caching utilities for Emre Gallery.
 * Unifies cache keys across all screens (Home, Albums, Favourites, Bin, Archive, Search)
 * so thumbnails are cached once, shared instantly across screens, and used as instantaneous
 * zero-latency placeholders when expanding the fullscreen media viewer.
 */
object ThumbnailUtils {
    const val THUMBNAIL_DIMENSION = 420

    fun mediaThumbnailKey(uri: String): String = "${uri}_thumb"

    fun isThumbnailInMemoryCache(context: Context, uri: String): Boolean {
        if (uri.isBlank()) return false
        val cache = Coil.imageLoader(context.applicationContext).memoryCache ?: return false
        return cache[MemoryCache.Key(mediaThumbnailKey(uri))] != null
    }

    /**
     * Warm a bounded launch batch in Coil's memory cache before the Home grid is composed.
     * The exact same request builder/cache keys are used by MosaicMediaItem, allowing the
     * first visible cells to reuse decoded images instead of starting from a cold request.
     */
    fun prefetchStartupThumbnails(
        context: Context,
        uris: List<String>,
        maxItems: Int = 9
    ) {
        if (maxItems <= 0 || uris.isEmpty()) return
        val appContext = context.applicationContext
        val loader = Coil.imageLoader(appContext)
        val memoryCache = loader.memoryCache
        uris.asSequence()
            .filter { it.isNotBlank() }
            .distinct()
            .filter { uri -> memoryCache?.get(MemoryCache.Key(mediaThumbnailKey(uri))) == null }
            .take(maxItems)
            .forEach { uri ->
                loader.enqueue(buildThumbnailRequest(appContext, uri))
            }
    }

    fun buildThumbnailRequest(
        context: Context,
        uri: String,
        widthPx: Int = THUMBNAIL_DIMENSION,
        heightPx: Int = THUMBNAIL_DIMENSION,
        useRgb565: Boolean = false
    ): ImageRequest {
        val builder = ImageRequest.Builder(context)
            .data(Uri.parse(uri))
            .size(widthPx, heightPx)
            .precision(Precision.INEXACT)
            // Coil skips crossfade automatically for MEMORY_CACHE hits; a brief 70ms ramp
            // for disk/decode loads snaps thumbnails in crisply without abrupt flicker.
            .crossfade(70)
            .diskCacheKey(mediaThumbnailKey(uri))
            .diskCachePolicy(CachePolicy.ENABLED)
            .memoryCacheKey(mediaThumbnailKey(uri))
            .memoryCachePolicy(CachePolicy.ENABLED)
            .allowHardware(true)
            .allowRgb565(true)

        if (useRgb565) {
            builder.bitmapConfig(Bitmap.Config.RGB_565)
        }
        return builder.build()
    }

    fun buildViewerRequest(
        context: Context,
        uri: String,
        isVideo: Boolean,
        isGif: Boolean = false
    ): ImageRequest {
        val builder = ImageRequest.Builder(context)
            .data(Uri.parse(uri))
            .diskCachePolicy(CachePolicy.ENABLED)
            .memoryCachePolicy(CachePolicy.ENABLED)

        if (isVideo) {
            builder
                .size(THUMBNAIL_DIMENSION, THUMBNAIL_DIMENSION)
                .precision(Precision.INEXACT)
                .crossfade(true)
                .crossfade(150)
                .diskCacheKey(mediaThumbnailKey(uri))
                .memoryCacheKey(mediaThumbnailKey(uri))
        } else if (isGif) {
            val dm = context.resources.displayMetrics
            val maxDim = max(dm.widthPixels, dm.heightPixels).coerceIn(1600, 2560)
            builder
                .size(maxDim, maxDim)
                .precision(Precision.INEXACT)
                .placeholderMemoryCacheKey(mediaThumbnailKey(uri))
                // Animated content uses its own cache identity, separate from still-image decodes.
                .diskCacheKey("${uri}:viewer-gif")
                .memoryCacheKey("${uri}:viewer-gif")
                // Keep animated frames software-backed and do not fade through a static frame.
                .memoryCachePolicy(CachePolicy.READ_ONLY)
                .allowHardware(false)
                .crossfade(false)
        } else {
            val dm = context.resources.displayMetrics
            val maxDim = max(dm.widthPixels, dm.heightPixels).coerceIn(1600, 2560)
            builder
                .size(maxDim, maxDim)
                .precision(Precision.INEXACT)
                .placeholderMemoryCacheKey(mediaThumbnailKey(uri))
                .diskCacheKey("${uri}:viewer-scaled")
                .memoryCacheKey("${uri}:viewer-scaled")
                // The full-resolution drawable must remain available while it is on screen,
                // but it should not be retained in Coil's process-wide memory cache after the
                // viewer closes. READ_ONLY also preserves the small grid thumbnail placeholder.
                .memoryCachePolicy(CachePolicy.READ_ONLY)
                .crossfade(true)
                .crossfade(150)
        }
        return builder.build()
    }
}
