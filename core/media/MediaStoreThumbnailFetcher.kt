package com.amresalehin.emregallery.core.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import android.os.OperationCanceledException
import android.provider.MediaStore
import android.util.Size
import coil.ImageLoader
import coil.decode.DataSource
import coil.fetch.DrawableResult
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.request.Options
import coil.size.Dimension
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers

/**
 * Disk-backed thumbnail fetcher for MediaStore images and local videos.
 *
 * Routes both still images and video previews through [PreparedThumbnailCache] (using
 * asynchronous WebP persistence on first miss) so thumbnails survive Coil RAM eviction,
 * Constellation 3D viewport churn, and app restarts without repeatedly hitting
 * ContentResolver.loadThumbnail IPC or full image re-decodes.
 *
 * Prefetch requests yield to visible cells but still attempt a cache read (and a cheap
 * prepare when the gallery is idle) instead of returning null and forcing Coil to miss.
 */
/**
 * Non-cancellation sentinel thrown when a speculative prefetch yields to an active visible cell.
 * Using a normal exception (rather than CancellationException) prevents Coil's execute() from
 * cancelling parent prefetch workers while still blocking Coil from falling through to
 * ContentUriFetcher and decoding the full-resolution original photo.
 */
internal class PrefetchYieldedException(
    message: String = "Prefetch yielded to active visible thumbnail decode"
) : Exception(message)

