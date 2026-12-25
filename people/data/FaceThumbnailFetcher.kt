package com.amresalehin.emregallery.people.data

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import coil.Coil
import coil.ImageLoader
import coil.annotation.ExperimentalCoilApi
import coil.decode.DataSource
import coil.decode.ImageSource
import coil.disk.DiskCache
import coil.fetch.DrawableResult
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.fetch.SourceResult
import coil.key.Keyer
import coil.memory.MemoryCache
import coil.request.Options
import com.amresalehin.emregallery.people.engine.BuffaloLFaceEngine
import com.amresalehin.emregallery.people.engine.FaceImageDecoder
import com.amresalehin.emregallery.people.engine.VideoFrameSamplingPolicy
import com.amresalehin.emregallery.core.media.ThumbnailUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import com.amresalehin.emregallery.core.media.PreparedThumbnailCache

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

    val padding = if (expansion.isFinite()) expansion.coerceIn(0f, 2f) else FaceThumbnailFetcher.DEFAULT_AVATAR_CROP_EXPANSION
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
 * Aligns raw image dimensions (which may be unrotated in MediaStore/headers) to an already
 * EXIF-oriented thumbnail so face bounds stored in oriented coordinates map accurately.
 */
internal fun alignOriginalDimensionsToThumbnail(
    rawWidth: Int,
    rawHeight: Int,
    thumbWidth: Int,
    thumbHeight: Int
): Pair<Int, Int>? {
    if (rawWidth <= 0 || rawHeight <= 0 || thumbWidth <= 0 || thumbHeight <= 0) return null
    val rawLandscape = rawWidth > rawHeight
    val rawPortrait = rawHeight > rawWidth
    val thumbLandscape = thumbWidth > thumbHeight
    val thumbPortrait = thumbHeight > thumbWidth
    return if ((rawLandscape && thumbPortrait) || (rawPortrait && thumbLandscape)) {
        rawHeight to rawWidth
    } else {
        rawWidth to rawHeight
    }
}

/**
 * Checks whether a thumbnail preserved the source image's aspect ratio (rather than being
 * center-cropped by an OEM provider) within [maxRelativeError].
 */
internal fun isThumbnailAspectCompatible(
    origWidth: Int,
    origHeight: Int,
    thumbWidth: Int,
    thumbHeight: Int,
    maxRelativeError: Float = 0.06f
): Boolean {
    if (origWidth <= 0 || origHeight <= 0 || thumbWidth <= 0 || thumbHeight <= 0) return false
    val origAspect = origWidth.toFloat() / origHeight.toFloat()
    val thumbAspect = thumbWidth.toFloat() / thumbHeight.toFloat()
    val relativeError = abs(origAspect - thumbAspect) / max(origAspect, thumbAspect)
    return relativeError <= maxRelativeError
}

/**
 * Typed Coil model for face-crop avatars and review thumbnails.
 * Routed through Coil's unified [ImageLoader] (RAM cache, DiskCache, and tuned dispatchers)
 * and backed by the app's existing [PreparedThumbnailCache] for instant cropping.
 */
data class FaceThumbnailRequest(
    val mediaUri: String,
    val faceIndex: Int,
    val engineId: String = BuffaloLFaceEngine.ENGINE_ID,
    val boundsLeft: Float? = null,
    val boundsTop: Float? = null,
    val boundsRight: Float? = null,
    val boundsBottom: Float? = null,
    val cropExpansion: Float = FaceThumbnailFetcher.DEFAULT_AVATAR_CROP_EXPANSION,
    val squareCrop: Boolean = true
) {
    val boundsRect: RectF?
        get() = if (
            boundsLeft != null && boundsTop != null &&
            boundsRight != null && boundsBottom != null &&
            boundsLeft.isFinite() && boundsTop.isFinite() &&
            boundsRight.isFinite() && boundsBottom.isFinite() &&
            boundsRight > boundsLeft && boundsBottom > boundsTop
        ) {
            RectF(boundsLeft, boundsTop, boundsRight, boundsBottom)
        } else {
            null
        }

    companion object {
        fun from(
            mediaUri: String,
            faceIndex: Int,
            engineId: String = BuffaloLFaceEngine.ENGINE_ID,
            bounds: RectF? = null,
            cropExpansion: Float = FaceThumbnailFetcher.DEFAULT_AVATAR_CROP_EXPANSION,
            squareCrop: Boolean = true
        ): FaceThumbnailRequest = FaceThumbnailRequest(
            mediaUri = mediaUri,
            faceIndex = faceIndex,
            engineId = engineId,
            boundsLeft = bounds?.left,
            boundsTop = bounds?.top,
            boundsRight = bounds?.right,
            boundsBottom = bounds?.bottom,
            cropExpansion = cropExpansion,
            squareCrop = squareCrop
        )
    }
}

