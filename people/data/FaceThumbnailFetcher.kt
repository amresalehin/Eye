package com.amresalehin.emregallery.people.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.util.LruCache
import coil.ImageLoader
import coil.decode.DataSource
import coil.fetch.DrawableResult
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.key.Keyer
import coil.request.Options
import com.amresalehin.emregallery.people.engine.FaceImageDecoder
import com.amresalehin.emregallery.people.engine.YoloFaceConstants
import java.io.File
import java.security.MessageDigest
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class FaceThumbnailRequest(
    val mediaUri: String,
    val faceIndex: Int,
    val engineId: String = YoloFaceConstants.ENGINE_ID,
    val bounds: RectF? = null,
    val cropExpansion: Float = FaceThumbnailFetcher.DEFAULT_AVATAR_CROP_EXPANSION,
    val squareCrop: Boolean = true
) {
    companion object {
        fun from(
            mediaUri: String,
            faceIndex: Int,
            engineId: String = YoloFaceConstants.ENGINE_ID,
            bounds: RectF? = null,
            cropExpansion: Float = FaceThumbnailFetcher.DEFAULT_AVATAR_CROP_EXPANSION,
            squareCrop: Boolean = true
        ): FaceThumbnailRequest = FaceThumbnailRequest(mediaUri, faceIndex, engineId, bounds, cropExpansion, squareCrop)
    }
}

class FaceThumbnailKeyer : Keyer<FaceThumbnailRequest> {
    override fun key(data: FaceThumbnailRequest, options: Options): String =
        FaceThumbnailFetcher.buildCacheKey(data.mediaUri, data.faceIndex, data.engineId, data.bounds, data.cropExpansion)
}

/**
 * Lean Coil fetcher that crops and disk-caches square face avatars.
 */
