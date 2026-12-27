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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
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
        FaceThumbnailFetcher.buildCacheKey(
            uriString = data.mediaUri,
            faceIndex = data.faceIndex,
            engineId = data.engineId,
            bounds = data.bounds,
            cropExpansion = data.cropExpansion,
            squareCrop = data.squareCrop
        )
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

        val rawBox = request.bounds?.takeIf { isValidBox(it) }
            ?: runCatching { resolveBounds(context, request) }.getOrNull()?.takeIf { isValidBox(it) }
            ?: return null
        val uri = Uri.parse(request.mediaUri)
        val decoded = decodeSemaphore.withPermit {
            try {
                if (FaceImageDecoder.isVideoUri(context, uri)) {
                    decodeVideoFrame(context, uri)
                } else {
                    FaceImageDecoder.decodeOrientedImage(context, uri, maxDimension = 1024)
                }
            } catch (_: Throwable) {
                avatarMemoryCache.evictAll()
                null
            }
        } ?: return null
        val normBox = normalizeBox(rawBox, decoded.originalWidth, decoded.originalHeight) ?: run {
            if (!decoded.bitmap.isRecycled) decoded.bitmap.recycle()
            return null
        }
        val cropped = try {
            cropSquareFace(decoded.bitmap, normBox, request.cropExpansion, CROP_SIZE)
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

        private val decodeSemaphore = Semaphore(permits = 3)
        private val prewarmSemaphore = Semaphore(permits = 2)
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
            return "face_v2:$engineId:$uriString#$faceIndex:$bKey:${(cropExpansion * 100).roundToInt()}:${if (squareCrop) 1 else 0}"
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

        /**
         * Pre-generates and persists the 256x256 JPEG avatar crop directly from an already-decoded
         * bitmap during face indexing, avoiding a second MediaStore open/decode when People opens.
         */
        /**
         * Synchronously extracts a small 256x256 avatar crop from an already-decoded bitmap
         * and returns `(cacheFile, croppedBitmap)` so JPEG compression + disk I/O can run
         * asynchronously off the inference thread. Returns null if already cached or invalid.
         */
        fun extractFaceCropForAsyncPersist(
            context: Context,
            mediaUri: String,
            faceIndex: Int,
            engineId: String,
            bitmap: Bitmap,
            originalWidth: Int,
            originalHeight: Int,
            box: RectF,
            cropExpansion: Float = DEFAULT_AVATAR_CROP_EXPANSION,
            squareCrop: Boolean = true
        ): Pair<File, Bitmap>? {
            if (mediaUri.isBlank() || bitmap.isRecycled) return null
            val normBox = normalizeBox(box, originalWidth, originalHeight) ?: return null
            val cacheKey = buildCacheKey(
                uriString = mediaUri,
                faceIndex = faceIndex,
                engineId = engineId,
                bounds = box,
                cropExpansion = cropExpansion,
                squareCrop = squareCrop
            )
            val cacheFile = diskCacheFile(context.applicationContext, cacheKey)
            if (cacheFile.exists() && cacheFile.length() > 0L) return null
            val cropped = runCatching {
                cropSquareFace(bitmap, normBox, cropExpansion, CROP_SIZE)
            }.getOrNull() ?: return null
            return cacheFile to cropped
        }

        /**
         * Persists an extracted avatar bitmap to disk and always recycles it.
         */
        fun persistExtractedFaceCrop(cacheFile: File, cropped: Bitmap) {
            try {
                if (cropped.isRecycled) return
                runCatching {
                    cacheFile.parentFile?.mkdirs()
                    val tmp = File(cacheFile.parentFile, "${cacheFile.name}.tmp")
                    tmp.outputStream().use { out -> cropped.compress(Bitmap.CompressFormat.JPEG, 85, out) }
                    if (!tmp.renameTo(cacheFile)) tmp.delete()
                }
            } finally {
                if (!cropped.isRecycled) cropped.recycle()
            }
        }

        fun warmFaceCropFromBitmap(
            context: Context,
            mediaUri: String,
            faceIndex: Int,
            engineId: String,
            bitmap: Bitmap,
            originalWidth: Int,
            originalHeight: Int,
            box: RectF,
            cropExpansion: Float = DEFAULT_AVATAR_CROP_EXPANSION,
            squareCrop: Boolean = true
        ) {
            val pair = extractFaceCropForAsyncPersist(
                context = context,
                mediaUri = mediaUri,
                faceIndex = faceIndex,
                engineId = engineId,
                bitmap = bitmap,
                originalWidth = originalWidth,
                originalHeight = originalHeight,
                box = box,
                cropExpansion = cropExpansion,
                squareCrop = squareCrop
            ) ?: return
            persistExtractedFaceCrop(pair.first, pair.second)
        }

        /**
         * Cooperatively warms face avatars for all supplied people off the Main Thread without
         * any artificial count cap, pausing while the UI is actively scrolling and bounding
         * concurrent decodes so scrolling, editing, and merging never freeze or OOM.
         */
        suspend fun prewarmPeopleAvatarsAsync(
            context: Context,
            people: List<PersonSummary>,
            fallbackEngineId: String = YoloFaceConstants.ENGINE_ID
        ) = withContext(Dispatchers.IO) {
            if (people.isEmpty()) return@withContext
            val appCtx = context.applicationContext
            val imageLoader = coil.Coil.imageLoader(appCtx)
            for (person in people) {
                currentCoroutineContext().ensureActive()
                com.amresalehin.emregallery.core.ui.UiResponsivenessCoordinator.awaitUiIdle()
                val uri = (person.portraitUri ?: person.sampleUri)?.takeIf { it.isNotBlank() } ?: continue
                val faceIndex = person.portraitFaceIndex ?: continue
                val engine = person.engineId.ifBlank { fallbackEngineId }
                val bounds = person.portraitBounds
                if (com.amresalehin.emregallery.core.media.ThumbnailUtils.isFaceThumbnailInMemoryCache(
                        context = appCtx,
                        mediaUri = uri,
                        faceIndex = faceIndex,
                        engineId = engine,
                        bounds = bounds
                    )
                ) continue
                prewarmSemaphore.withPermit {
                    currentCoroutineContext().ensureActive()
                    runCatching {
                        imageLoader.execute(
                            com.amresalehin.emregallery.core.media.ThumbnailUtils.buildFaceThumbnailRequest(
                                context = appCtx,
                                mediaUri = uri,
                                faceIndex = faceIndex,
                                engineId = engine,
                                bounds = bounds
                            )
                        )
                    }
                }
            }
        }

        /**
         * Cooperatively warms face thumbnails for all supplied faces off the Main Thread without
         * any artificial count cap, pausing during active scroll/fling gestures.
         */
        suspend fun prewarmFaceThumbnailsAsync(
            context: Context,
            faces: List<StoredFace>
        ) = withContext(Dispatchers.IO) {
            if (faces.isEmpty()) return@withContext
            val appCtx = context.applicationContext
            val imageLoader = coil.Coil.imageLoader(appCtx)
            for (f in faces) {
                currentCoroutineContext().ensureActive()
                com.amresalehin.emregallery.core.ui.UiResponsivenessCoordinator.awaitUiIdle()
                val bounds = RectF(f.boxLeft, f.boxTop, f.boxRight, f.boxBottom)
                if (com.amresalehin.emregallery.core.media.ThumbnailUtils.isFaceThumbnailInMemoryCache(
                        context = appCtx,
                        mediaUri = f.mediaUri,
                        faceIndex = f.faceIndex,
                        engineId = f.engineId,
                        bounds = bounds
                    )
                ) continue
                prewarmSemaphore.withPermit {
                    currentCoroutineContext().ensureActive()
                    runCatching {
                        imageLoader.execute(
                            com.amresalehin.emregallery.core.media.ThumbnailUtils.buildFaceThumbnailRequest(
                                context = appCtx,
                                mediaUri = f.mediaUri,
                                faceIndex = f.faceIndex,
                                engineId = f.engineId,
                                bounds = bounds
                            )
                        )
                    }
                }
            }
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

        private fun isValidBox(box: RectF): Boolean =
            box.left.isFinite() && box.top.isFinite() && box.right.isFinite() && box.bottom.isFinite() &&
                box.right > box.left && box.bottom > box.top

        internal fun normalizeBox(box: RectF, originalWidth: Int, originalHeight: Int): RectF? {
            if (!isValidBox(box)) return null
            val isPixelCoords = box.right > 1.05f || box.bottom > 1.05f || box.left > 1.05f || box.top > 1.05f
            val left: Float
            val top: Float
            val right: Float
            val bottom: Float
            if (isPixelCoords) {
                if (originalWidth <= 0 || originalHeight <= 0) return null
                left = (box.left / originalWidth.toFloat()).coerceIn(0f, 1f)
                top = (box.top / originalHeight.toFloat()).coerceIn(0f, 1f)
                right = (box.right / originalWidth.toFloat()).coerceIn(0f, 1f)
                bottom = (box.bottom / originalHeight.toFloat()).coerceIn(0f, 1f)
            } else {
                left = box.left.coerceIn(0f, 1f)
                top = box.top.coerceIn(0f, 1f)
                right = box.right.coerceIn(0f, 1f)
                bottom = box.bottom.coerceIn(0f, 1f)
            }
            if (right - left <= 0.002f || bottom - top <= 0.002f) return null
            return RectF(left, top, right, bottom)
        }

        private fun decodeVideoFrame(context: Context, uri: Uri): com.amresalehin.emregallery.people.engine.DecodedOrientedImage? {
            val retriever = android.media.MediaMetadataRetriever()
            return try {
                retriever.setDataSource(context, uri)
                val frame = retriever.getFrameAtTime(0L, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    ?: retriever.frameAtTime
                    ?: return null
                com.amresalehin.emregallery.people.engine.DecodedOrientedImage(
                    bitmap = frame,
                    originalWidth = frame.width,
                    originalHeight = frame.height
                )
            } catch (_: Throwable) {
                null
            } finally {
                runCatching { retriever.release() }
            }
        }

        internal fun cropSquareFace(source: Bitmap, normBox: RectF, expansion: Float, targetSize: Int): Bitmap? {
            val w = source.width.toFloat()
            val h = source.height.toFloat()
            if (w <= 0f || h <= 0f) return null
            val nLeft = normBox.left.coerceIn(0f, 1f)
            val nTop = normBox.top.coerceIn(0f, 1f)
            val nRight = normBox.right.coerceIn(0f, 1f)
            val nBottom = normBox.bottom.coerceIn(0f, 1f)
            if (nRight <= nLeft || nBottom <= nTop) return null
            val cx = ((nLeft + nRight) * 0.5f) * w
            val cy = ((nTop + nBottom) * 0.5f) * h
            val boxW = max(1f, (nRight - nLeft) * w)
            val boxH = max(1f, (nBottom - nTop) * h)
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
