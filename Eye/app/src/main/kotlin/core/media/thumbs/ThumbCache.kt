package com.amresalehin.emregallery.core.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import coil.Coil
import coil.decode.GifDecoder
import coil.decode.ImageDecoderDecoder
import coil.memory.MemoryCache
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Size
import com.amresalehin.emregallery.people.data.FaceThumbnailFetcher
import com.amresalehin.emregallery.people.data.FaceThumbnailRequest
import com.amresalehin.emregallery.people.engine.YoloFaceConstants
import kotlin.math.max

/**
 * Common thumbnail and image caching utilities for Emre.
 * Unifies cache keys across all screens (Home, Albums, People, Favourites, Bin, Archive, Search)
 * so thumbnails and face crops are cached once in Coil's shared ImageLoader, shared instantly
 * across screens, and used as zero-latency placeholders when expanding the fullscreen media viewer.
 */
object ThumbnailUtils {
    const val THUMBNAIL_DIMENSION = 420
    const val FACE_THUMBNAIL_DIMENSION = FaceThumbnailFetcher.CROP_SIZE
    const val PARAM_IS_PREFETCH = "emre_is_prefetch"
    const val PARAM_CACHE_VERSION = "emre_cache_version"

    fun thumbnailVersionToken(item: com.amresalehin.emregallery.core.catalog.MediaItem): String =
        if (item.isVideo) {
            "${item.dateModifiedSeconds}_${item.sizeBytes}_${item.durationMillis}"
        } else {
            "${item.dateModifiedSeconds}_${item.sizeBytes}"
        }

    fun mediaThumbnailKey(uri: String, cacheVersion: String = ""): String =
        if (cacheVersion.isBlank()) "${uri}_thumb" else "${uri}_${cacheVersion}_thumb"
    fun previewThumbnailKey(uri: String): String = "${uri}_thumb_preview"

    fun faceThumbnailKey(
        mediaUri: String,
        faceIndex: Int,
        engineId: String = YoloFaceConstants.ENGINE_ID,
        bounds: RectF? = null,
        cropExpansion: Float = FaceThumbnailFetcher.DEFAULT_AVATAR_CROP_EXPANSION,
        squareCrop: Boolean = true
    ): String = FaceThumbnailFetcher.buildCacheKey(
        uriString = mediaUri,
        faceIndex = faceIndex,
        engineId = engineId,
        bounds = bounds,
        cropExpansion = cropExpansion,
        squareCrop = squareCrop
    )

    fun isThumbnailInMemoryCache(context: Context, uri: String, cacheVersion: String = ""): Boolean {
        if (uri.isBlank()) return false
        val cache = Coil.imageLoader(context.applicationContext).memoryCache ?: return false
        return cache[MemoryCache.Key(mediaThumbnailKey(uri, cacheVersion))] != null
    }

    fun isFaceThumbnailInMemoryCache(
        context: Context,
        mediaUri: String,
        faceIndex: Int,
        engineId: String = YoloFaceConstants.ENGINE_ID,
        bounds: RectF? = null,
        cropExpansion: Float = FaceThumbnailFetcher.DEFAULT_AVATAR_CROP_EXPANSION,
        squareCrop: Boolean = true
    ): Boolean {
        if (mediaUri.isBlank()) return false
        val cache = Coil.imageLoader(context.applicationContext).memoryCache ?: return false
        val key = faceThumbnailKey(
            mediaUri = mediaUri,
            faceIndex = faceIndex,
            engineId = engineId,
            bounds = bounds,
            cropExpansion = cropExpansion,
            squareCrop = squareCrop
        )
        return cache[MemoryCache.Key(key)] != null
    }

