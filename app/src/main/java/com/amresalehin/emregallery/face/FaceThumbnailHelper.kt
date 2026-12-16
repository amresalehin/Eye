package com.amresalehin.emregallery.face

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.RectF
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore as CoroutineSemaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicInteger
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
 * decoded only once per URI at a time. Suspending callers use a cancellation-aware
 * coroutine semaphore so scrolled-past grid items cancel immediately instead of blocking
 * visible thumbnails behind stale decode work.
 */
object FaceThumbnailHelper {
    /** Unified framing expansion shared by People, Albums, Search, Viewer, and management views. */
    const val DEFAULT_AVATAR_CROP_EXPANSION = 0.65f

    private const val CROP_SIZE = 128
    private const val BASE_DECODE_MAX_DIMENSION = 1024
    private const val CACHE_VERSION = 4
    private const val DISK_CACHE_DIRECTORY = "face-thumbnails-v4"
    private const val MAX_DISK_CACHE_BYTES = 96L * 1024L * 1024L
    private const val MAX_CONCURRENT_DECODES = 4
    private const val PRUNE_EVERY_N_WRITES = 64

    private val maxHeapBytes = Runtime.getRuntime().maxMemory()
    private val thumbnailCacheLimitKb = ((maxHeapBytes / 1024L) * 0.08)
        .toInt()
        .coerceIn(6 * 1024, 24 * 1024)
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
    private val canonicalBoundsTagByKey = ConcurrentHashMap<String, String>()
    private val blockingDecodeSemaphore = Semaphore(MAX_CONCURRENT_DECODES)
    private val suspendDecodeSemaphore = CoroutineSemaphore(MAX_CONCURRENT_DECODES)
    private val diskCacheLock = Any()

    @Volatile
    private var diskCacheDirectory: File? = null
    private val diskWritesSinceTrim = AtomicInteger(0)

    /** Clears only decoded memory. Persisted crops are intentionally retained. */
    fun clearCache() {
        synchronized(memoryCache) { memoryCache.evictAll() }
        synchronized(baseImageCache) { baseImageCache.evictAll() }
        canonicalBoundsTagByKey.clear()
    }

    internal fun cacheDirectory(context: Context): File =
        File(context.applicationContext.filesDir, DISK_CACHE_DIRECTORY)

