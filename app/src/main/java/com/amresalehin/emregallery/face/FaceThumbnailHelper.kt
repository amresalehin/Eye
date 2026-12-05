package com.amresalehin.emregallery.face

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.RectF
import android.net.Uri
import android.util.LruCache
import androidx.exifinterface.media.ExifInterface
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

internal data class FaceCropRectPx(
    val left: Int,
    val top: Int,
    val width: Int,
    val height: Int
)

/**
 * Calculates a bounded crop around a detected face.
 *
 * Square crops are used for circular People avatars so the source image is not stretched
 * to a square. [expansion] is the fraction of the largest face-box dimension added on
 * each side; 0.65 therefore produces a crop about 2.3 times the face-box size.
 */
internal fun calculateFaceCropRectPx(
    imageWidth: Int,
    imageHeight: Int,
    faceLeft: Float,
    faceTop: Float,
    faceRight: Float,
    faceBottom: Float,
    expansion: Float,
    square: Boolean
): FaceCropRectPx? {
    if (imageWidth <= 0 || imageHeight <= 0) return null
    if (
        !faceLeft.isFinite() || !faceTop.isFinite() ||
        !faceRight.isFinite() || !faceBottom.isFinite()
    ) return null

    val safeLeft = faceLeft.coerceIn(0f, imageWidth.toFloat())
    val safeTop = faceTop.coerceIn(0f, imageHeight.toFloat())
    val safeRight = faceRight.coerceIn(0f, imageWidth.toFloat())
    val safeBottom = faceBottom.coerceIn(0f, imageHeight.toFloat())
    val faceWidth = safeRight - safeLeft
    val faceHeight = safeBottom - safeTop
    if (faceWidth < 1f || faceHeight < 1f) return null

    val padding = expansion.coerceIn(0f, 2f)
    if (square) {
        val requestedSide = max(faceWidth, faceHeight) * (1f + 2f * padding)
        val cropSide = ceil(requestedSide)
            .toInt()
            .coerceIn(1, min(imageWidth, imageHeight))
        val centerX = (safeLeft + safeRight) / 2f
        val centerY = (safeTop + safeBottom) / 2f
        val left = floor(centerX - cropSide / 2f)
            .toInt()
            .coerceIn(0, imageWidth - cropSide)
        val top = floor(centerY - cropSide / 2f)
            .toInt()
            .coerceIn(0, imageHeight - cropSide)
        return FaceCropRectPx(left, top, cropSide, cropSide)
    }

    val left = floor(safeLeft - faceWidth * padding)
        .toInt()
        .coerceIn(0, imageWidth - 1)
    val top = floor(safeTop - faceHeight * padding)
        .toInt()
        .coerceIn(0, imageHeight - 1)
    val right = ceil(safeRight + faceWidth * padding)
        .toInt()
        .coerceIn(left + 1, imageWidth)
    val bottom = ceil(safeBottom + faceHeight * padding)
        .toInt()
        .coerceIn(top + 1, imageHeight)
    return FaceCropRectPx(left, top, right - left, bottom - top)
}

object FaceThumbnailHelper {
    // Dynamic cache capacities: Space-Time tradeoff trades memory for zero-lag rendering.
    // Rather than artificially capping at 100 face crops and 8 base images, allocate
    // capacity scaled to the system memory class and only trim when Android requests it.
    private val maxHeapBytes = Runtime.getRuntime().maxMemory()
    private val thumbnailCacheLimit = ((maxHeapBytes / (1024 * 1024)) * 3).toInt().coerceIn(500, 2500)
    private val baseCacheLimit = ((maxHeapBytes / (1024 * 1024)) / 8).toInt().coerceIn(24, 96)

    private val memoryCache = LruCache<String, Bitmap>(thumbnailCacheLimit)

    // Base downsampled image cache to avoid repeated expensive full-res decodes for group photos
    private data class CachedBaseImage(val bitmap: Bitmap, val originalWidth: Int, val originalHeight: Int)
    private val baseImageCache = LruCache<String, CachedBaseImage>(baseCacheLimit)

    fun clearCache() {
        synchronized(memoryCache) { memoryCache.evictAll() }
        synchronized(baseImageCache) { baseImageCache.evictAll() }
    }

    fun trimMemory(level: Int) {
        synchronized(memoryCache) {
            memoryCache.trimToSize(memoryCache.size() / 2)
        }
        synchronized(baseImageCache) {
            baseImageCache.trimToSize(baseImageCache.size() / 2)
        }
    }

    fun invalidate(uri: String) {
        synchronized(baseImageCache) { baseImageCache.remove(uri) }
        synchronized(memoryCache) {
            val snapshot = memoryCache.snapshot()
            for (key in snapshot.keys) {
                if (key.contains(uri)) {
                    memoryCache.remove(key)
                }
            }
        }
    }

    fun getFaceCrop(
        context: Context,
        uri: Uri,
        faceIndex: Int,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID,
        providedBounds: RectF? = null,
        cropExpansion: Float = 0.15f,
        squareCrop: Boolean = false
    ): Bitmap? {
        val normalizedExpansion = cropExpansion.coerceIn(0f, 2f)
        val cacheKey = "${engineId}_${uri}_${faceIndex}_e${normalizedExpansion}_s${squareCrop}"
        synchronized(memoryCache) {
            memoryCache.get(cacheKey)?.let { return it }
        }

        return runCatching {
            val store = FaceClusterStore(context.applicationContext)
            val bounds = providedBounds ?: store.getFaceBounds(uri.toString(), faceIndex, engineId)
            if (bounds == null || bounds.width() < 4f || bounds.height() < 4f) {
                return null
            }

            val cachedBase = getOrDecodeBaseImage(context, uri) ?: return null
            val baseBitmap = cachedBase.bitmap
            val origW = cachedBase.originalWidth
            val origH = cachedBase.originalHeight

            val scaleX = baseBitmap.width.toFloat() / origW.toFloat().coerceAtLeast(1f)
            val scaleY = baseBitmap.height.toFloat() / origH.toFloat().coerceAtLeast(1f)

            val scaledBounds = RectF(
                bounds.left * scaleX,
                bounds.top * scaleY,
                bounds.right * scaleX,
                bounds.bottom * scaleY
            )
            val cropRect = calculateFaceCropRectPx(
                imageWidth = baseBitmap.width,
                imageHeight = baseBitmap.height,
                faceLeft = scaledBounds.left,
                faceTop = scaledBounds.top,
                faceRight = scaledBounds.right,
                faceBottom = scaledBounds.bottom,
                expansion = normalizedExpansion,
                square = squareCrop
            ) ?: return null

            val crop = Bitmap.createBitmap(
                baseBitmap,
                cropRect.left,
                cropRect.top,
                cropRect.width,
                cropRect.height
            )
            val scaled = Bitmap.createScaledBitmap(crop, 128, 128, true)
            if (scaled !== crop) crop.recycle()
            synchronized(memoryCache) {
                memoryCache.put(cacheKey, scaled)
            }
            scaled
        }.getOrNull()
    }

    private fun getOrDecodeBaseImage(context: Context, uri: Uri): CachedBaseImage? {
        val uriKey = uri.toString()
        synchronized(baseImageCache) {
            baseImageCache.get(uriKey)?.let { return it }
        }

        val decoded = FaceImageDecoder.decodeOrientedImage(context, uri, maxDimension = 1280) ?: return null
        val result = CachedBaseImage(decoded.bitmap, decoded.originalWidth, decoded.originalHeight)
        synchronized(baseImageCache) {
            baseImageCache.put(uriKey, result)
        }
        return result
    }
}