    /**
     * Builds a Coil [ImageRequest] for a face crop using the app's unified Coil pipeline
     * (shared RAM cache, shared DiskCache, and [PreparedThumbnailCache]-backed fetching).
     */
    fun buildFaceThumbnailRequest(
        context: Context,
        mediaUri: String,
        faceIndex: Int,
        engineId: String = YoloFaceConstants.ENGINE_ID,
        bounds: RectF? = null,
        cropExpansion: Float = FaceThumbnailFetcher.DEFAULT_AVATAR_CROP_EXPANSION,
        squareCrop: Boolean = true,
        sizePx: Int = FACE_THUMBNAIL_DIMENSION
    ): ImageRequest {
        val validBounds = bounds?.takeIf {
            it.left.isFinite() && it.top.isFinite() && it.right.isFinite() && it.bottom.isFinite() &&
                it.right > it.left && it.bottom > it.top
        }
        val requestCacheKey = faceThumbnailKey(
            mediaUri = mediaUri,
            faceIndex = faceIndex,
            engineId = engineId,
            bounds = validBounds,
            cropExpansion = cropExpansion,
            squareCrop = squareCrop
        )
        val model = FaceThumbnailRequest.from(
            mediaUri = mediaUri,
            faceIndex = faceIndex,
            engineId = engineId,
            bounds = validBounds,
            cropExpansion = cropExpansion,
            squareCrop = squareCrop
        )
        return ImageRequest.Builder(context.applicationContext)
            .data(model)
            .size(sizePx, sizePx)
            .precision(Precision.INEXACT)
            .crossfade(false)
            .placeholderMemoryCacheKey(requestCacheKey)
            .memoryCacheKey(requestCacheKey)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .allowHardware(true)
            .allowRgb565(true)
            .build()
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

    /**
     * Version-aware startup prefetch matching [MosaicMediaItem]'s exact RAM/disk cache keys.
     */
    fun prefetchStartupMediaThumbnails(
        context: Context,
        items: List<com.amresalehin.emregallery.core.catalog.MediaItem>,
        maxItems: Int = 18
    ) {
        if (maxItems <= 0 || items.isEmpty()) return
        val appContext = context.applicationContext
        val loader = Coil.imageLoader(appContext)
        val memoryCache = loader.memoryCache
        items.asSequence()
            .filter { it.uri.isNotBlank() }
            .distinctBy { it.uri }
            .map { item -> item to thumbnailVersionToken(item) }
            .filter { (item, version) ->
                memoryCache?.get(MemoryCache.Key(mediaThumbnailKey(item.uri, version))) == null
            }
            .take(maxItems)
            .forEach { (item, version) ->
                loader.enqueue(buildThumbnailRequest(appContext, item.uri, cacheVersion = version))
            }
    }

    fun buildThumbnailRequest(
        context: Context,
        uri: String,
        widthPx: Int = THUMBNAIL_DIMENSION,
        heightPx: Int = THUMBNAIL_DIMENSION,
        useRgb565: Boolean = true,
        cacheKey: String? = null,
        isPrefetch: Boolean = false,
        cacheVersion: String = ""
    ): ImageRequest {
        // Normalize ordinary grid/card/constellation sizes (160..420px) to a single unified
        // THUMBNAIL_DIMENSION so screens requesting 200px, 240px, and 420px share the exact
        // same Coil memory cache entry without size-mismatch rejections or refetches.
        val largest = max(widthPx, heightPx)
        val normalizedW = if (cacheKey == null && largest in 160..THUMBNAIL_DIMENSION) THUMBNAIL_DIMENSION else widthPx
        val normalizedH = if (cacheKey == null && largest in 160..THUMBNAIL_DIMENSION) THUMBNAIL_DIMENSION else heightPx
        val requestCacheKey = cacheKey ?: mediaThumbnailKey(uri, cacheVersion)
        val builder = ImageRequest.Builder(context.applicationContext)
            .data(Uri.parse(uri))
            .size(normalizedW, normalizedH)
            .precision(Precision.INEXACT)
            // Disable crossfade so decoded thumbnails snap in with zero GPU animation frames.
            .crossfade(false)
            .placeholderMemoryCacheKey(requestCacheKey)
            // PreparedThumbnailCache owns persistent disk caching for MediaStore thumbnails;
            // disable Coil's separate disk cache so fallback paths never store duplicate copies.
            .diskCachePolicy(CachePolicy.DISABLED)
            .memoryCacheKey(requestCacheKey)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .allowHardware(true)
            .allowRgb565(true)

        if (isPrefetch) {
            builder.setParameter(PARAM_IS_PREFETCH, true, memoryCacheKey = null)
        }
        if (cacheVersion.isNotBlank()) {
            // mediaThumbnailKey() already encodes cacheVersion into the primary key string;
            // keep extras empty so placeholderMemoryCacheKey(gridThumbKey) hits RAM cache cleanly.
            builder.setParameter(PARAM_CACHE_VERSION, cacheVersion, memoryCacheKey = null)
        }
        // On Android 9+ allow Coil's HARDWARE bitmap path (avoiding software decode + GPU upload);
        // keep explicit RGB_565 only on older API levels.
        if (useRgb565 && Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            builder.bitmapConfig(Bitmap.Config.RGB_565)
        }
        return builder.build()
    }

    fun buildViewerRequest(
        context: Context,
        uri: String,
        isVideo: Boolean,
        isGif: Boolean = false,
        cacheVersion: String = ""
    ): ImageRequest {
        val gridThumbKey = mediaThumbnailKey(uri, cacheVersion)
        val builder = ImageRequest.Builder(context)
            .data(Uri.parse(uri))
            .diskCachePolicy(CachePolicy.ENABLED)
            .memoryCachePolicy(CachePolicy.ENABLED)

        if (isVideo) {
            builder
                .size(THUMBNAIL_DIMENSION, THUMBNAIL_DIMENSION)
                .precision(Precision.INEXACT)
                .crossfade(false)
                .placeholderMemoryCacheKey(gridThumbKey)
                .diskCachePolicy(CachePolicy.DISABLED)
                .memoryCacheKey(gridThumbKey)
            if (cacheVersion.isNotBlank()) {
                builder.setParameter(PARAM_CACHE_VERSION, cacheVersion, memoryCacheKey = null)
            }
        } else if (isGif) {
            val isRemote = uri.startsWith("http://", ignoreCase = true) || uri.startsWith("https://", ignoreCase = true)
            builder
                .size(Size.ORIGINAL)
                .placeholderMemoryCacheKey(gridThumbKey)
                // Animated content uses its own cache identity, separate from still-image decodes.
                .diskCacheKey("${uri}:viewer-gif")
                .diskCachePolicy(if (isRemote) CachePolicy.ENABLED else CachePolicy.DISABLED)
                .memoryCacheKey("${uri}:viewer-gif")
                // Keep animated frames software-backed, full ARGB_8888, uncached in RAM, and looping.
                .memoryCachePolicy(CachePolicy.DISABLED)
                .bitmapConfig(Bitmap.Config.ARGB_8888)
                .allowRgb565(false)
                .allowHardware(false)
                .crossfade(false)
                .setParameter(COIL_REPEAT_COUNT_KEY, REPEAT_INFINITE)
        } else {
            val dm = context.resources.displayMetrics
            val maxDim = max(dm.widthPixels, dm.heightPixels).coerceIn(1600, 2560)
            builder
                .size(maxDim, maxDim)
                .precision(Precision.INEXACT)
                .placeholderMemoryCacheKey(gridThumbKey)
                .diskCacheKey("${uri}:viewer-scaled")
                .memoryCacheKey("${uri}:viewer-scaled")
                // Keep recently viewed and prefetched viewer images in Coil's bounded RAM cache
                // so opening and swiping between photos renders sharp frames immediately without
                // falling back to a blurry grid thumbnail or a 150ms crossfade.
                .memoryCachePolicy(CachePolicy.ENABLED)
                .crossfade(false)
        }
        return builder.build()
    }

    /**
     * Dedicated Coil request for decoding animated GIFs in [ViewerGifPlayer].
     * Uses [Size.ORIGINAL] so [com.amresalehin.emregallery.data.MediaStoreThumbnailFetcher]
     * is always bypassed and partial-frame scaling artifacts are avoided.
     */
    fun buildAnimatedDecodeRequest(
        context: Context,
        uri: String,
        preferSoftwareGifDecoder: Boolean = false
    ): ImageRequest {
        val decoderFactory = if (!preferSoftwareGifDecoder && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            ImageDecoderDecoder.Factory(enforceMinimumFrameDelay = true)
        } else {
            GifDecoder.Factory(enforceMinimumFrameDelay = true)
        }
        val isRemote = uri.startsWith("http://", ignoreCase = true) || uri.startsWith("https://", ignoreCase = true)
        return ImageRequest.Builder(context)
            .data(Uri.parse(uri))
            .size(Size.ORIGINAL)
            .decoderFactory(decoderFactory)
            .diskCacheKey("${uri}:viewer-gif")
            .diskCachePolicy(if (isRemote) CachePolicy.ENABLED else CachePolicy.DISABLED)
            .memoryCachePolicy(CachePolicy.DISABLED)
            .bitmapConfig(Bitmap.Config.ARGB_8888)
            .allowRgb565(false)
            .allowHardware(false)
            .crossfade(false)
            .setParameter(COIL_REPEAT_COUNT_KEY, REPEAT_INFINITE)
            .build()
    }

    fun viewerScaledKey(uri: String): String = "${uri}:viewer-scaled"

    /**
     * Eagerly decode the current viewer image and its immediate neighbors into Coil's RAM cache
     * so opening a photo and swiping left/right display crisp full-resolution images immediately.
     */
    fun prefetchViewerItems(
        context: Context,
        items: List<com.amresalehin.emregallery.core.catalog.MediaItem>,
        centerIndex: Int,
        radius: Int = 2
    ) {
        if (items.isEmpty() || centerIndex !in items.indices) return
        val appContext = context.applicationContext
        val loader = Coil.imageLoader(appContext)
        val memoryCache = loader.memoryCache
        val orderedOffsets = buildList {
            add(0)
            for (d in 1..radius) {
                add(d)
                add(-d)
            }
        }
        for (offset in orderedOffsets) {
            val idx = centerIndex + offset
            if (idx !in items.indices) continue
            val candidate = items[idx]
            if (candidate.isVideo || candidate.uri.isBlank()) continue
            if (com.amresalehin.emregallery.core.media.MediaClassifier.isGif(candidate)) continue
            if (memoryCache?.get(MemoryCache.Key(viewerScaledKey(candidate.uri))) != null) continue
            loader.enqueue(
                buildViewerRequest(
                    context = appContext,
                    uri = candidate.uri,
                    isVideo = false,
                    isGif = false,
                    cacheVersion = thumbnailVersionToken(candidate)
                )
            )
        }
    }

    private const val COIL_REPEAT_COUNT_KEY = "coil#repeat_count"
    private const val REPEAT_INFINITE = -1
}