class FaceThumbnailKeyer : Keyer<FaceThumbnailRequest> {
    override fun key(data: FaceThumbnailRequest, options: Options): String =
        FaceThumbnailFetcher.buildCacheKey(
            uriString = data.mediaUri,
            faceIndex = data.faceIndex,
            engineId = data.engineId,
            cropExpansion = data.cropExpansion,
            squareCrop = data.squareCrop,
            bounds = data.boundsRect
        )
}

/**
 * Coil [Fetcher] for [FaceThumbnailRequest] that reuses the app's existing thumbnail pipeline:
 * 1. Coil's unified [DiskCache] (persistent WebP crops across restarts, hardware-decoded by Coil).
 * 2. Coil's unified [MemoryCache] (`mediaThumbnailKey`) and [PreparedThumbnailCache] (420px WebP)
 *    for instant face cropping without decoding full-resolution original photos.
 * 3. Bounded fallback to [FaceImageDecoder] only for tiny distant faces (< 64px in the 420px
 *    thumbnail), aspect-mismatched thumbnails, or non-MediaStore URIs, and [MediaMetadataRetriever]
 *    at `bestFrameTimeMs` for video face tracks.
 */
class FaceThumbnailFetcher(
    private val context: Context,
    private val request: FaceThumbnailRequest,
    private val options: Options,
    private val imageLoader: ImageLoader
) : Fetcher {

    @OptIn(ExperimentalCoilApi::class)
    override suspend fun fetch(): FetchResult? {
        currentCoroutineContext().ensureActive()
        if (request.mediaUri.isBlank()) return null

        val uri = runCatching { Uri.parse(request.mediaUri) }.getOrNull() ?: return null
        val normalizedExpansion = if (request.cropExpansion.isFinite()) {
            request.cropExpansion.coerceIn(0f, 2f)
        } else {
            DEFAULT_AVATAR_CROP_EXPANSION
        }
        val cacheKey = options.diskCacheKey ?: buildCacheKey(
            uriString = request.mediaUri,
            faceIndex = request.faceIndex,
            engineId = request.engineId,
            cropExpansion = normalizedExpansion,
            squareCrop = request.squareCrop,
            bounds = request.boundsRect
        )
        trackKeyForUri(request.mediaUri, cacheKey)

        // 1. Check Coil's unified DiskCache first.
        val diskCache = imageLoader.diskCache
        if (options.diskCachePolicy.readEnabled && diskCache != null) {
            val snapshot = try {
                diskCache.openSnapshot(cacheKey)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (snapshot != null) {
                return SourceResult(
                    source = ImageSource(
                        file = snapshot.data,
                        diskCacheKey = cacheKey,
                        closeable = snapshot
                    ),
                    mimeType = "image/webp",
                    dataSource = DataSource.DISK
                )
            }
        }

        currentCoroutineContext().ensureActive()

        // 2. Resolve face bounding box (caller-provided or stored in FaceClusterStore).
        val bounds = request.boundsRect
            ?: FaceClusterStore.getInstance(context)
                .getFaceBounds(request.mediaUri, request.faceIndex, request.engineId)
        if (bounds == null || bounds.width() < 4f || bounds.height() < 4f) {
            return null
        }

        currentCoroutineContext().ensureActive()

        // 3. Crop using the app's existing thumbnail fetching logic first, falling back only when needed.
        val isVideo = FaceImageDecoder.isVideoUri(context, uri)
        val cropped = if (isVideo) {
            cropFromVideoTrack(
                context = context,
                uri = uri,
                uriString = request.mediaUri,
                faceIndex = request.faceIndex,
                engineId = request.engineId,
                bounds = bounds,
                expansion = normalizedExpansion,
                square = request.squareCrop
            )
        } else {
            cropFromAppThumbnail(
                context = context,
                uri = uri,
                uriString = request.mediaUri,
                imageLoader = imageLoader,
                bounds = bounds,
                expansion = normalizedExpansion,
                square = request.squareCrop
            ) ?: cropFromDecodedStill(
                context = context,
                uri = uri,
                bounds = bounds,
                expansion = normalizedExpansion,
                square = request.squareCrop
            )
        } ?: return null

        // 4. Persist the compact 128x128 WebP crop asynchronously so the UI paints immediately
        // without blocking on WebP encoding or disk I/O during scrolling.
        if (options.diskCachePolicy.writeEnabled && diskCache != null) {
            scheduleAsyncDiskWrite(diskCache, cacheKey, cropped)
        }

        return DrawableResult(
            drawable = BitmapDrawable(context.resources, cropped),
            isSampled = true,
            dataSource = DataSource.DISK
        )
    }

    private suspend fun cropFromAppThumbnail(
        context: Context,
        uri: Uri,
        uriString: String,
        imageLoader: ImageLoader,
        bounds: RectF,
        expansion: Float,
        square: Boolean
    ): Bitmap? {
        // Fast path A: reuse an already-decoded software thumbnail from Coil's RAM cache.
        val ramThumb = peekReusableSoftwareThumbnail(imageLoader, uriString)
        var ownedThumb: Bitmap? = null
        val thumbBitmap = ramThumb ?: run {
            // Fast path B: reuse PreparedThumbnailCache (same 420px WebP + MediaStore.loadThumbnail
            // pipeline used by Home, Albums, Search, and Constellation).
            val prepared = PreparedThumbnailCache.loadOrCreate(
                context = context,
                uri = uri,
                widthPx = ThumbnailUtils.THUMBNAIL_DIMENSION,
                heightPx = ThumbnailUtils.THUMBNAIL_DIMENSION,
                allowHardware = false,
                preferRgb565 = true,
                writeAsync = true,
                retainBitmapForCaller = true
            ) ?: return null
            ownedThumb = prepared.bitmap
            prepared.bitmap
        }

        try {
            if (thumbBitmap.isRecycled || thumbBitmap.width <= 0 || thumbBitmap.height <= 0) {
                return null
            }
            val rawDims = resolveRawImageDimensions(context, uri, uriString) ?: return null
            val (origW, origH) = alignOriginalDimensionsToThumbnail(
                rawWidth = rawDims.first,
                rawHeight = rawDims.second,
                thumbWidth = thumbBitmap.width,
                thumbHeight = thumbBitmap.height
            ) ?: return null

            if (!isThumbnailAspectCompatible(origW, origH, thumbBitmap.width, thumbBitmap.height)) {
                return null
            }

            val scaleX = thumbBitmap.width.toFloat() / origW.toFloat().coerceAtLeast(1f)
            val scaleY = thumbBitmap.height.toFloat() / origH.toFloat().coerceAtLeast(1f)
            val cropRect = calculateFaceCropRectPx(
                imageWidth = thumbBitmap.width,
                imageHeight = thumbBitmap.height,
                faceLeft = bounds.left * scaleX,
                faceTop = bounds.top * scaleY,
                faceRight = bounds.right * scaleX,
                faceBottom = bounds.bottom * scaleY,
                expansion = expansion,
                square = square
            ) ?: return null

            // For tiny distant faces in high-resolution group shots, fall back to a higher-res
            // decode so the avatar stays sharp instead of upscaling a tiny patch.
            val cropMinDim = min(cropRect.width, cropRect.height)
            val sourceMuchLarger = max(origW, origH) > max(thumbBitmap.width, thumbBitmap.height) * 1.5f
            if (cropMinDim < MIN_THUMBNAIL_CROP_PX && sourceMuchLarger) {
                return null
            }

            return cropAndScale(thumbBitmap, cropRect)
        } finally {
            ownedThumb?.let { if (!it.isRecycled) it.recycle() }
        }
    }

    private fun cropFromDecodedStill(
        context: Context,
        uri: Uri,
        bounds: RectF,
        expansion: Float,
        square: Boolean
    ): Bitmap? {
        val decoded = FaceImageDecoder.decodeOrientedImage(
            context = context,
            uri = uri,
            maxDimension = FALLBACK_DECODE_MAX_DIMENSION
        ) ?: return null
        val baseBitmap = decoded.bitmap
        return try {
            val scaleX = baseBitmap.width.toFloat() / decoded.originalWidth.toFloat().coerceAtLeast(1f)
            val scaleY = baseBitmap.height.toFloat() / decoded.originalHeight.toFloat().coerceAtLeast(1f)
            val cropRect = calculateFaceCropRectPx(
                imageWidth = baseBitmap.width,
                imageHeight = baseBitmap.height,
                faceLeft = bounds.left * scaleX,
                faceTop = bounds.top * scaleY,
                faceRight = bounds.right * scaleX,
                faceBottom = bounds.bottom * scaleY,
                expansion = expansion,
                square = square
            ) ?: return null
            cropAndScale(baseBitmap, cropRect)
        } finally {
            if (!baseBitmap.isRecycled) baseBitmap.recycle()
        }
    }

    private fun cropFromVideoTrack(
        context: Context,
        uri: Uri,
        uriString: String,
        faceIndex: Int,
        engineId: String,
        bounds: RectF,
        expansion: Float,
        square: Boolean
    ): Bitmap? {
        val bestFrameTimeMs = try {
            FaceClusterStore.getInstance(context)
                .getVideoFaceTracks(uriString, engineId)
                .firstOrNull { it.trackIndex == faceIndex }
                ?.bestFrameTimeMs
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } ?: 500L

        val retriever = MediaMetadataRetriever()
        var videoWidth = 0
        var videoHeight = 0
        val frame = try {
            retriever.setDataSource(context, uri)
            val rawW = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val rawH = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rot = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (rot == 90 || rot == 270) {
                videoWidth = rawH
                videoHeight = rawW
            } else {
                videoWidth = rawW
                videoHeight = rawH
            }
            val timeUs = bestFrameTimeMs.coerceAtLeast(0L) * 1000L
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                retriever.getScaledFrameAtTime(
                    timeUs,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    VideoFrameSamplingPolicy.MAX_FRAME_DIMENSION,
                    VideoFrameSamplingPolicy.MAX_FRAME_DIMENSION
                )
            } else {
                retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        } ?: return null

        return try {
            // Scale bounds if they exceed the extracted scaled frame (e.g., full-resolution video coords)
            val scaleX = if (videoWidth > frame.width && bounds.right > frame.width) {
                frame.width.toFloat() / videoWidth.toFloat()
            } else 1f
            val scaleY = if (videoHeight > frame.height && bounds.bottom > frame.height) {
                frame.height.toFloat() / videoHeight.toFloat()
            } else 1f
            val cropRect = calculateFaceCropRectPx(
                imageWidth = frame.width,
                imageHeight = frame.height,
                faceLeft = bounds.left * scaleX,
                faceTop = bounds.top * scaleY,
                faceRight = bounds.right * scaleX,
                faceBottom = bounds.bottom * scaleY,
                expansion = expansion,
                square = square
            ) ?: return null
            cropAndScale(frame, cropRect)
        } finally {
            if (!frame.isRecycled) frame.recycle()
        }
    }

    private fun cropAndScale(source: Bitmap, cropRect: FaceCropRectPx): Bitmap {
        val crop = Bitmap.createBitmap(
            source,
            cropRect.left,
            cropRect.top,
            cropRect.width,
            cropRect.height
        )
        val scaled = Bitmap.createScaledBitmap(crop, CROP_SIZE, CROP_SIZE, true)
        if (scaled !== crop && crop !== source) crop.recycle()
        return scaled
    }

    private fun peekReusableSoftwareThumbnail(
        imageLoader: ImageLoader,
        uriString: String
    ): Bitmap? {
        val cached = imageLoader.memoryCache
            ?.get(MemoryCache.Key(ThumbnailUtils.mediaThumbnailKey(uriString)))
            ?.bitmap ?: return null
        if (cached.isRecycled || cached.width <= 0 || cached.height <= 0) return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && cached.config == Bitmap.Config.HARDWARE) {
            return null
        }
        return cached
    }

    @OptIn(ExperimentalCoilApi::class)
    private fun scheduleAsyncDiskWrite(diskCache: DiskCache, cacheKey: String, bitmap: Bitmap) {
        if (!pendingDiskWrites.add(cacheKey)) return
        if (pendingDiskWrites.size > MAX_PENDING_DISK_WRITES) {
            pendingDiskWrites.remove(cacheKey)
            return
        }
        val copyConfig = if (!bitmap.hasAlpha()) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
        val snapshot = runCatching { bitmap.copy(copyConfig, false) }.getOrNull()
        if (snapshot == null) {
            pendingDiskWrites.remove(cacheKey)
            return
        }
        diskWriteScope.launch {
            try {
                com.amresalehin.emregallery.core.ui.UiResponsivenessCoordinator.awaitUiIdle()
                writeCropToDiskCache(diskCache, cacheKey, snapshot)
            } finally {
                if (!snapshot.isRecycled) snapshot.recycle()
                pendingDiskWrites.remove(cacheKey)
            }
        }
    }

    @OptIn(ExperimentalCoilApi::class)
    private fun writeCropToDiskCache(diskCache: DiskCache, cacheKey: String, bitmap: Bitmap) {
        val editor = runCatching { diskCache.openEditor(cacheKey) }.getOrNull() ?: return
        try {
            val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Bitmap.CompressFormat.WEBP_LOSSY
            } else {
                @Suppress("DEPRECATION")
                Bitmap.CompressFormat.WEBP
            }
            val compressed = FileOutputStream(editor.data.toFile()).use { out ->
                bitmap.compress(format, WEBP_QUALITY, out)
            }
            if (compressed) {
                editor.commit()
            } else {
                editor.abort()
            }
        } catch (_: Exception) {
            runCatching { editor.abort() }
        }
    }

    class Factory(private val context: Context) : Fetcher.Factory<FaceThumbnailRequest> {
        override fun create(
            data: FaceThumbnailRequest,
            options: Options,
            imageLoader: ImageLoader
        ): Fetcher = FaceThumbnailFetcher(
            context = context.applicationContext,
            request = data,
            options = options,
            imageLoader = imageLoader
        )
    }

    companion object {
        /** Unified framing expansion shared by People, Albums, Search, Viewer, and management views. */
        const val DEFAULT_AVATAR_CROP_EXPANSION = 0.65f
        const val CROP_SIZE = 128

        private const val CACHE_VERSION = 5
        private const val WEBP_QUALITY = 80
        private const val MIN_THUMBNAIL_CROP_PX = 64
        private const val FALLBACK_DECODE_MAX_DIMENSION = 768
        private const val MAX_PENDING_DISK_WRITES = 32

        @OptIn(ExperimentalCoroutinesApi::class)
        private val diskWriteScope = CoroutineScope(
            SupervisorJob() + Dispatchers.IO.limitedParallelism(2)
        )
        private val pendingDiskWrites = ConcurrentHashMap.newKeySet<String>()

        private val globalGeneration = AtomicInteger(0)
        private val uriGeneration = ConcurrentHashMap<String, AtomicInteger>()
        private val trackedKeysByUri = ConcurrentHashMap<String, MutableSet<String>>()
        private const val MAX_RAW_DIMENSIONS_ENTRIES = 2048
        private val rawDimensionsCache = object : LinkedHashMap<String, Pair<Int, Int>>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Int, Int>>?): Boolean =
                size > MAX_RAW_DIMENSIONS_ENTRIES
        }

        /**
         * Canonical cache key shared by Coil's RAM cache, Coil's DiskCache, and all UI surfaces
         * (People, Albums, Search, Viewer, and management views).
         */
        fun buildCacheKey(
            uriString: String,
            faceIndex: Int,
            engineId: String = BuffaloLFaceEngine.ENGINE_ID,
            cropExpansion: Float = DEFAULT_AVATAR_CROP_EXPANSION,
            squareCrop: Boolean = true,
            bounds: RectF? = null
        ): String {
            val normalizedExpansion = if (cropExpansion.isFinite()) cropExpansion.coerceIn(0f, 2f) else DEFAULT_AVATAR_CROP_EXPANSION
            val gen = globalGeneration.get() + (uriGeneration[uriString]?.get() ?: 0)
            val boundsPart = if (
                bounds != null &&
                bounds.left.isFinite() && bounds.top.isFinite() &&
                bounds.right.isFinite() && bounds.bottom.isFinite() &&
                bounds.right > bounds.left && bounds.bottom > bounds.top
            ) {
                "|b${bounds.left.toInt()},${bounds.top.toInt()},${bounds.right.toInt()},${bounds.bottom.toInt()}"
            } else {
                ""
            }
            val base = "face_thumb:v$CACHE_VERSION|$engineId|$uriString|$faceIndex|$normalizedExpansion|$squareCrop$boundsPart"
            return if (gen == 0) base else "$base|g$gen"
        }

        internal fun trackKeyForUri(uriString: String, cacheKey: String) {
            val set = trackedKeysByUri.computeIfAbsent(uriString) {
                Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
            }
            set.add(cacheKey)
        }

        /** Clears lightweight in-memory dimension metadata without invalidating Coil's disk cache. */
        fun clearMetadataCache() {
            synchronized(rawDimensionsCache) { rawDimensionsCache.clear() }
        }

        fun trimMemory(level: Int) {
            synchronized(rawDimensionsCache) {
                val targetSize = rawDimensionsCache.size / 2
                val iterator = rawDimensionsCache.entries.iterator()
                while (rawDimensionsCache.size > targetSize && iterator.hasNext()) {
                    iterator.next()
                    iterator.remove()
                }
            }
        }

        /** Evicts all tracked face-crop entries from Coil's unified caches and bumps generation. */
        @OptIn(ExperimentalCoilApi::class)
        fun clearAll(context: Context) {
            clearMetadataCache()
            globalGeneration.incrementAndGet()
            val allKeys = mutableListOf<String>()
            trackedKeysByUri.values.forEach { set -> allKeys.addAll(set) }
            trackedKeysByUri.clear()
            uriGeneration.clear()

            runCatching {
                val loader = Coil.imageLoader(context.applicationContext)
                val memCache = loader.memoryCache
                val diskCache = loader.diskCache
                for (key in allKeys) {
                    memCache?.remove(MemoryCache.Key(key))
                    diskCache?.remove(key)
                }
            }
        }

        /** Invalidates cached face crops associated with a source media URI. */
        @OptIn(ExperimentalCoilApi::class)
        fun invalidate(uri: String, context: Context? = null) {
            synchronized(rawDimensionsCache) { rawDimensionsCache.remove(uri) }
            uriGeneration.computeIfAbsent(uri) { AtomicInteger(0) }.incrementAndGet()
            val keys = trackedKeysByUri.remove(uri)
            if (context != null && !keys.isNullOrEmpty()) {
                runCatching {
                    val loader = Coil.imageLoader(context.applicationContext)
                    val memCache = loader.memoryCache
                    val diskCache = loader.diskCache
                    for (key in keys) {
                        memCache?.remove(MemoryCache.Key(key))
                        diskCache?.remove(key)
                    }
                }
            }
        }

        internal fun resolveRawImageDimensions(
            context: Context,
            uri: Uri,
            uriString: String
        ): Pair<Int, Int>? {
            synchronized(rawDimensionsCache) {
                rawDimensionsCache.get(uriString)?.let { return it }
            }

            val resolved = queryMediaStoreDimensions(context, uri)
                ?: decodeHeaderBoundsOnly(context, uri)
                ?: return null

            synchronized(rawDimensionsCache) {
                rawDimensionsCache.put(uriString, resolved)
            }
            return resolved
        }

        private fun queryMediaStoreDimensions(context: Context, uri: Uri): Pair<Int, Int>? {
            if (uri.scheme != ContentResolver.SCHEME_CONTENT) return null
            if (uri.authority != "media" && uri.authority != MediaStore.AUTHORITY) return null
            return runCatching {
                context.contentResolver.query(
                    uri,
                    arrayOf(MediaStore.MediaColumns.WIDTH, MediaStore.MediaColumns.HEIGHT),
                    null,
                    null,
                    null
                )?.use { cursor ->
                    if (!cursor.moveToFirst()) return@use null
                    val w = cursor.getInt(0)
                    val h = cursor.getInt(1)
                    if (w > 0 && h > 0) w to h else null
                }
            }.getOrNull()
        }

        private fun decodeHeaderBoundsOnly(context: Context, uri: Uri): Pair<Int, Int>? {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            val scheme = uri.scheme
            if (scheme == null || scheme == ContentResolver.SCHEME_FILE || scheme == "file") {
                val path = uri.path ?: uri.toString()
                val file = File(path)
                if (file.isFile && file.canRead()) {
                    runCatching { BitmapFactory.decodeFile(file.absolutePath, opts) }
                    if (opts.outWidth > 0 && opts.outHeight > 0) {
                        return opts.outWidth to opts.outHeight
                    }
                }
            }
            runCatching {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, opts)
                }
            }
            return if (opts.outWidth > 0 && opts.outHeight > 0) {
                opts.outWidth to opts.outHeight
            } else {
                null
            }
        }
    }
}
