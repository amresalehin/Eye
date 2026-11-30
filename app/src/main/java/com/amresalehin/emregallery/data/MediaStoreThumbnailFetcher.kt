package com.amresalehin.emregallery.data

import android.content.Context
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.provider.MediaStore
import coil.ImageLoader
import coil.decode.DataSource
import coil.decode.ImageSource
import coil.fetch.DrawableResult
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.fetch.SourceResult
import coil.request.Options
import coil.size.Dimension
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.withContext
import okio.Path.Companion.toOkioPath

/**
 * Coil adapter for Android's MediaStore thumbnail API, backed by the app's prepared-thumbnail
 * disk cache. The first miss loads MediaStore on IO; subsequent visits decode the compact WebP
 * file and don't need to ask MediaStore to generate the same thumbnail again.
 */
class MediaStoreThumbnailFetcher(
    private val context: Context,
    private val uri: Uri,
    private val options: Options
) : Fetcher {

    override suspend fun fetch(): FetchResult? {
        val isPrefetch = options.parameters.value<Boolean>(ThumbnailRequestParameters.IS_PREFETCH) == true
        val requestDispatcher = if (isPrefetch) prefetchDispatcher else Dispatchers.IO

        val loadRequest: suspend () -> FetchResult? = {
            withContext(requestDispatcher) {
                val widthDim = options.size.width
                val heightDim = options.size.height
                if (widthDim !is Dimension.Pixels || heightDim !is Dimension.Pixels) {
                    return@withContext null
                }

                val widthPx = widthDim.px
                val heightPx = heightDim.px
                if (widthPx > 1024 || heightPx > 1024) return@withContext null

                val preparedFile = PreparedThumbnailCache.loadPreparedFileIfPresent(
                    context, uri, widthPx, heightPx
                )
                if (preparedFile != null) {
                    return@withContext SourceResult(
                        source = ImageSource(file = preparedFile.toOkioPath()),
                        mimeType = "image/webp",
                        dataSource = DataSource.DISK
                    )
                }

                val bitmap = PreparedThumbnailCache.loadOrCreateForDisplay(
                    context = context,
                    uri = uri,
                    widthPx = widthPx,
                    heightPx = heightPx,
                    ioDispatcher = requestDispatcher
                ) ?: return@withContext null

                DrawableResult(
                    drawable = BitmapDrawable(context.resources, bitmap),
                    isSampled = true,
                    dataSource = DataSource.DISK
                )
            }
        }

        return if (isPrefetch) {
            ThumbnailPrewarmManager.withPrefetchRequest(loadRequest)
        } else {
            ThumbnailPrewarmManager.withVisibleRequest(loadRequest)
        }
    }

    private companion object {
        // Only one speculative MediaStore decode may run at a time. Visible requests use
        // Dispatchers.IO independently and are never queued behind this prefetch lane.
        @OptIn(ExperimentalCoroutinesApi::class)
        val prefetchDispatcher = Dispatchers.IO.limitedParallelism(1)
    }

    class Factory(private val context: Context) : Fetcher.Factory<Uri> {
        override fun create(data: Uri, options: Options, imageLoader: ImageLoader): Fetcher? {
            if (data.scheme == "content" &&
                (data.authority == "media" || data.authority == MediaStore.AUTHORITY)
            ) {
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
