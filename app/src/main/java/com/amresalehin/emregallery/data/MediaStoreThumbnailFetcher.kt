package com.amresalehin.emregallery.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import coil.ImageLoader
import coil.decode.DataSource
import coil.fetch.DrawableResult
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.request.Options
import coil.size.Dimension

/**
 * Coil adapter for prepared local thumbnails. Video previews use embedded artwork or the
 * first video frame; still images use Android's MediaStore thumbnail service. Both are stored
 * in the same prepared-WebP cache.
 */
class MediaStoreThumbnailFetcher(
    private val context: Context,
    private val uri: Uri,
    private val options: Options
) : Fetcher {

    override suspend fun fetch(): FetchResult? =
        ThumbnailPrewarmManager.withVisibleRequest {
            // Stay on Coil's bounded fetcherDispatcher rather than hopping back to unbounded Dispatchers.IO.
            val widthDim = options.size.width
            val heightDim = options.size.height
            if (widthDim !is Dimension.Pixels || heightDim !is Dimension.Pixels) {
                return@withVisibleRequest null
            }

            val widthPx = widthDim.px
            val heightPx = heightDim.px
            if (widthPx > 1024 || heightPx > 1024) return@withVisibleRequest null

            val preferRgb565 = options.config == Bitmap.Config.RGB_565
            val allowHardware = !preferRgb565 &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
                options.config == Bitmap.Config.HARDWARE

            // Decode/validate the prepared cache entry before handing it to Coil. Corrupt WebP
            // entries are removed and regenerated through the media-type-specific simple path.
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

    class Factory(private val context: Context) : Fetcher.Factory<Uri> {
        override fun create(data: Uri, options: Options, imageLoader: ImageLoader): Fetcher? {
            val isMediaStoreUri = data.scheme == "content" &&
                (data.authority == "media" || data.authority == MediaStore.AUTHORITY)
            // MediaStore already covers the main gallery. Avoid an extra MIME-provider
            // lookup on every MediaStore image request while extending recovery to other URIs.
            val isLocalVideoUri = !isMediaStoreUri &&
                data.scheme in setOf("content", "file") &&
                VideoThumbnailExtractor.isVideoUri(context, data)

            // Keep the prepared-thumbnail path for the main gallery and local video URIs.
            if (isMediaStoreUri || isLocalVideoUri) {
                val widthDim = options.size.width
                val heightDim = options.size.height
                if (widthDim is Dimension.Pixels && heightDim is Dimension.Pixels &&
                    widthDim.px <= 1024 && heightDim.px <= 1024
                ) {
                    return MediaStoreThumbnailFetcher(context, data, options)
                }
            }
            return null
        }
    }
}