    /** Clears both in-memory bitmaps and the persisted face-crop disk cache. Returns bytes freed. */
    fun clearDiskCache(context: Context): Long {
        clearCache()
        val directory = cacheDirectory(context)
        var freed = 0L
        synchronized(diskCacheLock) {
            if (directory.isDirectory) {
                directory.listFiles()?.forEach { file ->
                    val size = if (file.isFile) file.length() else 0L
                    if (runCatching { file.deleteRecursively() }.getOrDefault(false)) {
                        freed += size
                    }
                }
            }
            diskWritesSinceTrim.set(0)
        }
        return freed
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
    fun invalidate(uri: String, context: Context? = null) {
        synchronized(baseImageCache) {
            baseImageCache.remove(uri)
            val prefix = "$uri#t="
            baseImageCache.snapshot().keys
                .filter { it.startsWith(prefix) }
                .forEach(baseImageCache::remove)
        }
        synchronized(memoryCache) {
            memoryCache.snapshot().keys
                .filter { it.contains(uri) }
                .forEach(memoryCache::remove)
        }
        canonicalBoundsTagByKey.keys
            .filter { it.contains(uri) }
            .forEach(canonicalBoundsTagByKey::remove)

        val directory = diskCacheDirectory
            ?: context?.applicationContext?.filesDir?.let { File(it, DISK_CACHE_DIRECTORY) }
        if (directory != null && directory.isDirectory) {
            val prefix = "${sha256(uri)}_"
            synchronized(diskCacheLock) {
                directory.listFiles()
                    ?.filter { it.isFile && it.name.startsWith(prefix) }
                    ?.forEach(File::delete)
            }
        }
    }

    private fun formatBoundsTag(bounds: RectF): String =
        listOf(bounds.left, bounds.top, bounds.right, bounds.bottom)
            .joinToString("_") { it.toBits().toString(16) }

    /**
     * Canonical cache key independent of whether the caller supplied [providedBounds] or relied
     * on the database lookup, so People, Albums, Search, and Viewer share a single RAM and disk
     * entry per face.
     */
    private fun buildCacheKey(
        uriString: String,
        faceIndex: Int,
        engineId: String,
        cropExpansion: Float,
        squareCrop: Boolean
    ): String {
        val normalizedExpansion = cropExpansion.coerceIn(0f, 2f)
        return "$CACHE_VERSION|$engineId|$uriString|$faceIndex|$normalizedExpansion|$squareCrop"
    }

    private fun isBoundsConsistent(cacheKey: String, providedBounds: RectF?): Boolean {
        if (providedBounds == null) return true
        val recorded = canonicalBoundsTagByKey[cacheKey] ?: return true
        return recorded == formatBoundsTag(providedBounds)
    }

    /**
     * Fast synchronous lookup in the in-memory LRU cache so Compose items can render
     * cached avatars on frame 0 without flashing a placeholder or launching a coroutine.
     */
    fun peekMemoryCache(
        uri: Uri,
        faceIndex: Int,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID,
        providedBounds: RectF? = null,
        cropExpansion: Float = DEFAULT_AVATAR_CROP_EXPANSION,
        squareCrop: Boolean = false
    ): Bitmap? {
        val cacheKey = buildCacheKey(
            uriString = uri.toString(),
            faceIndex = faceIndex,
            engineId = engineId,
            cropExpansion = cropExpansion,
            squareCrop = squareCrop
        )
        if (!isBoundsConsistent(cacheKey, providedBounds)) return null
        return synchronized(memoryCache) { memoryCache.get(cacheKey) }
    }

    /**
     * Cancellation-aware suspending entry point for Compose UI callers.
     *
     * Checks RAM synchronously, reads persisted WebP crops lock-free on [Dispatchers.IO],
     * and gates expensive source decodes behind a coroutine [CoroutineSemaphore] so items
     * scrolled out of view cancel immediately instead of piling up behind stale work.
     */
    suspend fun getFaceCropSuspending(
        context: Context,
        uri: Uri,
        faceIndex: Int,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID,
        providedBounds: RectF? = null,
        cropExpansion: Float = DEFAULT_AVATAR_CROP_EXPANSION,
        squareCrop: Boolean = false
    ): Bitmap? {
        val normalizedExpansion = cropExpansion.coerceIn(0f, 2f)
        val uriString = uri.toString()
        val cacheKey = buildCacheKey(
            uriString = uriString,
            faceIndex = faceIndex,
            engineId = engineId,
            cropExpansion = normalizedExpansion,
            squareCrop = squareCrop
        )
        val boundsConsistent = isBoundsConsistent(cacheKey, providedBounds)

        if (boundsConsistent) {
            synchronized(memoryCache) {
                memoryCache.get(cacheKey)?.let { return it }
            }
        }

        val appContext = context.applicationContext
        return withContext(Dispatchers.IO) {
            currentCoroutineContext().ensureActive()

            val diskFile = diskCacheFile(appContext, uriString, cacheKey)
            if (boundsConsistent) {
                readDiskCache(diskFile)?.let { cached ->
                    providedBounds?.let { canonicalBoundsTagByKey[cacheKey] = formatBoundsTag(it) }
                    synchronized(memoryCache) { memoryCache.put(cacheKey, cached) }
                    return@withContext cached
                }
            }

            currentCoroutineContext().ensureActive()

            var newlyGenerated: Bitmap? = null
            val result = suspendDecodeSemaphore.withPermit {
                currentCoroutineContext().ensureActive()
                val decoded = decodeCropLocked(
                    context = appContext,
                    uri = uri,
                    uriString = uriString,
                    faceIndex = faceIndex,
                    engineId = engineId,
                    providedBounds = providedBounds,
                    normalizedExpansion = normalizedExpansion,
                    squareCrop = squareCrop,
                    cacheKey = cacheKey,
                    diskFile = diskFile,
                    onNewlyGenerated = { newlyGenerated = it }
                )
                decoded
            }

            // Persist outside the decode permit so disk I/O never stalls other decodes.
            newlyGenerated?.let { writeDiskCache(diskFile, it) }
            result
        }
    }

    /**
     * Synchronous entry point for non-coroutine callers. Must be called from a background thread.
     */
    fun getFaceCrop(
        context: Context,
        uri: Uri,
        faceIndex: Int,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID,
        providedBounds: RectF? = null,
        cropExpansion: Float = DEFAULT_AVATAR_CROP_EXPANSION,
        squareCrop: Boolean = false
    ): Bitmap? {
        val normalizedExpansion = cropExpansion.coerceIn(0f, 2f)
        val uriString = uri.toString()
        val cacheKey = buildCacheKey(
            uriString = uriString,
            faceIndex = faceIndex,
            engineId = engineId,
            cropExpansion = normalizedExpansion,
            squareCrop = squareCrop
        )
        val boundsConsistent = isBoundsConsistent(cacheKey, providedBounds)

        if (boundsConsistent) {
            synchronized(memoryCache) {
                memoryCache.get(cacheKey)?.let { return it }
            }
        }

        val appContext = context.applicationContext
        val diskFile = diskCacheFile(appContext, uriString, cacheKey)
        if (boundsConsistent) {
            readDiskCache(diskFile)?.let { cached ->
                providedBounds?.let { canonicalBoundsTagByKey[cacheKey] = formatBoundsTag(it) }
                synchronized(memoryCache) { memoryCache.put(cacheKey, cached) }
                return cached
            }
        }

        val acquired = try {
            blockingDecodeSemaphore.acquire()
            true
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
        if (!acquired) return null

        var newlyGenerated: Bitmap? = null
        val result = try {
            decodeCropLocked(
                context = appContext,
                uri = uri,
                uriString = uriString,
                faceIndex = faceIndex,
                engineId = engineId,
                providedBounds = providedBounds,
                normalizedExpansion = normalizedExpansion,
                squareCrop = squareCrop,
                cacheKey = cacheKey,
                diskFile = diskFile,
                onNewlyGenerated = { newlyGenerated = it }
            )
        } finally {
            blockingDecodeSemaphore.release()
        }

        newlyGenerated?.let { writeDiskCache(diskFile, it) }
        return result
    }

    private fun decodeCropLocked(
        context: Context,
        uri: Uri,
        uriString: String,
        faceIndex: Int,
        engineId: String,
        providedBounds: RectF?,
        normalizedExpansion: Float,
        squareCrop: Boolean,
        cacheKey: String,
        diskFile: File?,
        onNewlyGenerated: (Bitmap) -> Unit
    ): Bitmap? {
        val cropLock = cropLocks.computeIfAbsent(cacheKey) { Any() }
        return try {
            synchronized(cropLock) {
                if (isBoundsConsistent(cacheKey, providedBounds)) {
                    val inMemory = synchronized(memoryCache) { memoryCache.get(cacheKey) }
                    if (inMemory != null) return@synchronized inMemory

                    readDiskCache(diskFile)?.let { cached ->
                        providedBounds?.let { canonicalBoundsTagByKey[cacheKey] = formatBoundsTag(it) }
                        synchronized(memoryCache) { memoryCache.put(cacheKey, cached) }
                        return@synchronized cached
                    }
                }

                val bounds = providedBounds
                    ?: FaceClusterStore.getInstance(context)
                        .getFaceBounds(uriString, faceIndex, engineId)
                if (bounds == null || bounds.width() < 4f || bounds.height() < 4f) {
                    return@synchronized null
                }

                val cachedBase = getOrDecodeBaseImage(context, uri, faceIndex, engineId) ?: return@synchronized null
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

                canonicalBoundsTagByKey[cacheKey] = formatBoundsTag(bounds)
                synchronized(memoryCache) { memoryCache.put(cacheKey, scaled) }
                onNewlyGenerated(scaled)
                scaled
            }
        } finally {
            cropLocks.remove(cacheKey, cropLock)
        }
    }

    private fun getOrDecodeBaseImage(
        context: Context,
        uri: Uri,
        faceIndex: Int = 0,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): CachedBaseImage? {
        val uriStr = uri.toString()
        val isVideo = FaceImageDecoder.isVideoUri(context, uri)
        val bestFrameTimeMs = if (isVideo) {
            runCatching {
                FaceClusterStore.getInstance(context)
                    .getVideoFaceTracks(uriStr, engineId)
                    .firstOrNull { it.trackIndex == faceIndex }
                    ?.bestFrameTimeMs
            }.getOrNull() ?: 500L
        } else {
            -1L
        }
        val cacheKey = if (isVideo) "$uriStr#t=$bestFrameTimeMs" else uriStr
        synchronized(baseImageCache) {
            baseImageCache.get(cacheKey)?.let { return it }
        }

        val lock = baseImageLocks.computeIfAbsent(cacheKey) { Any() }
        return try {
            synchronized(lock) {
                val cached = synchronized(baseImageCache) { baseImageCache.get(cacheKey) }
                if (cached != null) return@synchronized cached

                val result = if (isVideo) {
                    decodeVideoFrameBaseImage(context, uri, bestFrameTimeMs)
                } else {
                    FaceImageDecoder.decodeOrientedImage(
                        context,
                        uri,
                        maxDimension = BASE_DECODE_MAX_DIMENSION
                    )?.let { decoded ->
                        CachedBaseImage(
                            bitmap = decoded.bitmap,
                            originalWidth = decoded.originalWidth,
                            originalHeight = decoded.originalHeight
                        )
                    }
                } ?: return@synchronized null

                synchronized(baseImageCache) { baseImageCache.put(cacheKey, result) }
                result
            }
        } finally {
            baseImageLocks.remove(cacheKey, lock)
        }
    }

    private fun decodeVideoFrameBaseImage(
        context: Context,
        uri: Uri,
        bestFrameTimeMs: Long
    ): CachedBaseImage? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            val timeUs = bestFrameTimeMs.coerceAtLeast(0L) * 1000L
            val frame = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                retriever.getScaledFrameAtTime(
                    timeUs,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    VideoFrameSamplingPolicy.MAX_FRAME_DIMENSION,
                    VideoFrameSamplingPolicy.MAX_FRAME_DIMENSION
                )
            } else {
                retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            } ?: return null
            CachedBaseImage(
                bitmap = frame,
                originalWidth = frame.width,
                originalHeight = frame.height
            )
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun diskCacheFile(context: Context, uri: String, cacheKey: String): File? {
        val directory = ensureDiskCacheDirectory(context) ?: return null
        return File(directory, "${sha256(uri)}_${sha256(cacheKey)}.webp")
    }

    private fun ensureDiskCacheDirectory(context: Context): File? {
        diskCacheDirectory?.let { if (it.isDirectory) return it }
        return runCatching {
            synchronized(diskCacheLock) {
                diskCacheDirectory?.takeIf(File::isDirectory)?.let { return@synchronized it }

                val directory = File(context.filesDir, DISK_CACHE_DIRECTORY)
                if (!directory.exists() && !directory.mkdirs()) return@synchronized null
                diskCacheDirectory = directory
                directory
            }
        }.getOrNull()
    }

    private fun readDiskCache(file: File?): Bitmap? {
        if (file == null || !file.isFile) return null
        val bitmap = runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull()
        if (bitmap == null) {
            runCatching { file.delete() }
        }
        return bitmap
    }

    private fun writeDiskCache(file: File?, bitmap: Bitmap) {
        if (file == null) return
        val directory = file.parentFile ?: return

        // Compress outside any global lock so concurrent thumbnail writes never serialize CPU work.
        val encodedBytes = runCatching {
            ByteArrayOutputStream(8 * 1024).use { buffer ->
                if (bitmap.compress(Bitmap.CompressFormat.WEBP, 88, buffer)) {
                    buffer.toByteArray()
                } else {
                    null
                }
            }
        }.getOrNull() ?: return
        if (encodedBytes.isEmpty()) return

        if (!directory.exists() && !directory.mkdirs()) return
        val temporary = File(directory, "${file.name}.${Thread.currentThread().id}.tmp")
        val written = runCatching {
            FileOutputStream(temporary).use { output ->
                output.write(encodedBytes)
            }
            true
        }.getOrDefault(false)

        if (!written || temporary.length() <= 0L) {
            runCatching { temporary.delete() }
            return
        }

        if (!temporary.renameTo(file)) {
            runCatching { file.delete() }
            if (!temporary.renameTo(file)) {
                runCatching { temporary.delete() }
                return
            }
        }

        if (diskWritesSinceTrim.incrementAndGet() >= PRUNE_EVERY_N_WRITES) {
            diskWritesSinceTrim.set(0)
            synchronized(diskCacheLock) {
                pruneDiskCache(directory)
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