class MediaStoreThumbnailFetcher(
    private val context: Context,
    private val uri: Uri,
    private val options: Options
) : Fetcher {

    private val cacheVersion: String
        get() = options.parameters.value<String>(
            com.amresalehin.emregallery.core.media.ThumbnailUtils.PARAM_CACHE_VERSION
        ).orEmpty()

    override suspend fun fetch(): FetchResult? {
        val isPrefetch = options.parameters.value<Boolean>(
            com.amresalehin.emregallery.core.media.ThumbnailUtils.PARAM_IS_PREFETCH
        ) == true
        return if (isPrefetch) {
            // Prefer not to compete with visible cells for decode / IPC bandwidth, but still
            // serve an already-prepared disk entry so startup/scroll prefetch is not a no-op.
            // On a cold prefetch miss while visible cells are active, throw PrefetchYieldedException
            // instead of returning null (which falls through to full-res ContentUriFetcher) or
            // throwing CancellationException (which cancels the caller's coroutine scope).
            if (ThumbnailPrewarmManager.hasActiveVisibleRequests()) {
                fetchPreparedOnly()
                    ?: throw PrefetchYieldedException()
            } else {
                fetchThumbnail(writeAsync = true)
            }
        } else {
            ThumbnailPrewarmManager.withVisibleRequest { fetchThumbnail(writeAsync = true) }
        }
    }

    /**
     * Cache-hit-only path used when a visible request is active. Avoids MediaStore /
     * MediaMetadataRetriever work that would contend with on-screen cells.
     */
    private suspend fun fetchPreparedOnly(): FetchResult? {
        val widthDim = options.size.width
        val heightDim = options.size.height
        if (widthDim !is Dimension.Pixels || heightDim !is Dimension.Pixels) {
            return null
        }
        val widthPx = widthDim.px.coerceIn(MIN_THUMBNAIL_DIMENSION, MAX_THUMBNAIL_DIMENSION)
        val heightPx = heightDim.px.coerceIn(MIN_THUMBNAIL_DIMENSION, MAX_THUMBNAIL_DIMENSION)
        if (widthDim.px > MAX_REQUEST_DIMENSION || heightDim.px > MAX_REQUEST_DIMENSION) {
            return null
        }

        val preferRgb565 = options.config == Bitmap.Config.RGB_565
        val allowHardware = !preferRgb565 &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
            options.config == Bitmap.Config.HARDWARE

        // Single-pass cache-hit-only decode: avoids opening the WebP twice and never
        // triggers MediaStore/MediaMetadataRetriever work while visible cells are decoding.
        val prepared = PreparedThumbnailCache.readPreparedOnly(
            context = context,
            uri = uri,
            widthPx = widthPx,
            heightPx = heightPx,
            allowHardware = allowHardware,
            preferRgb565 = preferRgb565,
            cacheVersion = cacheVersion
        ) ?: return null

        return DrawableResult(
            drawable = BitmapDrawable(context.resources, prepared.bitmap),
            isSampled = true,
            dataSource = DataSource.DISK
        )
    }

    private suspend fun fetchThumbnail(writeAsync: Boolean): FetchResult? {
        val widthDim = options.size.width
        val heightDim = options.size.height
        if (widthDim !is Dimension.Pixels || heightDim !is Dimension.Pixels) {
            return null
        }

        val widthPx = widthDim.px.coerceIn(MIN_THUMBNAIL_DIMENSION, MAX_THUMBNAIL_DIMENSION)
        val heightPx = heightDim.px.coerceIn(MIN_THUMBNAIL_DIMENSION, MAX_THUMBNAIL_DIMENSION)
        if (widthDim.px > MAX_REQUEST_DIMENSION || heightDim.px > MAX_REQUEST_DIMENSION) {
            return null
        }

        // Always check PreparedThumbnailCache first (persistent 420px WebP in filesDir).
        // On a miss, loadOrCreate calls ContentResolver.loadThumbnail / VideoThumbnailExtractor,
        // returns the bitmap immediately, and writes the WebP asynchronously in the background
        // from a *private* snapshot so Coil may recycle the returned bitmap safely.
        val preferRgb565 = options.config == Bitmap.Config.RGB_565
        val allowHardware = !preferRgb565 &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
            options.config == Bitmap.Config.HARDWARE
        val prepared = PreparedThumbnailCache.loadOrCreate(
            context = context,
            uri = uri,
            widthPx = widthPx,
            heightPx = heightPx,
            allowHardware = allowHardware,
            preferRgb565 = preferRgb565,
            writeAsync = writeAsync,
            retainBitmapForCaller = true,
            cacheVersion = cacheVersion
        )
        if (prepared != null) {
            return DrawableResult(
                drawable = BitmapDrawable(context.resources, prepared.bitmap),
                isSampled = true,
                dataSource = DataSource.DISK
            )
        }

        // Final fallback: direct MediaStore thumbnail on Android 10+ if disk cache creation fails.
        val isMediaStoreUri = uri.scheme == "content" &&
            (uri.authority == "media" || uri.authority == MediaStore.AUTHORITY)
        val isVideo = VideoThumbnailExtractor.looksLikeVideoUri(uri)
        if (isMediaStoreUri && !isVideo && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            loadNativeStillThumbnail(widthPx, heightPx)?.let { bitmap ->
                return DrawableResult(
                    drawable = BitmapDrawable(context.resources, bitmap),
                    isSampled = true,
                    dataSource = DataSource.DISK
                )
            }
        }
        return null
    }

    private suspend fun loadNativeStillThumbnail(widthPx: Int, heightPx: Int): Bitmap? {
        val signal = CancellationSignal()
        val job = currentCoroutineContext()[Job]
        val cancellationHandle = job?.invokeOnCompletion { cause ->
            if (cause is CancellationException) signal.cancel()
        }
        return try {
            // Coil invokes this fetcher on its bounded fetcherDispatcher. The provider performs
            // scaled decode and EXIF orientation handling, matching Aves' Android 10+ path.
            context.contentResolver.loadThumbnail(uri, Size(widthPx, heightPx), signal)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (cancelled: OperationCanceledException) {
            throw CancellationException("MediaStore thumbnail request cancelled", cancelled)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            runCatching { android.util.Log.w("MediaStoreThumbnailFetcher", "Suppressed exception: ${e.message}", e) }
            null
        } finally {
            cancellationHandle?.dispose()
        }
    }

    class Factory(private val context: Context) : Fetcher.Factory<Uri> {
        override fun create(data: Uri, options: Options, imageLoader: ImageLoader): Fetcher? {
            val isMediaStoreUri = data.scheme == "content" &&
                (data.authority == "media" || data.authority == MediaStore.AUTHORITY)
            val isLocalVideoUri = !isMediaStoreUri &&
                data.scheme in setOf("content", "file") &&
                VideoThumbnailExtractor.isVideoUri(context, data)

            if (isMediaStoreUri || isLocalVideoUri) {
                val widthDim = options.size.width
                val heightDim = options.size.height
                if (widthDim is Dimension.Pixels && heightDim is Dimension.Pixels &&
                    widthDim.px <= MAX_REQUEST_DIMENSION && heightDim.px <= MAX_REQUEST_DIMENSION
                ) {
                    return MediaStoreThumbnailFetcher(context, data, options)
                }
            }
            return null
        }
    }

    private companion object {
        const val MIN_THUMBNAIL_DIMENSION = 96
        const val MAX_THUMBNAIL_DIMENSION = 512
        const val MAX_REQUEST_DIMENSION = 1024
    }
}
