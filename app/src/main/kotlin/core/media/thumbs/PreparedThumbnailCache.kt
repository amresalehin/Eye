package com.amresalehin.emregallery.core.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import android.os.OperationCanceledException
import android.os.StatFs
import android.provider.MediaStore
import android.util.Size
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import kotlinx.coroutines.flow.first
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import com.amresalehin.emregallery.core.catalog.MediaItem

/**
 * Disk-backed thumbnail preparation for the gallery.
 *
 * The UI continues to draw each cell immediately. This store keeps decoded thumbnails out of
 * long-lived RAM and prepares files only for visible requests and a small scroll look-ahead window.
 *
 * Concurrency / safety notes:
 * - Stripe mutexes serialise decode+publish per cache key.
 * - Async disk writes always operate on a private bitmap snapshot (or exclusive ownership
 *   when the caller will not retain the bitmap).
 * - Temp files use unique names so concurrent writers never clobber the same .tmp path.
 * - In-flight write jobs are tracked so a second miss for the same key waits for the first
 *   publish instead of racing rename/delete.
 */
object PreparedThumbnailCache {
    private const val DIRECTORY_NAME = "prepared_thumbnails"
    // Keep the reusable on-disk cache bounded instead of retaining one thumbnail per library item.
    private const val MAX_CACHE_BYTES = 256L * 1024L * 1024L
    private const val CACHE_TRIM_TARGET_BYTES = 224L * 1024L * 1024L
    private const val CACHE_TRIM_WRITE_INTERVAL = 120
    private const val MAX_PENDING_ASYNC_WRITES = 24
    private const val ACCESS_TIME_TOUCH_INTERVAL_MS = 6L * 60L * 60L * 1000L
    private const val STORAGE_HEADROOM_CACHE_MS = 30_000L
    // Reserve enough free space that the cache does not push the device into low-storage,
    // but keep the bar low enough that mid-range devices can still prewarm.
    private const val FREE_SPACE_RESERVE_BYTES = 256L * 1024L * 1024L
    private const val WEBP_QUALITY = 75
    private const val CACHED_THUMBNAIL_WIDTH = 420
    private const val CACHED_THUMBNAIL_HEIGHT = 420
    private val HEX_CHARS = "0123456789abcdef".toCharArray()
    private val sha256Local = ThreadLocal.withInitial { MessageDigest.getInstance("SHA-256") }
    private val initialTrimScheduled = AtomicBoolean(false)
    private val writesSinceTrim = AtomicInteger(0)
    private val lastHeadroomCheckMs = AtomicLong(0L)
    private val lastHeadroomResult = AtomicBoolean(true)
    private val trimLock = Any()
    @Volatile
    private var cachedPrimaryDir: File? = null
    @Volatile
    private var cachedLegacyDir: File? = null
    // Checked lazily once; skips extra legacy-directory stat() syscalls on modern installs.
    @Volatile
    private var legacyDirMayHaveFiles: Boolean? = null

    // Fixed stripes avoid retaining one Mutex and URI-sized key per photo for large libraries.
    private val uriLocks = Array(256) { Mutex() }

