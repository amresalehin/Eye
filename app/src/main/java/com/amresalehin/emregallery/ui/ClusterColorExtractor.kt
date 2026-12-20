package com.amresalehin.emregallery.ui

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.ui.graphics.Color
import com.amresalehin.emregallery.data.PreparedThumbnailCache
import com.amresalehin.emregallery.semantic.EmbeddingCluster
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Extracts a harmonious, theme-safe dominant chromatic color for each [EmbeddingCluster]
 * from its medoid cover thumbnail ([EmbeddingCluster.coverUri]).
 *
 * Uses a fast 16x16 stride sample over the cached 420px thumbnail in [PreparedThumbnailCache]
 * (zero extra disk files, <0.05ms per cluster) with saturation-weighted 12-bin hue voting
 * so opposing colors (e.g. blue sky + warm sand) don't average into muddy grey.
 */
internal object ClusterColorExtractor {

    private const val MAX_CACHE_ENTRIES = 512
    private const val MAX_EXTRACTED_CLUSTERS = 64
    private const val SAMPLE_GRID = 16
    private const val HUE_BINS = 12
    private val NEUTRAL_SLATE_FALLBACK = Color(0xFF7D8FA3)

    private val uriColorCache = ConcurrentHashMap<String, Color>()

    suspend fun extractClusterColors(
        context: Context,
        clusters: List<EmbeddingCluster>,
        fallbackForCluster: (Int) -> Color
    ): Map<Int, Color> = withContext(Dispatchers.IO) {
        if (clusters.isEmpty()) return@withContext emptyMap()
        val appContext = context.applicationContext
        val result = HashMap<Int, Color>(clusters.size)

        // Prioritize largest clusters first so major territories color in immediately
        val prioritized = clusters
            .sortedByDescending { it.memberUris.size }
            .take(MAX_EXTRACTED_CLUSTERS)

        for (cluster in prioritized) {
            coroutineContext.ensureActive()
            val uri = cluster.coverUri
            if (uri.isBlank()) {
                result[cluster.id] = fallbackForCluster(cluster.id)
                continue
            }
            val cached = uriColorCache[uri]
            if (cached != null) {
                result[cluster.id] = cached
                continue
            }
            val extracted = extractFromUri(appContext, uri) ?: fallbackForCluster(cluster.id)
            if (uriColorCache.size >= MAX_CACHE_ENTRIES) {
                uriColorCache.clear()
            }
            uriColorCache[uri] = extracted
            result[cluster.id] = extracted
        }
        result
    }

    private suspend fun extractFromUri(appContext: Context, uriString: String): Color? {
        val parsed = runCatching { Uri.parse(uriString) }.getOrNull() ?: return null
        val prepared = runCatching {
            PreparedThumbnailCache.loadOrCreate(
                context = appContext,
                uri = parsed,
                widthPx = ThumbnailUtils.THUMBNAIL_DIMENSION,
                heightPx = ThumbnailUtils.THUMBNAIL_DIMENSION,
                allowHardware = false,
                preferRgb565 = true,
                writeAsync = true
            )
        }.getOrNull() ?: return null

        val bmp = prepared.bitmap
        return try {
            extractDominantChromaticColor(bmp)
        } finally {
            if (!bmp.isRecycled) bmp.recycle()
        }
    }

    internal fun extractDominantChromaticColor(bitmap: Bitmap): Color {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return NEUTRAL_SLATE_FALLBACK

        val stepX = max(1, w / SAMPLE_GRID)
        val stepY = max(1, h / SAMPLE_GRID)

        val binWeight = FloatArray(HUE_BINS)
        val binR = FloatArray(HUE_BINS)
        val binG = FloatArray(HUE_BINS)
        val binB = FloatArray(HUE_BINS)
        var totalChromaticWeight = 0f

        val hsv = FloatArray(3)
        var y = stepY / 2
        while (y < h) {
            var x = stepX / 2
            while (x < w) {
                val pixel = bitmap.getPixel(x, y)
                val r = (pixel shr 16) and 0xFF
                val g = (pixel shr 8) and 0xFF
                val b = pixel and 0xFF
                android.graphics.Color.RGBToHSV(r, g, b, hsv)
                val hue = hsv[0] // 0..360
                val sat = hsv[1] // 0..1
                val value = hsv[2] // 0..1

                // Skip deep shadows and blown-out white backgrounds
                if (value >= 0.14f && !(value > 0.96f && sat < 0.08f)) {
                    val valueWeight = 1f - abs(value - 0.58f) * 0.55f
                    val weight = (0.08f + sat * sat * 2.4f) * valueWeight.coerceAtLeast(0.2f)
                    if (sat >= 0.12f) {
                        val bin = ((hue / 360f) * HUE_BINS).toInt().coerceIn(0, HUE_BINS - 1)
                        binWeight[bin] += weight
                        binR[bin] += r * weight
                        binG[bin] += g * weight
                        binB[bin] += b * weight
                        totalChromaticWeight += weight
                    }
                }
                x += stepX
            }
            y += stepY
        }

        // Pure monochrome / document / whiteboard clusters get a clean neutral slate
        if (totalChromaticWeight < 1.2f) {
            return NEUTRAL_SLATE_FALLBACK
        }

        var bestBin = 0
        var bestW = -1f
        for (i in 0 until HUE_BINS) {
            if (binWeight[i] > bestW) {
                bestW = binWeight[i]
                bestBin = i
            }
        }
        if (bestW <= 0f) return NEUTRAL_SLATE_FALLBACK

        val avgR = (binR[bestBin] / bestW).toInt().coerceIn(0, 255)
        val avgG = (binG[bestBin] / bestW).toInt().coerceIn(0, 255)
        val avgB = (binB[bestBin] / bestW).toInt().coerceIn(0, 255)

        // Clamp saturation and brightness into a cohesive, theme-safe palette range
        android.graphics.Color.RGBToHSV(avgR, avgG, avgB, hsv)
        hsv[1] = hsv[1].coerceIn(0.32f, 0.78f)
        hsv[2] = hsv[2].coerceIn(0.48f, 0.86f)
        return Color(android.graphics.Color.HSVToColor(hsv))
    }
}
