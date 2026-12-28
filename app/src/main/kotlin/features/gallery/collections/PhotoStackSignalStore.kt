package com.amresalehin.emregallery.gallery.collections

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import com.amresalehin.emregallery.people.engine.FaceImageDecoder
import com.amresalehin.emregallery.ai.embeddings.QuantizedVector
import com.amresalehin.emregallery.ai.embeddings.SemanticEmbeddingStore
import com.amresalehin.emregallery.ai.embeddings.SemanticIndexingSettings
import com.amresalehin.emregallery.ai.embeddings.SemanticModelProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.coroutineContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import com.amresalehin.emregallery.core.catalog.MediaItem
import com.amresalehin.emregallery.core.media.PreparedThumbnailCache
import com.amresalehin.emregallery.gallery.locked.*

/**
 * Loads and caches visual signals (semantic embeddings + persisted perceptual fingerprints)
 * for [PhotoStackEngine] without blocking the main thread.
 *
 * Performance design:
 * - Semantic embeddings are read once from [SemanticEmbeddingStore] and refreshed only when
 *   the active model or indexed count changes.
 * - Perceptual fingerprints are computed ONLY for candidate photos that have a temporal neighbor
 *   within the stacking window, reading already-prepared 420px WebP thumbnails first before
 *   falling back to a tiny 64px oriented decode.
 * - Fingerprints are persisted to a compact binary cache (`photo_stack_fingerprints_v1.bin`)
 *   keyed by `(uri, sizeBytes, dateModifiedSeconds)` so subsequent app launches are instant.
 */
object PhotoStackSignalStore {
    private const val CACHE_FILE_NAME = "photo_stack_fingerprints_v1.bin"
    private const val CACHE_MAGIC = 0x50534631 // "PSF1"
    private const val CACHE_VERSION = 1
    private const val MAX_PERSISTED_ENTRIES = 25_000
    private const val PROGRESSIVE_BATCH_SIZE = 48
    private const val THUMBNAIL_DIM = 420

    private data class CachedFingerprintEntry(
        val versionToken: String,
        val fingerprint: PerceptualFingerprint
    )

    private val fingerprintCache = ConcurrentHashMap<String, CachedFingerprintEntry>()
    private val diskLoaded = AtomicBoolean(false)
    private val diskLock = Any()

    @Volatile
    private var cachedEmbeddingModelId: String = ""

    @Volatile
    private var cachedEmbeddingIndexedCount: Int = -1

    @Volatile
    private var cachedEmbeddings: Map<String, QuantizedVector> = emptyMap()

    /**
     * Non-blocking snapshot of currently loaded signals for immediate UI projection
     * (e.g., when transitioning from HomeScreen into ViewerScreen).
     */
    fun peekCachedSignals(): PhotoStackVisualSignals {
        val embeddings = cachedEmbeddings
        val fingerprints = snapshotFingerprints()
        return if (embeddings.isEmpty() && fingerprints.isEmpty()) {
            PhotoStackVisualSignals.EMPTY
        } else {
            PhotoStackVisualSignals(embeddings = embeddings, fingerprints = fingerprints)
        }
    }

    /**
     * Loads semantic embeddings and computes any missing perceptual fingerprints for candidate
     * photos in [media] that have a temporal neighbor within [maxWindowMillis].
     */
    suspend fun loadSignalsForMedia(
        context: Context,
        media: List<MediaItem>,
        maxWindowMillis: Long = PhotoStackEngine.DEFAULT_MAX_WINDOW_MILLIS,
        onProgressiveUpdate: ((PhotoStackVisualSignals) -> Unit)? = null
    ): PhotoStackVisualSignals = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        ensureDiskCacheLoaded(appCtx)

        val embeddings = loadEmbeddingsIfNeeded(appCtx)
        val initialSignals = PhotoStackVisualSignals(
            embeddings = embeddings,
            fingerprints = snapshotFingerprints()
        )
        if (!initialSignals.isEmpty) {
            onProgressiveUpdate?.invoke(initialSignals)
        }

        // First compute fingerprints for temporal-neighbor candidates without semantic embeddings.
        val unembeddedCandidates = PhotoStackEngine.findFingerprintCandidates(
            sortedMedia = media,
            existingEmbeddings = embeddings,
            maxWindowMillis = maxWindowMillis,
            includeEmbeddedItems = false
        )
        var dirty = computeMissingFingerprints(
            appCtx = appCtx,
            candidates = unembeddedCandidates,
            embeddings = embeddings,
            onProgressiveUpdate = onProgressiveUpdate
        )

