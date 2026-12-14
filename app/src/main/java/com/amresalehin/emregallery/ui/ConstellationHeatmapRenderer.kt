package com.amresalehin.emregallery.ui

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Offset
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure zoom-adaptive Gaussian density heatmap engine for the Constellation screen,
 * modeled directly on [PhotoHeatmapOverlay]:
 *
 * - At overview zoom, broad Gaussian kernels merge nearby nodes into smooth semantic
 *   density clouds (violet -> purple -> magenta -> warm yellow core).
 * - As the user zooms in, the kernel radius/sigma tighten smoothly via cubic smoothstep
 *   and the sampling grid switches from coarse (8px) to fine (4px), naturally resolving
 *   broad clouds into localized halos behind individual thumbnail nodes.
 * - Uses a fixed logarithmic reference density so one extreme hub cannot wash out smaller nodes.
 */
internal data class ConstellationHeatmapPoint(
    val x: Float,
    val y: Float,
    val weight: Float,
    /** Dynamic 24-bit RGB (0x00RRGGBB) derived from the photo cluster; -1 falls back to legacy ramp. */
    val colorRgb: Int = -1
)

internal data class ConstellationHeatmapKernel(
    val radiusPx: Float,
    val sigmaPx: Float,
    val gridCell: Int,
    val blurSigma: Float
)

internal data class ConstellationHeatmapKey(
    val width: Int,
    val height: Int,
    val zoomBucket: Int,
    val panXBucket: Int,
    val panYBucket: Int,
    val contentSignature: Int
)

internal data class RenderedConstellationHeatmap(
    val key: ConstellationHeatmapKey,
    val bitmap: Bitmap,
    val capturedScale: Float,
    val capturedPan: Offset
)

internal object ConstellationHeatmapRenderer {
    const val MIN_SCALE = 0.45f
    const val MAX_SCALE = 4.0f
    private const val FINE_GRID_FRACTION = 0.62f
    private const val GRID_CELL = 8
    private const val FINE_GRID_CELL = 4
    private const val MAX_KERNEL_RADIUS_DP = 44f
    private const val MIN_KERNEL_RADIUS_DP = 16f
    private const val MAX_KERNEL_SIGMA_DP = 16f
    private const val MIN_KERNEL_SIGMA_DP = 6.5f
    private const val KERNEL_SUPPORT_MULTIPLIER = 2.2f
    private const val BLUR_RADIUS = 2
    private const val BLUR_SIGMA = 0.85f
    private const val FINE_BLUR_SIGMA = 0.65f
    private const val REFERENCE_DENSITY = 5f
    private val LN_REFERENCE_DENSITY = ln(1f + REFERENCE_DENSITY)
    private const val MIN_VISIBLE_DENSITY = 0.012f
    private const val ALPHA_START = 0.025f
    private const val ALPHA_FULL = 0.9f
    private const val MAX_HEAT_ALPHA = 168f

    private val LOG_MIN_SCALE = ln(MIN_SCALE)
    private val LOG_MAX_SCALE = ln(MAX_SCALE)

    private val COLOR_STOPS = listOf(
        0.0f to packRgb(116, 87, 217),   // violet
        0.18f to packRgb(149, 96, 233),  // purple
        0.40f to packRgb(214, 107, 234), // magenta-pink
        0.62f to packRgb(245, 141, 203), // pink
        0.80f to packRgb(250, 155, 169), // warm pink
        0.92f to packRgb(249, 199, 106), // warm yellow
        1.0f to packRgb(255, 231, 123)   // pale yellow core
    )

    // Keep color construction independent of android.graphics.Color so the heatmap's
    // deterministic math and palette can be exercised by local JVM unit tests.
    private fun packRgb(red: Int, green: Int, blue: Int): Int =
        packArgb(255, red, green, blue)

    private fun packArgb(alpha: Int, red: Int, green: Int, blue: Int): Int =
        (alpha shl 24) or (red shl 16) or (green shl 8) or blue