class FaceThumbnailFetcher(
    private val context: Context,
    private val request: FaceThumbnailRequest
) : Fetcher {

    override suspend fun fetch(): FetchResult? {
        val cacheKey = buildCacheKey(request.mediaUri, request.faceIndex, request.engineId, request.bounds, request.cropExpansion, request.squareCrop)
        avatarMemoryCache.get(cacheKey)?.takeIf { !it.isRecycled }?.let { memBmp ->
            return DrawableResult(
                drawable = BitmapDrawable(context.resources, memBmp),
                isSampled = true,
                dataSource = DataSource.MEMORY
            )
        }

        val cacheFile = diskCacheFile(context, cacheKey)
        if (cacheFile.exists() && cacheFile.length() > 0L) {
            val cached = try {
                android.graphics.BitmapFactory.decodeFile(
                    cacheFile.absolutePath,
                    android.graphics.BitmapFactory.Options().apply {
                        inPreferredConfig = Bitmap.Config.RGB_565
                    }
                )
            } catch (_: Throwable) {
                avatarMemoryCache.evictAll()
                null
            }
            if (cached != null && !cached.isRecycled) {
                avatarMemoryCache.put(cacheKey, cached)
                return DrawableResult(
                    drawable = BitmapDrawable(context.resources, cached),
                    isSampled = true,
                    dataSource = DataSource.DISK
                )
            } else {
                runCatching { cacheFile.delete() }
            }
        }

        val box = runCatching { request.bounds ?: resolveBounds(context, request) }.getOrNull() ?: return null
        val decoded = try {
            FaceImageDecoder.decodeOrientedImage(context, Uri.parse(request.mediaUri), maxDimension = 512)
        } catch (_: Throwable) {
            avatarMemoryCache.evictAll()
            null
        } ?: return null
        val cropped = try {
            cropSquareFace(decoded.bitmap, box, request.cropExpansion, CROP_SIZE)
        } catch (_: Throwable) {
            avatarMemoryCache.evictAll()
            null
        } finally {
            if (!decoded.bitmap.isRecycled) decoded.bitmap.recycle()
        } ?: return null

        if (!cropped.isRecycled) {
            avatarMemoryCache.put(cacheKey, cropped)
        }
        runCatching {
            cacheFile.parentFile?.mkdirs()
            val tmp = File(cacheFile.parentFile, "${cacheFile.name}.tmp")
            tmp.outputStream().use { out -> cropped.compress(Bitmap.CompressFormat.JPEG, 88, out) }
            if (!tmp.renameTo(cacheFile)) tmp.delete()
        }

        return DrawableResult(
            drawable = BitmapDrawable(context.resources, cropped),
            isSampled = true,
            dataSource = DataSource.DISK
        )
    }

    class Factory(private val context: Context) : Fetcher.Factory<FaceThumbnailRequest> {
        override fun create(data: FaceThumbnailRequest, options: Options, imageLoader: ImageLoader): Fetcher =
            FaceThumbnailFetcher(context.applicationContext, data)
    }

    companion object {
        const val CROP_SIZE = 256
        const val DEFAULT_AVATAR_CROP_EXPANSION = 1.65f
        private const val CACHE_DIR_NAME = "face_thumbs"

        private val boundsCache = LruCache<String, RectF>(512)
        private val avatarMemoryCache = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
            override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount.coerceAtLeast(1)
        }

        fun buildCacheKey(
            uriString: String,
            faceIndex: Int,
            engineId: String = YoloFaceConstants.ENGINE_ID,
            bounds: RectF? = null,
            cropExpansion: Float = DEFAULT_AVATAR_CROP_EXPANSION,
            squareCrop: Boolean = true
        ): String {
            val bKey = if (bounds != null) {
                "${(bounds.left * 1000).roundToInt()}_${(bounds.top * 1000).roundToInt()}_${(bounds.right * 1000).roundToInt()}_${(bounds.bottom * 1000).roundToInt()}"
            } else {
                "db"
            }
            return "face:$engineId:$uriString#$faceIndex:$bKey:${(cropExpansion * 100).roundToInt()}:${if (squareCrop) 1 else 0}"
        }

        fun clearMetadataCache() {
            boundsCache.evictAll()
            avatarMemoryCache.evictAll()
        }

        fun trimMemory(level: Int) {
            if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
                boundsCache.evictAll()
            avatarMemoryCache.evictAll()
            }
        }

        fun clearAll(context: Context) {
            boundsCache.evictAll()
            avatarMemoryCache.evictAll()
            File(context.noBackupFilesDir, CACHE_DIR_NAME).deleteRecursively()
            File(context.cacheDir, CACHE_DIR_NAME).deleteRecursively()
        }

        private fun resolveBounds(context: Context, req: FaceThumbnailRequest): RectF? {
            val key = "${req.engineId}:${req.mediaUri}#${req.faceIndex}"
            boundsCache.get(key)?.let { return it }
            val face = FaceClusterStore.getInstance(context).getFace(req.mediaUri, req.faceIndex, req.engineId) ?: return null
            val rect = RectF(face.boxLeft, face.boxTop, face.boxRight, face.boxBottom)
            boundsCache.put(key, rect)
            return rect
        }

        private fun diskCacheFile(context: Context, key: String): File {
            val hash = MessageDigest.getInstance("SHA-256").digest(key.toByteArray())
                .take(12).joinToString("") { "%02x".format(it) }
            val persistentFile = File(File(context.noBackupFilesDir, CACHE_DIR_NAME), "$hash.jpg")
            if (persistentFile.exists()) return persistentFile
            val legacyFile = File(File(context.cacheDir, CACHE_DIR_NAME), "$hash.jpg")
            if (legacyFile.exists()) return legacyFile
            return persistentFile
        }

        internal fun cropSquareFace(source: Bitmap, normBox: RectF, expansion: Float, targetSize: Int): Bitmap? {
            val w = source.width.toFloat()
            val h = source.height.toFloat()
            if (w <= 0f || h <= 0f) return null
            val cx = ((normBox.left + normBox.right) * 0.5f) * w
            val cy = ((normBox.top + normBox.bottom) * 0.5f) * h
            val boxW = max(1f, (normBox.right - normBox.left) * w)
            val boxH = max(1f, (normBox.bottom - normBox.top) * h)
            val side = min(min(w, h), max(boxW, boxH) * expansion.coerceIn(1.0f, 3.0f))
            val left = (cx - side / 2f).coerceIn(0f, max(0f, w - side)).roundToInt()
            val top = (cy - side / 2f).coerceIn(0f, max(0f, h - side)).roundToInt()
            val cropW = side.roundToInt().coerceIn(1, source.width - left)
            val cropH = side.roundToInt().coerceIn(1, source.height - top)
            val crop = Bitmap.createBitmap(source, left, top, cropW, cropH)
            return if (cropW == targetSize && cropH == targetSize) {
                crop
            } else {
                Bitmap.createScaledBitmap(crop, targetSize, targetSize, true).also { scaled ->
                    if (scaled !== crop && !crop.isRecycled) crop.recycle()
                }
            }
        }
    }
}
