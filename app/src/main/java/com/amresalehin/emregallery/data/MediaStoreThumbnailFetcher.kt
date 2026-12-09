package com.amresalehin.emregallery.data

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
 * Aves-style thumbnail fetcher.
 *
 * Ordinary MediaStore still images use ContentResolver.loadThumbnail directly on Android 10+.
 * Coil's memory cache owns the decoded visible bitmap; we avoid an extra per-image WebP read,
 * bitmap copy, and asynchronous compression pass. Video previews retain Eye's bounded prepared
 * cache because they require embedded-art/first-frame extraction rather than the system image
 * thumbnail service.
 */
class MediaStoreThumbnailFetcher(
    private val context: Context,
    private val uri: Uri,
    private val options: Options
) : Fetcher {

    override suspend fun fetch(): FetchResult? =
        ThumbnailPrewarmManager.withVisibleRequest {
            val widthDim = options.size.width
            val heightDim = options.size.height
            if (widthDim !is Dimension.Pixels || heightDim !is Dimension.Pixels) {
                return@withVisibleRequest null
            }

            val widthPx = widthDim.px.coerceIn(MIN_THUMBNAIL_DIMENSION, MAX_THUMBNAIL_DIMENSION)
            val heightPx = heightDim.px.coerceIn(MIN_THUMBNAIL_DIMENSION, MAX_THUMBNAIL_DIMENSION)
            if (widthDim.px > MAX_REQUEST_DIMENSION || heightDim.px > MAX_REQUEST_DIMENSION) {
                return@withVisibleRequest null
            }

            val isMediaStoreUri = uri.scheme == "content" &&
                (uri.authority == "media" || uri.authority == MediaStore.AUTHORITY)
            val isVideo = VideoThumbnailExtractor.looksLikeVideoUri(uri)

            if (isMediaStoreUri && !isVideo && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                loadNativeStillThumbnail(widthPx, heightPx)?.let { bitmap ->
                    return@withVisibleRequest DrawableResult(
                        drawable = BitmapDrawable(context.resources, bitmap),
                        isSampled = true,
                        dataSource = DataSource.DISK
                    )
                }
            }

            // Fallback for video, older Android releases, and providers that reject the
            // native still-image thumbnail request.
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
                writeAsync = true
            ) ?: return@withVisibleRequest null

            DrawableResult(
                drawable = BitmapDrawable(context.resources, prepared.bitmap),
                isSampled = true,
                dataSource = DataSource.DISK
            )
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