    /** Normalized logarithmic zoom progress in `[0f, 1f]` across `[MIN_SCALE, MAX_SCALE]`. */
    fun zoomFraction(scale: Float): Float {
        val clamped = scale.coerceIn(MIN_SCALE, MAX_SCALE)
        return ((ln(clamped) - LOG_MIN_SCALE) / (LOG_MAX_SCALE - LOG_MIN_SCALE)).coerceIn(0f, 1f)
    }

    /** Smoothstep-adapted Gaussian kernel matching [PhotoHeatmapOverlay.kernelForZoom]. */
    fun kernelForScale(scale: Float, densityPxPerDp: Float): ConstellationHeatmapKernel {
        val fraction = zoomFraction(scale)
        val eased = fraction * fraction * (3f - 2f * fraction)
        val d = densityPxPerDp.coerceAtLeast(1f)
        val radiusDp = lerp(MAX_KERNEL_RADIUS_DP, MIN_KERNEL_RADIUS_DP, eased)
        val sigmaDp = lerp(MAX_KERNEL_SIGMA_DP, MIN_KERNEL_SIGMA_DP, eased)
        val fine = fraction >= FINE_GRID_FRACTION
        return ConstellationHeatmapKernel(
            radiusPx = radiusDp * d,
            sigmaPx = sigmaDp * d,
            gridCell = if (fine) FINE_GRID_CELL else GRID_CELL,
            blurSigma = if (fine) FINE_BLUR_SIGMA else BLUR_SIGMA
        )
    }