    /**
     * Tracks an in-flight async publish for a cache key so a concurrent miss can wait for
     * the first writer instead of racing on the same destination file.
     */
    private val inFlightWrites = ConcurrentHashMap<String, Job>()

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val diskWriteScope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + Dispatchers.IO.limitedParallelism(2)
    )

    data class ThumbnailResult(val bitmap: Bitmap)

    internal fun buildCacheIdentity(
        uri: String,
        isVideo: Boolean,
        cacheVersion: String = ""
    ): String {
        val base = if (isVideo) "$uri|video-thumb-v2" else uri
        return if (cacheVersion.isBlank()) base else "$base|v=$cacheVersion"
    }

    fun invalidatePrepared(
        context: Context,
        uri: String,
        widthPx: Int = CACHED_THUMBNAIL_WIDTH,
        heightPx: Int = CACHED_THUMBNAIL_HEIGHT,
        cacheVersion: String = ""
    ) {
        val appContext = context.applicationContext
        val (targetWidth, targetHeight) = normalizedDimensions(widthPx, heightPx)
        val isVideo = VideoThumbnailExtractor.isVideoUri(appContext, Uri.parse(uri))
        val cacheIdentity = buildCacheIdentity(uri, isVideo, cacheVersion)
        val key = cacheKey(cacheIdentity, targetWidth, targetHeight)
        runCatching { File(cacheDirectory(appContext), "$key.webp").delete() }
        runCatching { File(legacyCacheDirectory(appContext), "$key.webp").delete() }
    }

    fun hasPrepared(
        context: Context,
        uri: String,
        widthPx: Int = CACHED_THUMBNAIL_WIDTH,
        heightPx: Int = CACHED_THUMBNAIL_HEIGHT,
        cacheVersion: String = ""
    ): Boolean {
        val file = cacheFile(context.applicationContext, uri, widthPx, heightPx, cacheVersion)
        if (!file.isFile || file.length() <= 0L) return false

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching { BitmapFactory.decodeFile(file.absolutePath, bounds) }
        val valid = bounds.outWidth > 0 && bounds.outHeight > 0
        if (!valid) runCatching { file.delete() }
        return valid
    }

    fun hasStorageHeadroom(context: Context): Boolean {
        val now = System.currentTimeMillis()
        val lastCheck = lastHeadroomCheckMs.get()
        if (lastCheck != 0L && now - lastCheck < STORAGE_HEADROOM_CACHE_MS) {
            return lastHeadroomResult.get()
        }
        val available = runCatching {
            StatFs(context.applicationContext.filesDir.absolutePath).availableBytes > FREE_SPACE_RESERVE_BYTES
        }.getOrDefault(false)
        lastHeadroomResult.set(available)
        lastHeadroomCheckMs.set(now)
        return available
    }

    /**
     * Fast, zero-contention cache-hit-only read for scroll prefetching.
     * Decodes directly from an already-prepared WebP in a single file open without
     * running a preliminary bounds decode or falling back to MediaStore IPC.
     */
    /**
     * Ultra-fast single-stat existence check for scroll RAM-prefetching.
     * Avoids opening or decoding the file; used to skip cold items while visible cells decode.
     */
    fun hasPreparedFileFast(
        context: Context,
        uri: String,
        widthPx: Int = CACHED_THUMBNAIL_WIDTH,
        heightPx: Int = CACHED_THUMBNAIL_HEIGHT,
        cacheVersion: String = ""
    ): Boolean {
        val appContext = context.applicationContext
        val parsed = Uri.parse(uri)
        val (targetWidth, targetHeight) = normalizedDimensions(widthPx, heightPx)
        val isVideo = VideoThumbnailExtractor.isVideoUri(appContext, parsed)
        val cacheIdentity = buildCacheIdentity(uri, isVideo, cacheVersion)
        val key = cacheKey(cacheIdentity, targetWidth, targetHeight)
        if (File(cacheDirectory(appContext), "$key.webp").length() > 0L) return true
        return hasLegacyCacheFiles(appContext) &&
            File(legacyCacheDirectory(appContext), "$key.webp").length() > 0L
    }

    fun readPreparedOnly(
        context: Context,
        uri: Uri,
        widthPx: Int,
        heightPx: Int,
        allowHardware: Boolean = false,
        preferRgb565: Boolean = false,
        cacheVersion: String = ""
    ): ThumbnailResult? {
        val appContext = context.applicationContext
        val file = cacheFile(appContext, uri.toString(), widthPx, heightPx, cacheVersion)
        return readPrepared(file, allowHardware = allowHardware, preferRgb565 = preferRgb565)
            ?.let(::ThumbnailResult)
    }

    /**
     * Returns a prepared thumbnail when present. On a miss, videos use embedded artwork or
     * their first frame; images continue to use Android's MediaStore thumbnail service.
     * Per-URI/size locks prevent simultaneous visible/look-ahead requests from duplicating work.
     *
     * @param writeAsync when true the decoded bitmap is returned immediately and a *private*
     *   snapshot is compressed to disk on a background writer. The caller's bitmap is never
     *   shared with the write path, so Coil may recycle it safely under memory pressure.
     * @param retainBitmapForCaller when false (prewarm path) the write job may take exclusive
     *   ownership of the software bitmap and recycle it after compress, avoiding an extra copy.
     */
    suspend fun loadOrCreate(
        context: Context,
        uri: Uri,
        widthPx: Int,
        heightPx: Int,
        allowHardware: Boolean = false,
        preferRgb565: Boolean = false,
        writeAsync: Boolean = false,
        retainBitmapForCaller: Boolean = true,
        cacheVersion: String = ""
    ): ThumbnailResult? {
        val appContext = context.applicationContext
        scheduleInitialTrim(appContext)
        val (targetWidth, targetHeight) = normalizedDimensions(widthPx, heightPx)
        val uriString = uri.toString()
        val isVideo = VideoThumbnailExtractor.isVideoUri(appContext, uri)
        val cacheIdentity = buildCacheIdentity(uriString, isVideo, cacheVersion)
        val key = cacheKey(cacheIdentity, targetWidth, targetHeight)
        val file = resolveCacheFileForKey(appContext, key)

        // Lock-free fast path is strictly read-only: never deletes on transient decode failure.
        readPrepared(file, allowHardware = allowHardware, preferRgb565 = preferRgb565)?.let {
            return ThumbnailResult(it)
        }

        val stripeIndex = (key.hashCode() and Int.MAX_VALUE) % uriLocks.size
        val mutex = uriLocks[stripeIndex]
        return mutex.withLock {
            currentCoroutineContext().ensureActive()
            readPrepared(file, allowHardware = allowHardware, preferRgb565 = preferRgb565)?.let {
                return@withLock ThumbnailResult(it)
            }
            // Only remove an existing cache entry under the stripe lock if its header is
            // actually unreadable/corrupt, never on a transient ImageDecoder failure.
            if (file.isFile && file.length() > 0L) {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                runCatching { BitmapFactory.decodeFile(file.absolutePath, bounds) }
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                    runCatching { file.delete() }
                }
            }

            // Another writer may have finished between the pre-lock join and this critical
            // section; the read above covers that. Start a fresh decode only on a true miss.
            val bitmap = if (isVideo) {
                VideoThumbnailExtractor.extract(appContext, uri, targetWidth, targetHeight)
            } else {
                loadMediaStoreThumbnail(appContext, uri, targetWidth, targetHeight)
            } ?: return@withLock null

            if (bitmap.width <= 0 || bitmap.height <= 0) {
                bitmap.recycle()
                return@withLock null
            }

            if (writeAsync) {
                // During active scrolling/flinging over cold thumbnails, skip synchronous
                // bitmap.copy() and async WebP queueing on visible requests so the decoded
                // bitmap reaches Coil immediately with zero GPU readback, zero extra RAM
                // allocation, and zero GC pressure. Idle prewarm handles disk persistence.
                val uiBusy = com.amresalehin.emregallery.core.ui.UiResponsivenessCoordinator.isUiBusy.value
                val canPersistAsync = !(retainBitmapForCaller && uiBusy) &&
                    !inFlightWrites.containsKey(key) &&
                    (!retainBitmapForCaller || inFlightWrites.size < MAX_PENDING_ASYNC_WRITES)
                val isHardware = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                    bitmap.config == Bitmap.Config.HARDWARE
                val copyConfig = if (preferRgb565 || !bitmap.hasAlpha()) {
                    Bitmap.Config.RGB_565
                } else {
                    Bitmap.Config.ARGB_8888
                }

                val writeBitmap: Bitmap?
                val recycleWriteBitmap: Boolean
                when {
                    !canPersistAsync -> {
                        writeBitmap = null
                        recycleWriteBitmap = false
                    }
                    isHardware -> {
                        writeBitmap = runCatching { bitmap.copy(copyConfig, false) }.getOrNull()
                        recycleWriteBitmap = true
                    }
                    retainBitmapForCaller -> {
                        // Caller (Coil) keeps [bitmap]; snapshot for the writer.
                        writeBitmap = runCatching { bitmap.copy(copyConfig, false) }.getOrNull()
                        recycleWriteBitmap = true
                    }
                    else -> {
                        // Prewarm path: exclusive ownership of the software bitmap.
                        writeBitmap = bitmap
                        recycleWriteBitmap = true
                    }
                }

                if (writeBitmap != null) {
                    val writeJob = diskWriteScope.launch {
                        try {
                            // Never run CPU-intensive WebP compression while scrolling; wait
                            // until scroll actually settles instead of timing out mid-fling.
                            val uiBusyFlow = com.amresalehin.emregallery.core.ui.UiResponsivenessCoordinator.isUiBusy
                            if (uiBusyFlow.value) {
                                uiBusyFlow.first { !it }
                            }
                            writePreparedIfSafe(appContext, file, writeBitmap)
                        } finally {
                            if (recycleWriteBitmap && !writeBitmap.isRecycled) {
                                writeBitmap.recycle()
                            }
                            inFlightWrites.remove(key, coroutineContext[Job])
                        }
                    }
                    inFlightWrites[key] = writeJob
                }

                // When the caller does not retain the bitmap (prewarm), do not return it;
                // the write job owns and recycles it. prepareIfMissing handles that path.
                if (!retainBitmapForCaller) {
                    return@withLock null
                }
                ThumbnailResult(bitmap)
            } else {
                writePreparedIfSafe(appContext, file, bitmap)
                ThumbnailResult(bitmap)
            }
        }
    }

    /**
     * Prepares one queued look-ahead item and immediately releases its bitmap. The queue is
     * bounded and never walks the complete library.
     */
    suspend fun prepareIfMissing(
        context: Context,
        uri: String,
        cacheVersion: String = ""
    ): Boolean {
        if (hasPrepared(context, uri, cacheVersion = cacheVersion)) return true
        maybeTrimCache(context.applicationContext)
        if (!hasStorageHeadroom(context)) return false

        // Hand off exclusive ownership of the decoded software bitmap to the async writer so
        // WebP compression never holds the stripe mutex and never allocates an extra copy.
        val result = loadOrCreate(
            context = context,
            uri = Uri.parse(uri),
            widthPx = CACHED_THUMBNAIL_WIDTH,
            heightPx = CACHED_THUMBNAIL_HEIGHT,
            allowHardware = false,
            preferRgb565 = false,
            writeAsync = true,
            retainBitmapForCaller = false,
            cacheVersion = cacheVersion
        )
        result?.bitmap?.let { bitmap ->
            if (!bitmap.isRecycled) bitmap.recycle()
        }
        return true
    }

    /**
     * Prepared thumbnails are reusable app data, not disposable temporary files. Store them
     * under filesDir so Android does not evict the entire library cache under storage pressure.
     * Older versions used cacheDir; promote those entries lazily without rebuilding them.
     */
    internal fun cacheDirectory(context: Context): File =
        File(context.applicationContext.filesDir, DIRECTORY_NAME).also {
            cachedPrimaryDir = it
        }

    internal fun legacyCacheDirectory(context: Context): File =
        File(context.applicationContext.cacheDir, DIRECTORY_NAME).also {
            cachedLegacyDir = it
        }

    private fun hasLegacyCacheFiles(context: Context): Boolean {
        legacyDirMayHaveFiles?.let { return it }
        val legacyDir = legacyCacheDirectory(context)
        val hasFiles = legacyDir.isDirectory && (legacyDir.list()?.isNotEmpty() == true)
        legacyDirMayHaveFiles = hasFiles
        return hasFiles
    }

    /**
     * Deletes all persisted prepared thumbnails (both current filesDir and legacy cacheDir).
     * Returns the number of bytes reclaimed.
     */
    fun clearAll(context: Context): Long {
        val appContext = context.applicationContext
        var freed = 0L
        synchronized(trimLock) {
            writesSinceTrim.set(0)
            listOf(cacheDirectory(appContext), legacyCacheDirectory(appContext)).forEach { dir ->
                if (dir.isDirectory) {
                    dir.listFiles()?.forEach { file ->
                        val size = if (file.isFile) file.length() else 0L
                        if (runCatching { file.deleteRecursively() }.getOrDefault(false)) {
                            freed += size
                        }
                    }
                }
            }
        }
        return freed
    }

    private fun cacheFile(
        context: Context,
        uri: String,
        widthPx: Int,
        heightPx: Int,
        cacheVersion: String = ""
    ): File {
        val (normalizedWidth, normalizedHeight) = normalizedDimensions(widthPx, heightPx)
        val isVideo = VideoThumbnailExtractor.isVideoUri(context, Uri.parse(uri))
        val cacheIdentity = buildCacheIdentity(uri, isVideo, cacheVersion)
        val key = cacheKey(cacheIdentity, normalizedWidth, normalizedHeight)
        return resolveCacheFileForKey(context, key)
    }

    private fun resolveCacheFileForKey(context: Context, key: String): File {
        val persistentFile = File(cacheDirectory(context), "$key.webp")
        if (persistentFile.length() > 0L) return persistentFile

        if (!hasLegacyCacheFiles(context)) return persistentFile
        val legacyFile = File(legacyCacheDirectory(context), "$key.webp")
        if (legacyFile.length() > 0L) {
            val parent = persistentFile.parentFile
            if (parent != null && (parent.isDirectory || parent.mkdirs())) {
                // renameTo is same-volume and normally constant-time. Copy is a safe fallback.
                val promoted = runCatching {
                    legacyFile.renameTo(persistentFile) ||
                        runCatching {
                            legacyFile.copyTo(persistentFile, overwrite = false)
                            legacyFile.delete()
                            true
                        }.getOrDefault(false)
                }.getOrDefault(false)
                if (!promoted && legacyFile.isFile) return legacyFile
            }
        }
        return persistentFile
    }

    /**
     * Use one shared 420px-bounded thumbnail for ordinary grid/card requests so browsing
     * screens reuse the same on-demand disk entry.
     */
    private fun normalizedDimensions(widthPx: Int, heightPx: Int): Pair<Int, Int> {
        val width = widthPx.coerceAtLeast(1)
        val height = heightPx.coerceAtLeast(1)
        val largest = maxOf(width, height)
        return if (largest in 160..CACHED_THUMBNAIL_WIDTH) {
            CACHED_THUMBNAIL_WIDTH to CACHED_THUMBNAIL_HEIGHT
        } else {
            width.coerceIn(96, 512) to height.coerceIn(96, 512)
        }
    }

    private fun cacheKey(uri: String, widthPx: Int, heightPx: Int): String {
        val normalizedWidth = widthPx.coerceIn(96, 512)
        val normalizedHeight = heightPx.coerceIn(96, 512)
        val digest = sha256Local.get() ?: MessageDigest.getInstance("SHA-256")
        digest.reset()
        val bytes = digest.digest("$uri|$normalizedWidth|$normalizedHeight".toByteArray(Charsets.UTF_8))
        val chars = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xff
            chars[i * 2] = HEX_CHARS[v ushr 4]
            chars[i * 2 + 1] = HEX_CHARS[v and 0x0f]
        }
        return String(chars)
    }

    private fun readPrepared(
        file: File,
        allowHardware: Boolean = false,
        preferRgb565: Boolean = false
    ): Bitmap? {
        if (file.length() <= 0L) return null
        val bitmap = runCatching {
            if (allowHardware && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val source = ImageDecoder.createSource(file)
                ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_HARDWARE
                    // Decode opaque thumbnails into 2-byte RGB_565 hardware buffers:
                    // ~2x faster decode and 2x more thumbnails fit in Coil's RAM cache.
                    decoder.memorySizePolicy = ImageDecoder.MEMORY_POLICY_LOW_RAM
                    decoder.isMutableRequired = false
                }
            } else {
                val options = BitmapFactory.Options().apply {
                    inPreferredConfig = if (preferRgb565) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
                }
                BitmapFactory.decodeFile(file.absolutePath, options)
            }
        }.getOrNull()
        if (bitmap != null) {
            val now = System.currentTimeMillis()
            // Coarse access-time updates (6h granularity) provide LRU eviction without
            // issuing filesystem metadata writes on every scroll pass.
            if (now - file.lastModified() >= ACCESS_TIME_TOUCH_INTERVAL_MS) {
                runCatching { file.setLastModified(now) }
            }
        }
        return bitmap
    }

    private fun scheduleInitialTrim(context: Context) {
        if (initialTrimScheduled.compareAndSet(false, true)) {
            diskWriteScope.launch {
                trimCacheLocked(context.applicationContext)
            }
        }
    }

    /**
     * Atomically publish [bitmap] to [file] using a unique temporary name so concurrent
     * writers for different keys (or a rare same-key race) never share a .tmp path.
     */
    private fun writePreparedIfSafe(
        context: Context,
        file: File,
        bitmap: Bitmap
    ) {
        maybeTrimCache(context.applicationContext, afterWrite = false)
        if (!hasStorageHeadroom(context)) return
        if (bitmap.isRecycled) return
        val parent = file.parentFile ?: return
        if (!parent.exists() && !parent.mkdirs()) return

        // Unique temp name prevents two writers from truncating the same .tmp file.
        val temporary = File(
            parent,
            file.nameWithoutExtension + "." + UUID.randomUUID().toString().take(8) + ".tmp"
        )
        runCatching {
            temporary.delete()
            FileOutputStream(temporary).use { stream ->
                val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    Bitmap.CompressFormat.WEBP_LOSSY
                } else {
                    @Suppress("DEPRECATION")
                    Bitmap.CompressFormat.WEBP
                }
                if (!bitmap.compress(format, WEBP_QUALITY, stream)) {
                    throw IllegalStateException("Could not encode prepared thumbnail")
                }
            }

            if (!temporary.renameTo(file)) {
                // A prior file can exist after an interrupted write or concurrent process restart.
                file.delete()
                if (!temporary.renameTo(file)) {
                    temporary.delete()
                    return@runCatching
                }
            }
            // A newly written file already carries its creation timestamp.
        }
        if (temporary.exists()) runCatching { temporary.delete() }
        if (file.isFile && file.length() > 0L) {
            maybeTrimCache(context.applicationContext, afterWrite = true)
        }
    }

    /**
     * Bound persistent thumbnail storage. The first request schedules a background trim of
     * any cache left by older versions; subsequent trims run periodically after successful
     * writes, not on every frame. Both the current filesDir store and the legacy cacheDir
     * store are size-accounted so promotion does not leave an unbounded legacy tree.
     */
    private fun maybeTrimCache(context: Context, afterWrite: Boolean = false) {
        // First trim is owned exclusively by scheduleInitialTrim so we never CAS-race the flag.
        if (!initialTrimScheduled.get()) {
            scheduleInitialTrim(context)
            return
        }
        val periodicCheck = afterWrite && writesSinceTrim.incrementAndGet() >= CACHE_TRIM_WRITE_INTERVAL
        if (!periodicCheck) return
        if (com.amresalehin.emregallery.core.ui.UiResponsivenessCoordinator.isUiBusy.value) return
        trimCacheLocked(context)
    }

    private fun trimCacheLocked(context: Context) {
        synchronized(trimLock) {
            writesSinceTrim.set(0)
            val primary = cacheDirectory(context)
            val legacy = legacyCacheDirectory(context)

            val files = mutableListOf<File>()
            primary.listFiles()
                ?.filterTo(files) { it.isFile && it.extension.equals("webp", ignoreCase = true) }
            legacy.listFiles()
                ?.filterTo(files) { it.isFile && it.extension.equals("webp", ignoreCase = true) }

            if (files.isEmpty()) return
            var totalBytes = files.sumOf { it.length() }
            if (totalBytes <= MAX_CACHE_BYTES) return

            // Oldest access timestamp first. Prefer deleting legacy entries before primary
            // ones when timestamps are equal so the durable store is preserved longer.
            val ordered = files.sortedWith(
                compareBy<File> { it.lastModified() }
                    .thenBy { if (it.parentFile == legacy) 0 else 1 }
            )
            for (file in ordered) {
                if (totalBytes <= CACHE_TRIM_TARGET_BYTES) break
                val size = file.length()
                if (runCatching { file.delete() }.getOrDefault(false)) {
                    totalBytes -= size
                }
            }
        }
    }

    private suspend fun loadMediaStoreThumbnail(
        context: Context,
        uri: Uri,
        widthPx: Int,
        heightPx: Int
    ): Bitmap? {
        val targetWidth = widthPx.coerceIn(96, 512)
        val targetHeight = heightPx.coerceIn(96, 512)

        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val signal = CancellationSignal()
                val job = currentCoroutineContext()[Job]
                val cancellationHandle = job?.invokeOnCompletion { cause ->
                    if (cause is CancellationException) signal.cancel()
                }
                try {
                    context.contentResolver.loadThumbnail(uri, Size(targetWidth, targetHeight), signal)
                } finally {
                    cancellationHandle?.dispose()
                }
            } else {
                val id = runCatching { android.content.ContentUris.parseId(uri) }.getOrDefault(-1L)
                if (id < 0L) {
                    null
                } else {
                    MediaStore.Images.Thumbnails.getThumbnail(
                        context.contentResolver, id, MediaStore.Images.Thumbnails.MINI_KIND, null
                    )
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (cancelled: OperationCanceledException) {
            throw CancellationException("Thumbnail fetch cancelled", cancelled)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            runCatching { android.util.Log.w("PreparedThumbnailCache", "Suppressed exception: ${e.message}", e) }
            null
        }
    }
}


