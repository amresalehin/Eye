package com.amresalehin.emregallery.face

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.RectF
import android.net.Uri
import android.util.LruCache
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore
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

/**
 * Shared face-thumbnail pipeline.
 *
 * Memory caches are byte-weighted, generated crops survive process restarts in a bounded
 * private disk cache, identical crop requests share one decode, and source images are
 * decoded only once per URI at a time. The decode semaphore limits simultaneous expensive
 * work so a fast fling cannot start an unbounded number of full image decodes.
 */
object FaceThumbnailHelper {
    private const val CROP_SIZE = 128
    private const val CACHE_VERSION = 3
    private const val DISK_CACHE_DIRECTORY = "face-thumbnails-v3"
    private const val MAX_DISK_CACHE_BYTES = 96L * 1024L * 1024L
    private const val MAX_CONCURRENT_DECODES = 2

    private val maxHeapBytes = Runtime.getRuntime().maxMemory()
    private val thumbnailCacheLimitKb = ((maxHeapBytes / 1024L) * 0.045)
        .toInt()
        .coerceIn(3 * 1024, 12 * 1024)
    private val baseCacheLimitKb = ((maxHeapBytes / 1024L) * 0.06)
        .toInt()
        .coerceIn(4 * 1024, 16 * 1024)

    private val memoryCache = object : LruCache<String, Bitmap>(thumbnailCacheLimitKb) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            (value.allocationByteCount / 1024).coerceAtLeast(1)
    }

    private data class CachedBaseImage(
        val bitmap: Bitmap,
        val originalWidth: Int,
        val originalHeight: Int
    )

    private val baseImageCache = object : LruCache<String, CachedBaseImage>(baseCacheLimitKb) {
        override fun sizeOf(key: String, value: CachedBaseImage): Int =
            (value.bitmap.allocationByteCount / 1024).coerceAtLeast(1)
    }

    private val cropLocks = ConcurrentHashMap<String, Any>()
    private val baseImageLocks = ConcurrentHashMap<String, Any>()
    private val decodeSemaphore = Semaphore(MAX_CONCURRENT_DECODES)
    private val diskCacheLock = Any()

    private var diskCacheDirectory: File? = null
    private var diskWritesSinceTrim = 0

    /** Clears only decoded memory. Persisted crops are intentionally retained. */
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

    /** Invalidates both decoded and persisted crops associated with a source media URI. */
    fun invalidate(uri: String) {
        synchronized(baseImageCache) { baseImageCache.remove(uri) }
        synchronized(memoryCache) {
            memoryCache.snapshot().keys
                .filter { it.contains(uri) }
                .forEach(memoryCache::remove)
        }

        val directory = synchronized(diskCacheLock) { diskCacheDirectory }
        if (directory != null) {
            val prefix = "${sha256(uri)}_"
            synchronized(diskCacheLock) {
                directory.listFiles()
                    ?.filter { it.isFile && it.name.startsWith(prefix) }
                    ?.forEach(File::delete)
            }
        }
    }

    /**
     * Must be called from a background dispatcher. Existing callers already invoke this
     * from Dispatchers.IO. A bounded semaphore prevents a burst of visible grid items from
     * decoding many large source photos simultaneously.
     */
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
        val uriString = uri.toString()
        val boundsKey = providedBounds?.let { bounds ->
            listOf(bounds.left, bounds.top, bounds.right, bounds.bottom)
                .joinToString("_") { it.toBits().toString(16) }
        } ?: "database-bounds"
        val cacheKey = "$CACHE_VERSION|$engineId|$uriString|$faceIndex|$normalizedExpansion|$squareCrop|$boundsKey"

        synchronized(memoryCache) {
            memoryCache.get(cacheKey)?.let { return it }
        }

        val diskFile = diskCacheFile(context, uriString, cacheKey)
        readDiskCache(diskFile)?.let { cached ->
            synchronized(memoryCache) { memoryCache.put(cacheKey, cached) }
            return cached
        }

        val cropLock = cropLocks.computeIfAbsent(cacheKey) { Any() }
        return try {
            synchronized(cropLock) {
                val inMemory = synchronized(memoryCache) { memoryCache.get(cacheKey) }
                if (inMemory != null) return@synchronized inMemory

                readDiskCache(diskFile)?.let { cached ->
                    synchronized(memoryCache) { memoryCache.put(cacheKey, cached) }
                    return@synchronized cached
                }

                val acquired = try {
                    decodeSemaphore.acquire()
                    true
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    false
                }
                if (!acquired) return@synchronized null

                try {
                    val bounds = providedBounds
                        ?: FaceClusterStore(context.applicationContext)
                            .getFaceBounds(uriString, faceIndex, engineId)
                    if (bounds == null || bounds.width() < 4f || bounds.height() < 4f) {
                        return@synchronized null
                    }

                    val cachedBase = getOrDecodeBaseImage(context, uri) ?: return@synchronized null
                    val baseBitmap = cachedBase.bitmap
                    val scaleX = baseBitmap.width.toFloat() /
                        cachedBase.originalWidth.toFloat().coerceAtLeast(1f)
                    val scaleY = baseBitmap.height.toFloat() /
                        cachedBase.originalHeight.toFloat().coerceAtLeast(1f)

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
                    ) ?: return@synchronized null

                    val crop = Bitmap.createBitmap(
                        baseBitmap,
                        cropRect.left,
                        cropRect.top,
                        cropRect.width,
                        cropRect.height
                    )
                    val scaled = Bitmap.createScaledBitmap(crop, CROP_SIZE, CROP_SIZE, true)
                    if (scaled !== crop) crop.recycle()

                    synchronized(memoryCache) { memoryCache.put(cacheKey, scaled) }
                    writeDiskCache(diskFile, scaled)
                    scaled
                } finally {
                    decodeSemaphore.release()
                }
            }
        } finally {
            cropLocks.remove(cacheKey, cropLock)
        }
    }

    private fun getOrDecodeBaseImage(context: Context, uri: Uri): CachedBaseImage? {
        val uriKey = uri.toString()
        synchronized(baseImageCache) {
            baseImageCache.get(uriKey)?.let { return it }
        }

        val lock = baseImageLocks.computeIfAbsent(uriKey) { Any() }
        return try {
            synchronized(lock) {
                val cached = synchronized(baseImageCache) { baseImageCache.get(uriKey) }
                if (cached != null) return@synchronized cached

                val decoded = FaceImageDecoder.decodeOrientedImage(
                    context,
                    uri,
                    maxDimension = 1280
                ) ?: return@synchronized null

                val result = CachedBaseImage(
                    bitmap = decoded.bitmap,
                    originalWidth = decoded.originalWidth,
                    originalHeight = decoded.originalHeight
                )
                synchronized(baseImageCache) { baseImageCache.put(uriKey, result) }
                result
            }
        } finally {
            baseImageLocks.remove(uriKey, lock)
        }
    }

    private fun diskCacheFile(context: Context, uri: String, cacheKey: String): File? {
        val directory = ensureDiskCacheDirectory(context) ?: return null
        return File(directory, "${sha256(uri)}_${sha256(cacheKey)}.webp")
    }

    private fun ensureDiskCacheDirectory(context: Context): File? = runCatching {
        synchronized(diskCacheLock) {
            diskCacheDirectory?.takeIf(File::isDirectory)?.let { return@synchronized it }

            val directory = File(context.filesDir, DISK_CACHE_DIRECTORY)
            if (!directory.exists() && !directory.mkdirs()) return@synchronized null
            diskCacheDirectory = directory
            pruneDiskCache(directory)
            directory
        }
    }.getOrNull()

    private fun readDiskCache(file: File?): Bitmap? {
        if (file == null || !file.isFile) return null
        val bitmap = runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull()
        if (bitmap == null) {
            runCatching { file.delete() }
        } else {
            runCatching { file.setLastModified(System.currentTimeMillis()) }
        }
        return bitmap
    }

    private fun writeDiskCache(file: File?, bitmap: Bitmap) {
        if (file == null) return
        val directory = file.parentFile ?: return

        synchronized(diskCacheLock) {
            if (!directory.exists() && !directory.mkdirs()) return
            val temporary = File(directory, "${file.name}.tmp")
            val written = runCatching {
                FileOutputStream(temporary).use { output ->
                    val compressed = bitmap.compress(Bitmap.CompressFormat.WEBP, 90, output)
                    output.flush()
                    output.fd.sync()
                    compressed
                }
            }.getOrDefault(false)

            if (!written || temporary.length() <= 0L) {
                runCatching { temporary.delete() }
                return
            }

            if (file.exists()) runCatching { file.delete() }
            if (!temporary.renameTo(file)) {
                runCatching { temporary.delete() }
                return
            }

            diskWritesSinceTrim++
            if (diskWritesSinceTrim >= 24) {
                pruneDiskCache(directory)
                diskWritesSinceTrim = 0
            }
        }
    }

    /** Called only while [diskCacheLock] is held. */
    private fun pruneDiskCache(directory: File) {
        val files = directory.listFiles()
            ?.filter { it.isFile && it.extension.equals("webp", ignoreCase = true) }
            ?: return
        var totalBytes = files.sumOf(File::length)
        if (totalBytes <= MAX_DISK_CACHE_BYTES) return

        for (file in files.sortedBy(File::lastModified)) {
            if (totalBytes <= MAX_DISK_CACHE_BYTES) break
            val length = file.length()
            if (runCatching { file.delete() }.getOrDefault(false)) {
                totalBytes -= length
            }
        }
    }

    private fun sha256(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
        return buildString(digest.size * 2) {
            digest.forEach { byte ->
                append(HEX_DIGITS[(byte.toInt() ushr 4) and 0x0f])
                append(HEX_DIGITS[byte.toInt() and 0x0f])
            }
        }
    }

    private const val HEX_DIGITS = "0123456789abcdef"
}