    /**
     * Smooth zoom-adaptive reveal for circular node thumbnails over the heatmap:
     * - Overview (`scale <= 0.85`): `0f` (clean semantic heatmap clouds without overlap clutter)
     * - Transition (`0.85..1.35`): smoothstep fade-in as heatmap tightens around individual nodes
     * - Detail (`scale >= 1.35`): `1f` (full circular thumbnails)
     * Focused sub-branch and search-matched nodes always reveal immediately.
     */
    fun thumbnailRevealAlpha(
        scale: Float,
        hasFocus: Boolean,
        isInSubBranch: Boolean,
        searchQueryActive: Boolean,
        isSearchMatch: Boolean
    ): Float {
        if (hasFocus) return if (isInSubBranch) 1f else 0.14f
        if (searchQueryActive) return if (isSearchMatch) 1f else 0.14f
        val t = ((scale - 0.85f) / (1.35f - 0.85f)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /** Node weight derived from evidence/media count so dense hubs glow warmer. */
    fun nodeHeatWeight(evidenceCount: Int, linkedMediaCount: Int): Float {
        val count = maxOf(evidenceCount, linkedMediaCount, 1)
        return (1f + ln(count.toFloat()) * 1.15f).coerceIn(1f, 5.5f)
    }

    fun buildKey(
        width: Int,
        height: Int,
        scale: Float,
        panOffset: Offset,
        contentSignature: Int
    ): ConstellationHeatmapKey {
        val zoomBucket = (zoomFraction(scale) * 24f).roundToInt()
        return ConstellationHeatmapKey(
            width = width,
            height = height,
            zoomBucket = zoomBucket,
            panXBucket = (panOffset.x / 6f).roundToInt(),
            panYBucket = (panOffset.y / 6f).roundToInt(),
            contentSignature = contentSignature
        )
    }

    /**
     * Renders a smoothed ARGB_8888 density bitmap for [points] (already in screen pixels).
     * Intended to run on a background worker thread.
     */
    fun renderBitmap(
        width: Int,
        height: Int,
        scale: Float,
        densityPxPerDp: Float,
        points: List<ConstellationHeatmapPoint>,
        isCancelled: () -> Boolean = { false }
    ): Bitmap? {
        if (width <= 0 || height <= 0 || isCancelled()) return null
        val kernel = kernelForScale(scale, densityPxPerDp)
        val gridCell = kernel.gridCell
        val gridWidth = (width + gridCell - 1) / gridCell
        val gridHeight = (height + gridCell - 1) / gridCell
        if (gridWidth <= 0 || gridHeight <= 0) return null

        val gridSize = gridWidth * gridHeight
        val density = FloatArray(gridSize)
        val hasDynamicColors = points.any { it.colorRgb >= 0 }
        val rSum = if (hasDynamicColors) FloatArray(gridSize) else null
        val gSum = if (hasDynamicColors) FloatArray(gridSize) else null
        val bSum = if (hasDynamicColors) FloatArray(gridSize) else null

        if (points.isNotEmpty()) {
            val supportRadius = kernel.radiusPx * KERNEL_SUPPORT_MULTIPLIER
            val supportSquared = supportRadius * supportRadius
            val invTwoSigmaSq = 1f / (2f * kernel.sigmaPx * kernel.sigmaPx)
            for ((visited, point) in points.withIndex()) {
                if (point.x < -supportRadius || point.x > width + supportRadius ||
                    point.y < -supportRadius || point.y > height + supportRadius
                ) continue
                val minX = max(0, floor((point.x - supportRadius) / gridCell).toInt())
                val maxX = min(gridWidth - 1, floor((point.x + supportRadius) / gridCell).toInt())
                val minY = max(0, floor((point.y - supportRadius) / gridCell).toInt())
                val maxY = min(gridHeight - 1, floor((point.y + supportRadius) / gridCell).toInt())
                val w = point.weight
                val rgb = if (point.colorRgb >= 0) point.colorRgb else 0x7D8FA3
                val ptR = ((rgb shr 16) and 0xFF).toFloat()
                val ptG = ((rgb shr 8) and 0xFF).toFloat()
                val ptB = (rgb and 0xFF).toFloat()

                for (y in minY..maxY) {
                    val sampleY = y * gridCell + gridCell / 2f
                    val dy = sampleY - point.y
                    val dySq = dy * dy
                    val rowOffset = y * gridWidth
                    for (x in minX..maxX) {
                        val sampleX = x * gridCell + gridCell / 2f
                        val dx = sampleX - point.x
                        val distSq = dx * dx + dySq
                        if (distSq <= supportSquared) {
                            val contrib = w * exp(-distSq * invTwoSigmaSq)
                            val cell = rowOffset + x
                            density[cell] += contrib
                            if (rSum != null && gSum != null && bSum != null) {
                                rSum[cell] += contrib * ptR
                                gSum[cell] += contrib * ptG
                                bSum[cell] += contrib * ptB
                            }
                        }
                    }
                }
                if (visited % 16 == 0 && isCancelled()) return null
            }
        }

        if (isCancelled()) return null
        val smoothed = gaussianBlur(
            source = density,
            width = gridWidth,
            height = gridHeight,
            radius = BLUR_RADIUS,
            sigma = kernel.blurSigma,
            isCancelled = isCancelled
        ) ?: return null

        val pixels = IntArray(smoothed.size)
        if (rSum != null && gSum != null && bSum != null) {
            val rSmooth = gaussianBlur(rSum, gridWidth, gridHeight, BLUR_RADIUS, kernel.blurSigma, isCancelled) ?: return null
            val gSmooth = gaussianBlur(gSum, gridWidth, gridHeight, BLUR_RADIUS, kernel.blurSigma, isCancelled) ?: return null
            val bSmooth = gaussianBlur(bSum, gridWidth, gridHeight, BLUR_RADIUS, kernel.blurSigma, isCancelled) ?: return null
            for (i in smoothed.indices) {
                if (i % 1024 == 0 && isCancelled()) return null
                pixels[i] = dynamicDensityColor(smoothed[i], rSmooth[i], gSmooth[i], bSmooth[i])
            }
        } else {
            for (i in smoothed.indices) {
                if (i % 1024 == 0 && isCancelled()) return null
                pixels[i] = densityColor(smoothed[i])
            }
        }
        if (isCancelled()) return null
        val bitmap = Bitmap.createBitmap(gridWidth, gridHeight, Bitmap.Config.ARGB_8888)
        bitmap.setPixels(pixels, 0, gridWidth, 0, 0, gridWidth, gridHeight)
        return bitmap
    }

    internal fun dynamicDensityColor(
        density: Float,
        rWeighted: Float,
        gWeighted: Float,
        bWeighted: Float
    ): Int {
        if (density <= MIN_VISIBLE_DENSITY) return 0
        val intensity = (ln(1f + density) / LN_REFERENCE_DENSITY).coerceIn(0f, 1f)
        val alphaFraction = ((intensity - ALPHA_START) / (ALPHA_FULL - ALPHA_START)).coerceIn(0f, 1f)
        val alpha = (alphaFraction * MAX_HEAT_ALPHA).roundToInt()
        if (alpha <= 0) return 0

        val invD = 1f / density
        val baseR = (rWeighted * invD).coerceIn(0f, 255f)
        val baseG = (gWeighted * invD).coerceIn(0f, 255f)
        val baseB = (bWeighted * invD).coerceIn(0f, 255f)
        // Gently brighten dense cluster cores toward soft luminous glow without shifting hue to pink/yellow
        val coreLift = intensity * intensity * 0.24f
        val r = (baseR + (255f - baseR) * coreLift).roundToInt().coerceIn(0, 255)
        val g = (baseG + (255f - baseG) * coreLift).roundToInt().coerceIn(0, 255)
        val b = (baseB + (255f - baseB) * coreLift).roundToInt().coerceIn(0, 255)
        return packArgb(alpha, r, g, b)
    }

    internal fun densityColor(density: Float): Int {
        if (density <= MIN_VISIBLE_DENSITY) return 0
        val intensity = (ln(1f + density) / LN_REFERENCE_DENSITY).coerceIn(0f, 1f)
        val upperIndex = COLOR_STOPS.indexOfFirst { it.first >= intensity }
        val lowerIndex = when {
            upperIndex < 0 -> COLOR_STOPS.lastIndex - 1
            upperIndex <= 0 -> 0
            else -> upperIndex - 1
        }
        val fraction = when {
            upperIndex < 0 -> 1f
            upperIndex <= 0 -> 0f
            else -> {
                val lowerStop = COLOR_STOPS[lowerIndex]
                val upperStop = COLOR_STOPS[upperIndex]
                ((intensity - lowerStop.first) / (upperStop.first - lowerStop.first)).coerceIn(0f, 1f)
            }
        }
        val colorA = COLOR_STOPS[lowerIndex].second
        val colorB = COLOR_STOPS[min(lowerIndex + 1, COLOR_STOPS.lastIndex)].second
        fun ch(c: Int, shift: Int) = (c shr shift) and 0xff
        fun lerpCh(shift: Int): Int =
            (ch(colorA, shift) + (ch(colorB, shift) - ch(colorA, shift)) * fraction)
                .roundToInt().coerceIn(0, 255)

        val alphaFraction = ((intensity - ALPHA_START) / (ALPHA_FULL - ALPHA_START)).coerceIn(0f, 1f)
        val alpha = (alphaFraction * MAX_HEAT_ALPHA).roundToInt()
        if (alpha <= 0) return 0
        return packArgb(alpha, lerpCh(16), lerpCh(8), lerpCh(0))
    }

    private fun gaussianBlur(
        source: FloatArray,
        width: Int,
        height: Int,
        radius: Int,
        sigma: Float,
        isCancelled: () -> Boolean
    ): FloatArray? {
        val weights = FloatArray(radius * 2 + 1)
        var total = 0f
        for (offset in -radius..radius) {
            val weight = exp(-(offset * offset).toFloat() / (2f * sigma * sigma))
            weights[offset + radius] = weight
            total += weight
        }
        for (i in weights.indices) weights[i] /= total

        val horizontal = FloatArray(source.size)
        val output = FloatArray(source.size)
        for (y in 0 until height) {
            if (y % 8 == 0 && isCancelled()) return null
            val row = y * width
            for (x in 0 until width) {
                var value = 0f
                for (offset in -radius..radius) {
                    val sx = (x + offset).coerceIn(0, width - 1)
                    value += source[row + sx] * weights[offset + radius]
                }
                horizontal[row + x] = value
            }
        }
        for (y in 0 until height) {
            if (y % 8 == 0 && isCancelled()) return null
            for (x in 0 until width) {
                var value = 0f
                for (offset in -radius..radius) {
                    val sy = (y + offset).coerceIn(0, height - 1)
                    value += horizontal[sy * width + x] * weights[offset + radius]
                }
                output[y * width + x] = value
            }
        }
        return output
    }

    private fun lerp(from: Float, to: Float, fraction: Float): Float =
        from + (to - from) * fraction
}