/**
 * Single low-priority worker for a bounded scroll look-ahead queue.
 *
 * It never receives or retains the complete media library. New look-ahead windows replace
 * old work, and visible thumbnail requests always pre-empt background preparation.
 */
object ThumbnailPrewarmManager {
    // A small queue avoids turning an idle gallery into a sustained thumbnail-encoding job.
    private const val MAX_QUEUED_ITEMS = DEFAULT_DISK_MAX_ITEMS

    private val scope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + Dispatchers.IO
    )
    private val lock = Any()
    private var worker: Job? = null
    private var appContext: Context? = null
    private var isGalleryActive = true
    private var activeVisibleRequests = 0

    private val priorityQueue = java.util.ArrayDeque<MediaItem>()
    private val queuedPriorityUris = HashSet<String>()

    fun hasActiveVisibleRequests(): Boolean = synchronized(lock) { activeVisibleRequests > 0 }

    private fun canRunLocked(): Boolean =
        shouldAllowBackgroundThumbnailPreparation(activeVisibleRequests, isGalleryActive) &&
            !com.amresalehin.emregallery.core.ui.UiResponsivenessCoordinator.isUiBusy.value

    fun setActive(context: Context, active: Boolean) {
        synchronized(lock) {
            appContext = context.applicationContext
            isGalleryActive = active
            if (!active) {
                priorityQueue.clear()
                queuedPriorityUris.clear()
                worker?.cancel()
            } else {
                ensureWorkerLocked()
            }
        }
    }

    suspend fun <T> withVisibleRequest(block: suspend () -> T): T {
        synchronized(lock) {
            activeVisibleRequests++
            // Visible cells must never queue behind speculative disk preparation. Cancelling
            // the one low-priority worker releases its per-thumbnail lock so the foreground
            // request can decode the item immediately; the remaining queue resumes when idle.
            worker?.cancel()
        }
        try {
            return block()
        } finally {
            synchronized(lock) {
                activeVisibleRequests = (activeVisibleRequests - 1).coerceAtLeast(0)
                ensureWorkerLocked()
            }
        }
    }

    /** Replace stale work with at most [MAX_QUEUED_ITEMS] items near the current viewport. */
    fun prioritize(context: Context, items: List<MediaItem>) {
        synchronized(lock) {
            appContext = context.applicationContext
            priorityQueue.clear()
            queuedPriorityUris.clear()
            // Prewarm both videos (first) and cold still photos during idle gaps; visible
            // requests and active scrolling always pre-empt this single background worker.
            boundedThumbnailLookAhead(items.sortedByDescending { it.isVideo }, MAX_QUEUED_ITEMS)
                .forEach { item ->
                    priorityQueue.addLast(item)
                    queuedPriorityUris.add(item.uri)
                }
            ensureWorkerLocked()
        }
    }

    private fun ensureWorkerLocked() {
        val context = appContext ?: return
        if (!canRunLocked() || worker != null || priorityQueue.isEmpty()) return

        val launched = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            runWorker(context)
        }
        worker = launched
        launched.start()
    }

    private suspend fun runWorker(context: Context) {
        val thisJob = currentCoroutineContext()[Job]
        try {
            while (true) {
                currentCoroutineContext().ensureActive()
                val item = synchronized(lock) {
                    if (!canRunLocked()) {
                        null
                    } else {
                        priorityQueue.pollFirst()?.also { queuedPriorityUris.remove(it.uri) }
                    }
                } ?: break

                try {
                    val prepared = PreparedThumbnailCache.prepareIfMissing(
                        context = context,
                        uri = item.uri,
                        cacheVersion = com.amresalehin.emregallery.core.media.ThumbnailUtils.thumbnailVersionToken(item)
                    )
                    if (!prepared && !PreparedThumbnailCache.hasStorageHeadroom(context)) {
                        synchronized(lock) {
                            priorityQueue.clear()
                            queuedPriorityUris.clear()
                        }
                        break
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    runCatching { android.util.Log.w("PreparedThumbnailCache", "Suppressed exception: ${e.message}", e) }
                    // A failed speculative thumbnail is retried naturally on a visible request.
                }
                yield()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } finally {
            synchronized(lock) {
                if (worker === thisJob) worker = null
                ensureWorkerLocked()
            }
        }
    }
}