        // Also opportunistically fingerprint embedded temporal-neighbor candidates whose prepared
        // thumbnails are already on disk (ultra-fast ~1ms) to strengthen the screenshot guard.
        if (embeddings.isNotEmpty()) {
            val embeddedCandidates = PhotoStackEngine.findFingerprintCandidates(
                sortedMedia = media,
                existingEmbeddings = embeddings,
                maxWindowMillis = maxWindowMillis,
                includeEmbeddedItems = true
            ).filter { item ->
                embeddings.containsKey(item.uri) &&
                    !hasValidCachedFingerprint(item) &&
                    PreparedThumbnailCache.hasPreparedFileFast(
                        context = appCtx,
                        uri = item.uri,
                        widthPx = THUMBNAIL_DIM,
                        heightPx = THUMBNAIL_DIM,
                        cacheVersion = versionToken(item)
                    )
            }
            if (embeddedCandidates.isNotEmpty()) {
                val extraDirty = computeMissingFingerprints(
                    appCtx = appCtx,
                    candidates = embeddedCandidates,
                    embeddings = embeddings,
                    onProgressiveUpdate = onProgressiveUpdate
                )
                dirty = dirty || extraDirty
            }
        }

        if (dirty) {
            saveDiskCache(appCtx)
        }

        PhotoStackVisualSignals(
            embeddings = embeddings,
            fingerprints = snapshotFingerprints()
        )
    }

    private suspend fun computeMissingFingerprints(
        appCtx: Context,
        candidates: List<MediaItem>,
        embeddings: Map<String, QuantizedVector>,
        onProgressiveUpdate: ((PhotoStackVisualSignals) -> Unit)?
    ): Boolean {
        var addedSinceEmit = 0
        var anyAdded = false
        for (item in candidates) {
            coroutineContext.ensureActive()
            if (hasValidCachedFingerprint(item)) continue
            val fp = computeFingerprint(appCtx, item) ?: continue
            fingerprintCache[item.uri] = CachedFingerprintEntry(
                versionToken = versionToken(item),
                fingerprint = fp
            )
            anyAdded = true
            addedSinceEmit++
            if (addedSinceEmit >= PROGRESSIVE_BATCH_SIZE) {
                addedSinceEmit = 0
                onProgressiveUpdate?.invoke(
                    PhotoStackVisualSignals(
                        embeddings = embeddings,
                        fingerprints = snapshotFingerprints()
                    )
                )
            }
        }
        return anyAdded
    }

    private fun hasValidCachedFingerprint(item: MediaItem): Boolean {
        val existing = fingerprintCache[item.uri] ?: return false
        return existing.versionToken == versionToken(item)
    }

    private fun snapshotFingerprints(): Map<String, PerceptualFingerprint> {
        if (fingerprintCache.isEmpty()) return emptyMap()
        val copy = HashMap<String, PerceptualFingerprint>(fingerprintCache.size)
        for ((uri, entry) in fingerprintCache) {
            copy[uri] = entry.fingerprint
        }
        return copy
    }

    private fun loadEmbeddingsIfNeeded(appCtx: Context): Map<String, QuantizedVector> {
        return runCatching {
            val embeddingStore = SemanticEmbeddingStore.getInstance(appCtx)
            val selectedProfile = SemanticIndexingSettings.getSelectedProfile(appCtx)
            var resolvedProfile = selectedProfile
            var indexedCount = embeddingStore.getTotalIndexedCount(selectedProfile.visionModelId)

            if (indexedCount <= 0) {
                val fallback = SemanticModelProfile.entries.firstOrNull { profile ->
                    profile != selectedProfile &&
                        embeddingStore.getTotalIndexedCount(profile.visionModelId) > 0
                }
                if (fallback != null) {
                    resolvedProfile = fallback
                    indexedCount = embeddingStore.getTotalIndexedCount(fallback.visionModelId)
                }
            }

            if (indexedCount <= 0) {
                cachedEmbeddingModelId = resolvedProfile.visionModelId
                cachedEmbeddingIndexedCount = 0
                cachedEmbeddings = emptyMap()
                return@runCatching emptyMap()
            }

            if (cachedEmbeddingModelId == resolvedProfile.visionModelId &&
                cachedEmbeddingIndexedCount == indexedCount &&
                cachedEmbeddings.isNotEmpty()
            ) {
                return@runCatching cachedEmbeddings
            }

            val raw = embeddingStore.getAllQuantizedVectors(resolvedProfile.visionModelId)
            val nonEmpty = raw.filter { it.key.isNotBlank() && it.value.dim > 0 }
            val expectedDim = selectConsistentDimension(nonEmpty.values)
            val valid = if (expectedDim > 0) {
                nonEmpty.filterValues { it.dim == expectedDim }
            } else {
                emptyMap()
            }
            cachedEmbeddingModelId = resolvedProfile.visionModelId
            cachedEmbeddingIndexedCount = indexedCount
            cachedEmbeddings = valid
            valid
        }.getOrDefault(cachedEmbeddings)
    }

    private fun selectConsistentDimension(vectors: Collection<QuantizedVector>): Int {
        if (vectors.isEmpty()) return 0
        val counts = HashMap<Int, Int>()
        for (vec in vectors) {
            if (vec.dim > 0) {
                counts[vec.dim] = (counts[vec.dim] ?: 0) + 1
            }
        }
        return counts.maxByOrNull { it.value }?.key ?: 0
    }

    private fun computeFingerprint(appCtx: Context, item: MediaItem): PerceptualFingerprint? {
        val uri = runCatching { Uri.parse(item.uri) }.getOrNull() ?: return null
        val version = versionToken(item)

        // Fast path: reuse already-prepared oriented WebP thumbnail from disk cache.
        val preparedBitmap = runCatching {
            PreparedThumbnailCache.readPreparedOnly(
                context = appCtx,
                uri = uri,
                widthPx = THUMBNAIL_DIM,
                heightPx = THUMBNAIL_DIM,
                allowHardware = false,
                preferRgb565 = false,
                cacheVersion = version
            )?.bitmap
        }.getOrNull()

        val sourceBitmap = preparedBitmap ?: runCatching {
            FaceImageDecoder.decodeOrientedImage(
                context = appCtx,
                uri = uri,
                maxDimension = 64
            )?.bitmap
        }.getOrNull() ?: return null

        return try {
            extractFingerprint(sourceBitmap)
        } finally {
            if (!sourceBitmap.isRecycled) {
                sourceBitmap.recycle()
            }
        }
    }

    internal fun extractFingerprint(bitmap: Bitmap): PerceptualFingerprint? {
        if (bitmap.width <= 0 || bitmap.height <= 0) return null
        var scaled16: Bitmap? = null
        var scaled9x8: Bitmap? = null
        var scaled8x9: Bitmap? = null
        return try {
            scaled9x8 = Bitmap.createScaledBitmap(bitmap, 9, 8, true)
            var hHash = 0L
            var hBit = 0
            for (y in 0 until 8) {
                for (x in 0 until 8) {
                    val left = luminance(scaled9x8.getPixel(x, y))
                    val right = luminance(scaled9x8.getPixel(x + 1, y))
                    if (left > right) {
                        hHash = hHash or (1L shl hBit)
                    }
                    hBit++
                }
            }

            scaled8x9 = Bitmap.createScaledBitmap(bitmap, 8, 9, true)
            var vHash = 0L
            var vBit = 0
            for (y in 0 until 8) {
                for (x in 0 until 8) {
                    val top = luminance(scaled8x9.getPixel(x, y))
                    val bottom = luminance(scaled8x9.getPixel(x, y + 1))
                    if (top > bottom) {
                        vHash = vHash or (1L shl vBit)
                    }
                    vBit++
                }
            }

            scaled16 = Bitmap.createScaledBitmap(bitmap, 16, 16, true)
            val colorGrid = ByteArray(PerceptualFingerprint.COLOR_GRID_BYTES)
            val histCounts = IntArray(PerceptualFingerprint.COLOR_HIST_BYTES)

            for (cellY in 0 until 4) {
                for (cellX in 0 until 4) {
                    var sumR = 0
                    var sumG = 0
                    var sumB = 0
                    val startY = cellY * 4
                    val startX = cellX * 4
                    for (py in startY until startY + 4) {
                        for (px in startX until startX + 4) {
                            val argb = scaled16.getPixel(px, py)
                            val r = Color.red(argb)
                            val g = Color.green(argb)
                            val b = Color.blue(argb)
                            sumR += r
                            sumG += g
                            sumB += b
                            histCounts[classifyColorBin(r, g, b)]++
                        }
                    }
                    val base = (cellY * 4 + cellX) * 3
                    colorGrid[base] = (sumR / 16).coerceIn(0, 255).toByte()
                    colorGrid[base + 1] = (sumG / 16).coerceIn(0, 255).toByte()
                    colorGrid[base + 2] = (sumB / 16).coerceIn(0, 255).toByte()
                }
            }

            val colorHist = ByteArray(PerceptualFingerprint.COLOR_HIST_BYTES)
            val totalPixels = 256f
            for (bin in 0 until PerceptualFingerprint.COLOR_HIST_BYTES) {
                val scaled = ((histCounts[bin] / totalPixels) * 255f).roundToInt().coerceIn(0, 255)
                colorHist[bin] = scaled.toByte()
            }

            PerceptualFingerprint(
                hHash = hHash,
                vHash = vHash,
                colorGrid = colorGrid,
                colorHist = colorHist
            )
        } catch (_: Throwable) {
            null
        } finally {
            if (scaled16 != null && scaled16 !== bitmap && !scaled16.isRecycled) scaled16.recycle()
            if (scaled9x8 != null && scaled9x8 !== bitmap && !scaled9x8.isRecycled) scaled9x8.recycle()
            if (scaled8x9 != null && scaled8x9 !== bitmap && !scaled8x9.isRecycled) scaled8x9.recycle()
        }
    }

    /**
     * Maps an RGB pixel into 16 bins:
     * - Bins 0..11: 12 hue sectors (30 degrees each) for chromatic pixels.
     * - Bins 12..15: 4 luminance quartiles for low-saturation / grayscale pixels.
     */
    private fun classifyColorBin(r: Int, g: Int, b: Int): Int {
        val maxC = max(r, max(g, b))
        val minC = min(r, min(g, b))
        val delta = maxC - minC
        val saturation = if (maxC == 0) 0f else delta.toFloat() / maxC.toFloat()
        if (saturation < 0.16f || delta < 18) {
            val lum = (r * 299 + g * 587 + b * 114) / 1000
            return 12 + (lum / 64).coerceIn(0, 3)
        }
        val hueDeg = when (maxC) {
            r -> 60f * (((g - b).toFloat() / delta.toFloat()) % 6f)
            g -> 60f * (((b - r).toFloat() / delta.toFloat()) + 2f)
            else -> 60f * (((r - g).toFloat() / delta.toFloat()) + 4f)
        }
        val normalizedHue = ((hueDeg % 360f) + 360f) % 360f
        return (normalizedHue / 30f).toInt().coerceIn(0, 11)
    }

    private fun luminance(argb: Int): Int =
        (Color.red(argb) * 299 + Color.green(argb) * 587 + Color.blue(argb) * 114) / 1000

    private fun versionToken(item: MediaItem): String =
        "${item.dateModifiedSeconds}_${item.sizeBytes}"

    private fun ensureDiskCacheLoaded(appCtx: Context) {
        if (!diskLoaded.compareAndSet(false, true)) return
        synchronized(diskLock) {
            val file = File(appCtx.filesDir, CACHE_FILE_NAME)
            if (!file.isFile || file.length() <= 12L) return
            runCatching {
                DataInputStream(BufferedInputStream(FileInputStream(file))).use { input ->
                    val magic = input.readInt()
                    val version = input.readInt()
                    if (magic != CACHE_MAGIC || version != CACHE_VERSION) return
                    val count = input.readInt().coerceIn(0, MAX_PERSISTED_ENTRIES)
                    repeat(count) {
                        val uri = input.readUTF()
                        val token = input.readUTF()
                        val hHash = input.readLong()
                        val vHash = input.readLong()
                        val grid = ByteArray(PerceptualFingerprint.COLOR_GRID_BYTES)
                        input.readFully(grid)
                        val hist = ByteArray(PerceptualFingerprint.COLOR_HIST_BYTES)
                        input.readFully(hist)
                        fingerprintCache[uri] = CachedFingerprintEntry(
                            versionToken = token,
                            fingerprint = PerceptualFingerprint(
                                hHash = hHash,
                                vHash = vHash,
                                colorGrid = grid,
                                colorHist = hist
                            )
                        )
                    }
                }
            }
        }
    }

    private fun saveDiskCache(appCtx: Context) {
        synchronized(diskLock) {
            runCatching {
                val entries = fingerprintCache.entries.take(MAX_PERSISTED_ENTRIES)
                val dest = File(appCtx.filesDir, CACHE_FILE_NAME)
                val tmp = File(appCtx.filesDir, "$CACHE_FILE_NAME.tmp")
                DataOutputStream(BufferedOutputStream(FileOutputStream(tmp))).use { out ->
                    out.writeInt(CACHE_MAGIC)
                    out.writeInt(CACHE_VERSION)
                    out.writeInt(entries.size)
                    for ((uri, entry) in entries) {
                        out.writeUTF(uri)
                        out.writeUTF(entry.versionToken)
                        out.writeLong(entry.fingerprint.hHash)
                        out.writeLong(entry.fingerprint.vHash)
                        out.write(entry.fingerprint.colorGrid)
                        out.write(entry.fingerprint.colorHist)
                    }
                }
                if (dest.exists()) dest.delete()
                tmp.renameTo(dest)
            }
        }
    }
}
