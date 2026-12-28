package com.amresalehin.emregallery.core.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Minimal video-preview policy:
 * 1. Use artwork embedded in the video container when it exists.
 * 2. Otherwise use the first decodable video frame.
 *
 * The result is a small bitmap for the existing prepared-WebP/Coil cache.
 */
internal object VideoThumbnailExtractor {
    private const val MIN_DIMENSION = 96
    private const val MAX_DIMENSION = 512

    private val videoExtensions = setOf(
        ".3gp", ".asf", ".avi", ".flv", ".m2ts", ".m4v", ".mkv", ".mov",
        ".mp4", ".mpeg", ".mpg", ".mts", ".ogv", ".ts", ".webm", ".wmv"
    )

    internal fun looksLikeVideoUri(uri: Uri): Boolean {
        val path = uri.path.orEmpty().substringBefore('?').substringBefore('#')
        return path.contains("/video/", ignoreCase = true) ||
            videoExtensions.any { path.endsWith(it, ignoreCase = true) }
    }

    fun isVideoUri(context: Context, uri: Uri): Boolean {
        if (looksLikeVideoUri(uri)) return true

        // Avoid a MIME-provider lookup for ordinary MediaStore image rows.
        if (uri.authority == "media") return false

        val mimeType = runCatching { context.contentResolver.getType(uri) }.getOrNull()
        return mimeType?.startsWith("video/", ignoreCase = true) == true
    }

    suspend fun extract(
        context: Context,
        uri: Uri,
        widthPx: Int,
        heightPx: Int
    ): Bitmap? = withContext(Dispatchers.IO) {
        val targetWidth = widthPx.coerceIn(MIN_DIMENSION, MAX_DIMENSION)
        val targetHeight = heightPx.coerceIn(MIN_DIMENSION, MAX_DIMENSION)

        // Android 10+ fast path: MediaStore.loadThumbnail uses the system thumbnail provider
        // and chooses a representative non-black frame without spinning up MediaMetadataRetriever.
        val isMediaStoreUri = uri.scheme == "content" &&
            (uri.authority == "media" || uri.authority == android.provider.MediaStore.AUTHORITY)
        if (isMediaStoreUri && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val signal = android.os.CancellationSignal()
            val job = kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]
            val handle = job?.invokeOnCompletion { cause ->
                if (cause is CancellationException) signal.cancel()
            }
            val nativeThumb = try {
                context.applicationContext.contentResolver.loadThumbnail(
                    uri,
                    android.util.Size(targetWidth, targetHeight),
                    signal
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (cancelled: android.os.OperationCanceledException) {
                throw CancellationException("Video thumbnail cancelled", cancelled)
            } catch (_: Exception) {
                null
            } finally {
                handle?.dispose()
            }
            if (nativeThumb != null && nativeThumb.width > 0 && nativeThumb.height > 0) {
                return@withContext scaleToFit(nativeThumb, targetWidth, targetHeight)
            }
        }

        val retriever = MediaMetadataRetriever()

        try {
            if (uri.scheme.equals("file", ignoreCase = true)) {
                retriever.setDataSource(uri.path ?: return@withContext null)
            } else {
                retriever.setDataSource(context.applicationContext, uri)
            }

            // Prefer a real embedded poster/cover image over an arbitrary video frame.
            val embeddedBytes = runCatching { retriever.embeddedPicture }.getOrNull()
            if (embeddedBytes != null) {
                decodeEmbeddedPicture(embeddedBytes, targetWidth, targetHeight)?.let {
                    return@withContext it
                }
            }

            // Prefer a frame ~1s in to avoid black fade-in frames at t=0, falling back to 0L.
            val durationMs = runCatching {
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            }.getOrNull() ?: 0L
            val targetTimeUs = if (durationMs > 1500L) 1_000_000L else 0L

            fun fetchFrameAt(timeUs: Long): Bitmap? =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                    retriever.getScaledFrameAtTime(
                        timeUs,
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                        targetWidth,
                        targetHeight
                    )
                } else {
                    retriever.getFrameAtTime(
                        timeUs,
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC
                    )
                }

            val frame = fetchFrameAt(targetTimeUs)
                ?: (if (targetTimeUs != 0L) fetchFrameAt(0L) else null)
                ?: return@withContext null

            scaleToFit(frame, targetWidth, targetHeight)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            runCatching { android.util.Log.w("VideoThumbnailExtractor", "Suppressed exception: ${e.message}", e) }
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun decodeEmbeddedPicture(
        bytes: ByteArray,
        targetWidth: Int,
        targetHeight: Int
    ): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val targetMax = maxOf(targetWidth, targetHeight)
        var sampleSize = 1
        while (
            maxOf(bounds.outWidth / sampleSize, bounds.outHeight / sampleSize) > targetMax * 2
        ) {
            sampleSize *= 2
        }

        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
        return scaleToFit(bitmap, targetWidth, targetHeight)
    }

    private fun scaleToFit(
        bitmap: Bitmap,
        targetWidth: Int,
        targetHeight: Int
    ): Bitmap? {
        if (bitmap.width <= 0 || bitmap.height <= 0) {
            bitmap.recycle()
            return null
        }

        val scale = minOf(
            1f,
            targetWidth.toFloat() / bitmap.width,
            targetHeight.toFloat() / bitmap.height
        )
        if (scale >= 1f) return bitmap

        val scaled = Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * scale).toInt().coerceAtLeast(1),
            (bitmap.height * scale).toInt().coerceAtLeast(1),
            true
        )
        if (scaled !== bitmap) bitmap.recycle()
        return scaled
    }
}
