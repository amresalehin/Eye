package com.amresalehin.emre.video.cinema

import android.content.Context
import android.graphics.Color
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.SingleColorLut
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-Kotlin FilmCraft Color Science & GPU 3D LUT Bakery.
 *
 * Ports:
 * - FilmCraft `crates/color/src/log.rs`: all 10 published manufacturer camera Log curves
 *   (Sony S-Log3, Panasonic V-Log, Canon Log 2/3, ARRI LogC3/4, Apple Log, DJI D-Log, Fujifilm F-Log/F-Log2).
 * - FilmCraft `crates/color/src/lut.rs`: `.cube` (1D shaper + 3D cube) and `.3dl` parser & writer
 *   with exact 6-simplex tetrahedral 3D interpolation.
 * - FilmCraft `crates/render/src/lumetri_cube.rs`: bakes the complete 15-stage colorist grade
 *   into a single hardware 33x33x33 `SingleColorLut` for 60fps OpenGL ES Media3 preview & export.
 */
object EmreFilmColorPipeline {

    // =========================================================================
    // 1. Camera Log Curves (FilmCraft crates/color/src/log.rs)
    // =========================================================================

    private const val VLOG_B = 0.008_73
    private const val VLOG_C = 0.241_514
    private const val VLOG_D = 0.598_206

    private const val LOGC3_CUT = 0.010_591
    private const val LOGC3_A = 5.555_556
    private const val LOGC3_B = 0.052_272
    private const val LOGC3_C = 0.247_190
    private const val LOGC3_D = 0.385_537
    private const val LOGC3_E = 5.367_655
    private const val LOGC3_F = 0.092_809

    private const val APPLE_R0 = -0.056_410_88
    private const val APPLE_RT = 0.01
    private const val APPLE_C = 47.287_112_36
    private const val APPLE_BETA = 0.009_640_52
    private const val APPLE_GAMMA = 0.085_504_79
    private const val APPLE_DELTA = 0.693_369_45

    private val LOGC4_A = (2.0.pow(18) - 16.0) / 117.45
    private val LOGC4_B = (1023.0 - 95.0) / 1023.0
    private val LOGC4_C = 95.0 / 1023.0
    private val LOGC4_S = (7.0 * ln(2.0) * 2.0.pow(7.0 - 14.0 * LOGC4_C / LOGC4_B)) / (LOGC4_A * LOGC4_B)
    private val LOGC4_T = (2.0.pow(14.0 * (-LOGC4_C / LOGC4_B) + 6.0) - 64.0) / LOGC4_A

    fun decodeLogToLinear(profile: FilmLogProfile, y: Double): Double = when (profile) {
        FilmLogProfile.NONE -> srgbToLinear(y.coerceIn(0.0, 1.0))
        FilmLogProfile.SLOG3 -> {
            if (y >= 171.210_294_692_9 / 1023.0) {
                10.0.pow((y * 1023.0 - 420.0) / 261.5) * 0.19 - 0.01
            } else {
                (y * 1023.0 - 95.0) * 0.011_25 / (171.210_294_692_9 - 95.0)
            }
        }
        FilmLogProfile.VLOG -> {
            if (y < 0.181) (y - 0.125) / 5.6 else 10.0.pow((y - VLOG_D) / VLOG_C) - VLOG_B
        }
        FilmLogProfile.CLOG2 -> {
            val x = if (y < 0.092_864_125) {
                -(10.0.pow((0.092_864_125 - y) / 0.241_360_77) - 1.0) / 87.099_375_46
            } else {
                (10.0.pow((y - 0.092_864_125) / 0.241_360_77) - 1.0) / 87.099_375_46
            }
            x * 0.9
        }
        FilmLogProfile.CLOG3 -> {
            val x = if (y < 0.097_465_473) {
                -(10.0.pow((0.127_839_01 - y) / 0.367_268_45) - 1.0) / 14.983_25
            } else if (y <= 0.152_778_91) {
                (y - 0.125_122_19) / 1.975_479_8
            } else {
                (10.0.pow((y - 0.122_405_37) / 0.367_268_45) - 1.0) / 14.983_25
            }
            x * 0.9
        }
        FilmLogProfile.LOGC3 -> {
            if (y > LOGC3_E * LOGC3_CUT + LOGC3_F) {
                (10.0.pow((y - LOGC3_D) / LOGC3_C) - LOGC3_B) / LOGC3_A
            } else {
                (y - LOGC3_F) / LOGC3_E
            }
        }
        FilmLogProfile.LOGC4 -> {
            if (y >= 0.0) {
                (2.0.pow(14.0 * (y - LOGC4_C) / LOGC4_B + 6.0) - 64.0) / LOGC4_A
            } else {
                y * LOGC4_S + LOGC4_T
            }
        }
        FilmLogProfile.APPLE_LOG -> {
            val pt = APPLE_C * (APPLE_RT - APPLE_R0) * (APPLE_RT - APPLE_R0)
            if (y >= pt) {
                2.0.pow((y - APPLE_DELTA) / APPLE_GAMMA) - APPLE_BETA
            } else if (y > 0.0) {
                sqrt(y / APPLE_C) + APPLE_R0
            } else {
                APPLE_R0
            }
        }
        FilmLogProfile.DLOG -> {
            if (y <= 0.14) (y - 0.0929) / 6.025 else (10.0.pow((y - 0.584_555) / 0.256_663) - 0.0108) / 0.9892
        }
        FilmLogProfile.FLOG -> {
            if (y < 0.100_537_775_223_065) {
                (y - 0.092_864) / 8.735_631
            } else {
                (10.0.pow((y - 0.790_453) / 0.344_676) - 0.009_297) / 0.555_556
            }
        }
        FilmLogProfile.FLOG2 -> {
            if (y < 0.100_686_685_370_811) {
                (y - 0.092_864) / 8.799_461
            } else {
                (10.0.pow((y - 0.384_316) / 0.245_281) - 0.064_829) / 5.555_556
            }
        }
    }

    fun encodeLinearToLog(profile: FilmLogProfile, x: Double): Double = when (profile) {
        FilmLogProfile.NONE -> linearToSrgb(x.coerceIn(0.0, 1.0))
        FilmLogProfile.SLOG3 -> {
            if (x >= 0.011_25) {
                (420.0 + log10((x + 0.01) / 0.19) * 261.5) / 1023.0
            } else {
                (x * (171.210_294_692_9 - 95.0) / 0.011_25 + 95.0) / 1023.0
            }
        }
        FilmLogProfile.VLOG -> {
            if (x < 0.01) 5.6 * x + 0.125 else VLOG_C * log10(x + VLOG_B) + VLOG_D
        }
        FilmLogProfile.CLOG2 -> {
            val r = x / 0.9
            if (r < 0.0) {
                -0.241_360_77 * log10(-r * 87.099_375_46 + 1.0) + 0.092_864_125
            } else {
                0.241_360_77 * log10(r * 87.099_375_46 + 1.0) + 0.092_864_125
            }
        }
        FilmLogProfile.CLOG3 -> {
            val r = x / 0.9
            when {
                r < -0.014 -> -0.367_268_45 * log10(-r * 14.983_25 + 1.0) + 0.127_839_01
                r <= 0.014 -> 1.975_479_8 * r + 0.125_122_19
                else -> 0.367_268_45 * log10(r * 14.983_25 + 1.0) + 0.122_405_37
            }
        }
        FilmLogProfile.LOGC3 -> {
            if (x > LOGC3_CUT) LOGC3_C * log10(LOGC3_A * x + LOGC3_B) + LOGC3_D else LOGC3_E * x + LOGC3_F
        }
        FilmLogProfile.LOGC4 -> {
            if (x >= LOGC4_T) {
                ((ln(LOGC4_A * x + 64.0) / ln(2.0)) - 6.0) / 14.0 * LOGC4_B + LOGC4_C
            } else {
                (x - LOGC4_T) / LOGC4_S
            }
        }
        FilmLogProfile.APPLE_LOG -> {
            when {
                x >= APPLE_RT -> APPLE_GAMMA * (ln(x + APPLE_BETA) / ln(2.0)) + APPLE_DELTA
                x >= APPLE_R0 -> APPLE_C * (x - APPLE_R0) * (x - APPLE_R0)
                else -> 0.0
            }
        }
        FilmLogProfile.DLOG -> {
            if (x <= 0.0078) 6.025 * x + 0.0929 else log10(x * 0.9892 + 0.0108) * 0.256_663 + 0.584_555
        }
        FilmLogProfile.FLOG -> {
            if (x < 0.000_89) 8.735_631 * x + 0.092_864 else 0.344_676 * log10(0.555_556 * x + 0.009_297) + 0.790_453
        }
        FilmLogProfile.FLOG2 -> {
            if (x < 0.000_889) 8.799_461 * x + 0.092_864 else 0.245_281 * log10(5.555_556 * x + 0.064_829) + 0.384_316
        }
    }

    /** Filmic Rec.709 display tone-mapper (ACES-like shoulder) for camera Log -> Rec.709 conversion. */
    private fun toneMapSceneLinearToRec709(lin: Double): Double {
        val x = lin.coerceAtLeast(0.0)
        // Smooth shoulder mapping 18% grey (~0.18) cleanly to ~0.46 sRGB while rolling off highlights >1.0
        val mapped = (x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14)
        return linearToSrgb(mapped.coerceIn(0.0, 1.0))
    }

    fun srgbToLinear(v: Double): Double =
        if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)

    fun linearToSrgb(v: Double): Double =
        if (v <= 0.0031308) v * 12.92 else 1.055 * v.pow(1.0 / 2.4) - 0.055

    // =========================================================================
    // 2. 1D & 3D LUT Parser + Tetrahedral Interpolation (FilmCraft lut.rs)
    // =========================================================================

    data class Lut1D(
        val domainMin: FloatArray = floatArrayOf(0f, 0f, 0f),
        val domainMax: FloatArray = floatArrayOf(1f, 1f, 1f),
        val data: FloatArray, // length = size * 3
    ) {
        val size: Int get() = data.size / 3

        fun apply(r: Float, g: Float, b: Float, out: FloatArray) {
            val n = size - 1
            val inp = floatArrayOf(r, g, b)
            for (c in 0..2) {
                val span = (domainMax[c] - domainMin[c]).coerceAtLeast(1e-6f)
                val t = ((inp[c] - domainMin[c]) / span).coerceIn(0f, 1f) * n
                val i = t.toInt().coerceIn(0, (n - 1).coerceAtLeast(0))
                val f = t - i
                val v0 = data[i * 3 + c]
                val v1 = data[min(i + 1, n) * 3 + c]
                out[c] = v0 + (v1 - v0) * f
            }
        }
    }

    data class Lut3D(
        val title: String = "",
        val size: Int,
        val domainMin: FloatArray = floatArrayOf(0f, 0f, 0f),
        val domainMax: FloatArray = floatArrayOf(1f, 1f, 1f),
        val data: FloatArray, // size^3 * 3, red fastest (r + g*size + b*size*size)
    ) {
        private fun idx(r: Int, g: Int, b: Int): Int = (r + g * size + b * size * size) * 3

        /** Exact 6-simplex tetrahedral interpolation (FilmCraft lut.rs). */
        fun applyTetrahedral(rIn: Float, gIn: Float, bIn: Float, out: FloatArray) {
            val n = size
            val maxIdx = n - 1
            val x = ((rIn - domainMin[0]) / (domainMax[0] - domainMin[0]).coerceAtLeast(1e-6f)).coerceIn(0f, 1f) * maxIdx
            val y = ((gIn - domainMin[1]) / (domainMax[1] - domainMin[1]).coerceAtLeast(1e-6f)).coerceIn(0f, 1f) * maxIdx
            val z = ((bIn - domainMin[2]) / (domainMax[2] - domainMin[2]).coerceAtLeast(1e-6f)).coerceIn(0f, 1f) * maxIdx

            val r0 = x.toInt().coerceIn(0, n - 2)
            val g0 = y.toInt().coerceIn(0, n - 2)
            val b0 = z.toInt().coerceIn(0, n - 2)
            val fr = x - r0
            val fg = y - g0
            val fb = z - b0

            val i000 = idx(r0, g0, b0)
            val i111 = idx(r0 + 1, g0 + 1, b0 + 1)
            val ia: Int
            val ib: Int
            val w0: Float
            val w1: Float
            val w2: Float
            val w3: Float

            if (fr > fg) {
                if (fg > fb) {
                    ia = idx(r0 + 1, g0, b0); ib = idx(r0 + 1, g0 + 1, b0)
                    w0 = 1f - fr; w1 = fr - fg; w2 = fg - fb; w3 = fb
                } else if (fr > fb) {
                    ia = idx(r0 + 1, g0, b0); ib = idx(r0 + 1, g0, b0 + 1)
                    w0 = 1f - fr; w1 = fr - fb; w2 = fb - fg; w3 = fg
                } else {
                    ia = idx(r0, g0, b0 + 1); ib = idx(r0 + 1, g0, b0 + 1)
                    w0 = 1f - fb; w1 = fb - fr; w2 = fr - fg; w3 = fg
                }
            } else if (fb > fg) {
                ia = idx(r0, g0, b0 + 1); ib = idx(r0, g0 + 1, b0 + 1)
                w0 = 1f - fb; w1 = fb - fg; w2 = fg - fr; w3 = fr
            } else if (fb > fr) {
                ia = idx(r0, g0 + 1, b0); ib = idx(r0, g0 + 1, b0 + 1)
                w0 = 1f - fg; w1 = fg - fb; w2 = fb - fr; w3 = fr
            } else {
                ia = idx(r0, g0 + 1, b0); ib = idx(r0 + 1, g0 + 1, b0)
                w0 = 1f - fg; w1 = fg - fr; w2 = fr - fb; w3 = fb
            }

            for (k in 0..2) {
                out[k] = w0 * data[i000 + k] + w1 * data[ia + k] + w2 * data[ib + k] + w3 * data[i111 + k]
            }
        }

        fun toCubeString(): String = buildString {
            if (title.isNotBlank()) appendLine("TITLE \"$title\"")
            appendLine("LUT_3D_SIZE $size")
            appendLine("DOMAIN_MIN ${domainMin[0]} ${domainMin[1]} ${domainMin[2]}")
            appendLine("DOMAIN_MAX ${domainMax[0]} ${domainMax[1]} ${domainMax[2]}")
            val count = size * size * size
            for (i in 0 until count) {
                val base = i * 3
                appendLine(String.format(Locale.US, "%.6f %.6f %.6f", data[base], data[base + 1], data[base + 2]))
            }
        }
    }

    data class ParsedLut(
        val title: String = "",
        val shaper: Lut1D? = null,
        val cube: Lut3D? = null,
    ) {
        fun apply(r: Float, g: Float, b: Float, out: FloatArray) {
            var cr = r; var cg = g; var cb = b
            shaper?.let {
                it.apply(cr, cg, cb, out)
                cr = out[0]; cg = out[1]; cb = out[2]
            }
            if (cube != null) {
                cube.applyTetrahedral(cr, cg, cb, out)
            } else {
                out[0] = cr; out[1] = cg; out[2] = cb
            }
        }
    }

    /** Parses Adobe `.cube` (1D, 3D, or 1D+3D) and Autodesk `.3dl` LUT files. */
    fun parseLut(text: String, fileName: String? = null): ParsedLut? {
        val is3dl = fileName?.endsWith(".3dl", ignoreCase = true) == true
        return if (is3dl) parse3dl(text) else parseCube(text) ?: parse3dl(text)
    }

    fun parseCube(text: String): ParsedLut? {
        var title = ""
        var size1d = 0
        var size3d = 0
        var domainMin = floatArrayOf(0f, 0f, 0f)
        var domainMax = floatArrayOf(1f, 1f, 1f)
        val triples = ArrayList<Float>()

        for (rawLine in text.lineSequence()) {
            val line = rawLine.substringBefore('#').trim()
            if (line.isEmpty()) continue
            val upper = line.uppercase(Locale.US)
            when {
                upper.startsWith("TITLE") -> {
                    title = line.substring(5).trim().trim('"')
                }
                upper.startsWith("LUT_1D_SIZE") -> {
                    size1d = line.split(Regex("\\s+")).getOrNull(1)?.toIntOrNull() ?: 0
                }
                upper.startsWith("LUT_3D_SIZE") -> {
                    size3d = line.split(Regex("\\s+")).getOrNull(1)?.toIntOrNull() ?: 0
                }
                upper.startsWith("DOMAIN_MIN") -> {
                    val p = line.split(Regex("\\s+"))
                    if (p.size >= 4) {
                        domainMin = floatArrayOf(
                            p[1].toFloatOrNull() ?: 0f,
                            p[2].toFloatOrNull() ?: 0f,
                            p[3].toFloatOrNull() ?: 0f,
                        )
                    }
                }
                upper.startsWith("DOMAIN_MAX") -> {
                    val p = line.split(Regex("\\s+"))
                    if (p.size >= 4) {
                        domainMax = floatArrayOf(
                            p[1].toFloatOrNull() ?: 1f,
                            p[2].toFloatOrNull() ?: 1f,
                            p[3].toFloatOrNull() ?: 1f,
                        )
                    }
                }
                else -> {
                    val p = line.split(Regex("\\s+"))
                    if (p.size >= 3) {
                        val r = p[0].toFloatOrNull()
                        val g = p[1].toFloatOrNull()
                        val b = p[2].toFloatOrNull()
                        if (r != null && g != null && b != null) {
                            triples.add(r); triples.add(g); triples.add(b)
                        }
                    }
                }
            }
        }

        val expected1d = size1d * 3
        val expected3d = size3d * size3d * size3d * 3
        if (size1d == 0 && size3d == 0) return null
        if (triples.size < expected1d + expected3d) return null

        val shaper = if (size1d >= 2) {
            val arr = FloatArray(expected1d) { triples[it] }
            Lut1D(domainMin.copyOf(), domainMax.copyOf(), arr)
        } else null

        val cube = if (size3d >= 2) {
            val arr = FloatArray(expected3d) { triples[expected1d + it] }
            Lut3D(title, size3d, domainMin.copyOf(), domainMax.copyOf(), arr)
        } else null

        return ParsedLut(title = title, shaper = shaper, cube = cube)
    }

    /** Parses Autodesk `.3dl` (blue fastest -> converted to red fastest). */
    fun parse3dl(text: String): ParsedLut? {
        val dataLines = ArrayList<FloatArray>()
        var maxVal = 0f
        var meshSize = 0

        for (rawLine in text.lineSequence()) {
            val line = rawLine.substringBefore('#').trim()
            if (line.isEmpty()) continue
            val upper = line.uppercase(Locale.US)
            if (upper.startsWith("3DMESH") || upper.startsWith("MESH")) continue
            val parts = line.split(Regex("\\s+"))
            val nums = parts.mapNotNull { it.toFloatOrNull() }
            if (nums.size > 3 && meshSize == 0) {
                meshSize = nums.size
                continue
            }
            if (nums.size == 3) {
                maxVal = max(maxVal, max(nums[0], max(nums[1], nums[2])))
                dataLines.add(floatArrayOf(nums[0], nums[1], nums[2]))
            }
        }
        val n = if (meshSize >= 2) meshSize else Math.cbrt(dataLines.size.toDouble()).roundToInt()
        if (n < 2 || dataLines.size < n * n * n) return null
        val scale = when {
            maxVal <= 1.01f -> 1f
            maxVal <= 1023f -> 1f / 1023f
            maxVal <= 4095f -> 1f / 4095f
            maxVal <= 16383f -> 1f / 16383f
            else -> 1f / 65535f
        }
        val out = FloatArray(n * n * n * 3)
        // .3dl stores blue fastest; Lut3D stores red fastest
        var srcIdx = 0
        for (r in 0 until n) {
            for (g in 0 until n) {
                for (b in 0 until n) {
                    val rgb = dataLines[srcIdx++]
                    val dst = (r + g * n + b * n * n) * 3
                    out[dst] = (rgb[0] * scale).coerceIn(0f, 1f)
                    out[dst + 1] = (rgb[1] * scale).coerceIn(0f, 1f)
                    out[dst + 2] = (rgb[2] * scale).coerceIn(0f, 1f)
                }
            }
        }
        return ParsedLut(cube = Lut3D(size = n, data = out))
    }

    fun loadLutFromUri(context: Context, uri: Uri, fileName: String? = null): ParsedLut? = runCatching {
        context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { reader ->
            parseLut(reader.readText(), fileName)
        }
    }.getOrNull()

    // =========================================================================
    // 3. Monotone Cubic Curve Evaluator
    // =========================================================================

    private class CurveEval(points: List<FilmCurvePoint>) {
        private val xs: FloatArray
        private val ys: FloatArray
        private val ms: FloatArray

        init {
            val sorted = points.sortedBy { it.x }.distinctBy { (it.x * 1000f).roundToInt() }
            val safe = if (sorted.size >= 2) sorted else FilmColorGradeSpec.DEFAULT_CURVE
            val n = safe.size
            xs = FloatArray(n) { safe[it].x.coerceIn(0f, 1f) }
            ys = FloatArray(n) { safe[it].y.coerceIn(0f, 1f) }
            val d = FloatArray(n - 1) { i ->
                val dx = (xs[i + 1] - xs[i]).coerceAtLeast(1e-5f)
                (ys[i + 1] - ys[i]) / dx
            }
            ms = FloatArray(n)
            ms[0] = d[0]
            ms[n - 1] = d[n - 2]
            for (i in 1 until n - 1) {
                ms[i] = if (d[i - 1] * d[i] <= 0f) 0f else (d[i - 1] + d[i]) * 0.5f
            }
            for (i in 0 until n - 1) {
                if (abs(d[i]) < 1e-6f) {
                    ms[i] = 0f; ms[i + 1] = 0f
                } else {
                    val a = ms[i] / d[i]
                    val b = ms[i + 1] / d[i]
                    val h = sqrt(a * a + b * b)
                    if (h > 3f) {
                        val tau = 3f / h
                        ms[i] = tau * a * d[i]
                        ms[i + 1] = tau * b * d[i]
                    }
                }
            }
        }

        fun eval(x: Float): Float {
            if (x <= xs[0]) return ys[0]
            val last = xs.lastIndex
            if (x >= xs[last]) return ys[last]
            var lo = 0
            var hi = last
            while (hi - lo > 1) {
                val mid = (lo + hi) ushr 1
                if (xs[mid] <= x) lo = mid else hi = mid
            }
            val h = (xs[hi] - xs[lo]).coerceAtLeast(1e-5f)
            val t = (x - xs[lo]) / h
            val t2 = t * t
            val t3 = t2 * t
            val h00 = 2f * t3 - 3f * t2 + 1f
            val h10 = t3 - 2f * t2 + t
            val h01 = -2f * t3 + 3f * t2
            val h11 = t3 - t2
            return (h00 * ys[lo] + h10 * h * ms[lo] + h01 * ys[hi] + h11 * h * ms[hi]).coerceIn(0f, 1f)
        }
    }

    // =========================================================================
    // 4. Complete FilmCraft Color Grade Pixel Evaluation + 33^3 Media3 LUT Bake
    // =========================================================================

    private fun wheelTintRgb(hueDeg: Float, strength: Float): FloatArray {
        val rad = hueDeg * (PI / 180.0)
        val s = (strength / 100f).coerceIn(0f, 1f) * 0.28f
        val r = (cos(rad) * s).toFloat()
        val g = (cos(rad - 2.0 * PI / 3.0) * s).toFloat()
        val b = (cos(rad + 2.0 * PI / 3.0) * s).toFloat()
        return floatArrayOf(r, g, b)
    }

    /** Evaluates the complete FilmCraft color pipeline on one sRGB 0..1 pixel. */
    fun evaluatePixel(
        rIn: Float,
        gIn: Float,
        bIn: Float,
        grade: FilmColorGradeSpec,
        customLut: ParsedLut? = null,
        out: FloatArray,
    ) {
        var r = rIn.coerceIn(0f, 1f)
        var g = gIn.coerceIn(0f, 1f)
        var b = bIn.coerceIn(0f, 1f)

        // 1. Camera Log -> Rec.709 de-log
        if (grade.logProfile != FilmLogProfile.NONE && grade.logStrength > 0.1f) {
            val lr = toneMapSceneLinearToRec709(decodeLogToLinear(grade.logProfile, r.toDouble())).toFloat()
            val lg = toneMapSceneLinearToRec709(decodeLogToLinear(grade.logProfile, g.toDouble())).toFloat()
            val lb = toneMapSceneLinearToRec709(decodeLogToLinear(grade.logProfile, b.toDouble())).toFloat()
            val mix = (grade.logStrength / 100f).coerceIn(0f, 1f)
            r = r + (lr - r) * mix
            g = g + (lg - g) * mix
            b = b + (lb - b) * mix
        }

        // 2. Exposure + White Balance (Temperature & Tint) in linear light
        if (abs(grade.exposure) >= 0.01f || abs(grade.temperature) >= 0.2f || abs(grade.tint) >= 0.2f) {
            val expGain = 2.0.pow(grade.exposure.toDouble()).toFloat()
            val temp = (grade.temperature / 100f).coerceIn(-1f, 1f)
            val tint = (grade.tint / 100f).coerceIn(-1f, 1f)
            val rGain = expGain * (1f + temp * 0.24f + tint * 0.08f).coerceAtLeast(0.2f)
            val gGain = expGain * (1f - tint * 0.16f).coerceAtLeast(0.2f)
            val bGain = expGain * (1f - temp * 0.24f + tint * 0.08f).coerceAtLeast(0.2f)

            var lr = srgbToLinear(r.toDouble()).toFloat() * rGain
            var lg = srgbToLinear(g.toDouble()).toFloat() * gGain
            var lb = srgbToLinear(b.toDouble()).toFloat() * bGain
            // Soft highlight roll-off shoulder for positive exposure
            if (expGain > 1f) {
                val mx = max(lr, max(lg, lb))
                if (mx > 0.85f) {
                    val compressed = 0.85f + 0.15f * (1f - kotlin.math.exp(-(mx - 0.85f) * 3.5f))
                    val sc = compressed / mx
                    lr *= sc; lg *= sc; lb *= sc
                }
            }
            r = linearToSrgb(lr.coerceIn(0f, 1f).toDouble()).toFloat()
            g = linearToSrgb(lg.coerceIn(0f, 1f).toDouble()).toFloat()
            b = linearToSrgb(lb.coerceIn(0f, 1f).toDouble()).toFloat()
        }

        // 3. Perceptual Tone (Contrast, Highlights, Shadows, Whites, Blacks)
        val y0 = (0.2126f * r + 0.7152f * g + 0.0722f * b).coerceIn(0f, 1f)
        var deltaY = 0f
        if (abs(grade.blacks) >= 0.2f) {
            val w = (1f - y0).pow(3)
            deltaY += (grade.blacks / 100f) * 0.14f * w
        }
        if (abs(grade.shadows) >= 0.2f) {
            val w = (1f - y0).pow(2) * (1f - (1f - y0).pow(3) * 0.4f)
            deltaY += (grade.shadows / 100f) * 0.22f * w
        }
        if (abs(grade.highlights) >= 0.2f) {
            val w = y0 * y0 * (1f - y0 * 0.25f)
            deltaY += (grade.highlights / 100f) * 0.22f * w
        }
        if (abs(grade.whites) >= 0.2f) {
            val w = y0 * y0 * y0
            deltaY += (grade.whites / 100f) * 0.14f * w
        }
        if (abs(deltaY) > 1e-4f) {
            val newY = (y0 + deltaY).coerceIn(0f, 1f)
            val ratio = if (y0 > 1e-4f) (newY / y0).coerceIn(0.25f, 3.0f) else 1f
            r = (r * ratio + (newY - y0 * ratio)).coerceIn(0f, 1f)
            g = (g * ratio + (newY - y0 * ratio)).coerceIn(0f, 1f)
            b = (b * ratio + (newY - y0 * ratio)).coerceIn(0f, 1f)
        }

        if (abs(grade.contrast) >= 0.2f) {
            val c = (grade.contrast / 100f).coerceIn(-1f, 1f)
            val factor = 1f + c * 0.75f
            r = ((r - 0.5f) * factor + 0.5f).coerceIn(0f, 1f)
            g = ((g - 0.5f) * factor + 0.5f).coerceIn(0f, 1f)
            b = ((b - 0.5f) * factor + 0.5f).coerceIn(0f, 1f)
        }

        // 4. 3-Way Color Wheels (Lift / Gamma / Gain)
        if (!grade.lift.isIdentity || !grade.gamma.isIdentity || !grade.gain.isIdentity) {
            val y = (0.2126f * r + 0.7152f * g + 0.0722f * b).coerceIn(0f, 1f)
            val wLift = (1f - y) * (1f - y)
            val wGain = y * y
            val wGamma = 4f * y * (1f - y)

            val lt = wheelTintRgb(grade.lift.hueDeg, grade.lift.strength)
            val gm = wheelTintRgb(grade.gamma.hueDeg, grade.gamma.strength)
            val gn = wheelTintRgb(grade.gain.hueDeg, grade.gain.strength)

            val lLuma = (grade.lift.luma / 100f) * 0.15f * wLift
            val mLuma = (grade.gamma.luma / 100f) * 0.15f * wGamma
            val gLuma = (grade.gain.luma / 100f) * 0.15f * wGain
            val totLuma = lLuma + mLuma + gLuma

            r = (r + lt[0] * wLift + gm[0] * wGamma + gn[0] * wGain + totLuma).coerceIn(0f, 1f)
            g = (g + lt[1] * wLift + gm[1] * wGamma + gn[1] * wGain + totLuma).coerceIn(0f, 1f)
            b = (b + lt[2] * wLift + gm[2] * wGamma + gn[2] * wGain + totLuma).coerceIn(0f, 1f)
        }

        // 5. Creative Shadow/Highlight Tint + Faded Film + Silver Retention (Bleach Bypass)
        if (grade.shadowTintAmount >= 0.2f || grade.highlightTintAmount >= 0.2f) {
            val y = (0.2126f * r + 0.7152f * g + 0.0722f * b).coerceIn(0f, 1f)
            if (grade.shadowTintAmount >= 0.2f) {
                val st = wheelTintRgb(grade.shadowTintHue, grade.shadowTintAmount)
                val w = (1f - y).pow(2)
                r = (r + st[0] * w).coerceIn(0f, 1f)
                g = (g + st[1] * w).coerceIn(0f, 1f)
                b = (b + st[2] * w).coerceIn(0f, 1f)
            }
            if (grade.highlightTintAmount >= 0.2f) {
                val ht = wheelTintRgb(grade.highlightTintHue, grade.highlightTintAmount)
                val w = y * y
                r = (r + ht[0] * w).coerceIn(0f, 1f)
                g = (g + ht[1] * w).coerceIn(0f, 1f)
                b = (b + ht[2] * w).coerceIn(0f, 1f)
            }
        }

        if (grade.bleachBypass >= 0.2f) {
            val amt = (grade.bleachBypass / 100f).coerceIn(0f, 1f)
            val luma = (0.2126f * r + 0.7152f * g + 0.0722f * b).coerceIn(0f, 1f)
            // Hard-light overlay of monochrome onto desaturated color
            fun overlay(base: Float, blend: Float): Float =
                if (base < 0.5f) 2f * base * blend else 1f - 2f * (1f - base) * (1f - blend)
            val br = overlay(r, luma)
            val bg = overlay(g, luma)
            val bb = overlay(b, luma)
            r = (r + (br - r) * amt).coerceIn(0f, 1f)
            g = (g + (bg - g) * amt).coerceIn(0f, 1f)
            b = (b + (bb - b) * amt).coerceIn(0f, 1f)
        }

        // 6. Vibrance (skin-protecting saturation) & Saturation
        if (abs(grade.vibrance) >= 0.2f || abs(grade.saturation - 100f) >= 0.2f) {
            val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
            val mx = max(r, max(g, b))
            val mn = min(r, min(g, b))
            val curSat = if (mx > 1e-4f) (mx - mn) / mx else 0f
            val vibScale = 1f + (grade.vibrance / 100f) * (1f - curSat) * 0.65f
            val satScale = (grade.saturation / 100f).coerceIn(0f, 2f) * vibScale
            r = (luma + (r - luma) * satScale).coerceIn(0f, 1f)
            g = (luma + (g - luma) * satScale).coerceIn(0f, 1f)
            b = (luma + (b - luma) * satScale).coerceIn(0f, 1f)
        }

        // 7. Faded Film matte black lift
        if (grade.fadedFilm >= 0.2f) {
            val liftFloor = (grade.fadedFilm / 100f) * 0.14f
            r = (liftFloor + r * (1f - liftFloor)).coerceIn(0f, 1f)
            g = (liftFloor + g * (1f - liftFloor)).coerceIn(0f, 1f)
            b = (liftFloor + b * (1f - liftFloor)).coerceIn(0f, 1f)
        }

        // 8. External 3D .cube / .3dl LUT with tetrahedral interpolation
        if (customLut != null && grade.lutIntensity >= 0.2f) {
            val lutOut = FloatArray(3)
            customLut.apply(r, g, b, lutOut)
            val mix = (grade.lutIntensity / 100f).coerceIn(0f, 1f)
            r = (r + (lutOut[0] - r) * mix).coerceIn(0f, 1f)
            g = (g + (lutOut[1] - g) * mix).coerceIn(0f, 1f)
            b = (b + (lutOut[2] - b) * mix).coerceIn(0f, 1f)
        }

        out[0] = r
        out[1] = g
        out[2] = b
    }

    /**
     * Bakes the entire FilmCraft color grade + camera Log curve + RGB curves + custom .cube/.3dl LUT
     * into a hardware-ready 3D LUT cube `[r][g][b]` for Media3 `SingleColorLut.createFromCube`.
     * Size 25 is super fast (~15k evaluations, < 4ms on Android) for live scrubbing; size 33 for export.
     */
    fun bake3dLutCube(
        grade: FilmColorGradeSpec,
        customLut: ParsedLut? = null,
        size: Int = 25,
    ): Array<Array<IntArray>> {
        val n = size.coerceIn(9, 33)
        val inv = 1f / (n - 1).toFloat()
        val hasMaster = !FilmColorGradeSpec.isIdentityCurve(grade.masterCurve)
        val hasRed = !FilmColorGradeSpec.isIdentityCurve(grade.redCurve)
        val hasGreen = !FilmColorGradeSpec.isIdentityCurve(grade.greenCurve)
        val hasBlue = !FilmColorGradeSpec.isIdentityCurve(grade.blueCurve)
        val masterEval = if (hasMaster) CurveEval(grade.masterCurve) else null
        val redEval = if (hasRed) CurveEval(grade.redCurve) else null
        val greenEval = if (hasGreen) CurveEval(grade.greenCurve) else null
        val blueEval = if (hasBlue) CurveEval(grade.blueCurve) else null

        val out = FloatArray(3)
        return Array(n) { rIdx ->
            val rf = rIdx * inv
            Array(n) { gIdx ->
                val gf = gIdx * inv
                IntArray(n) { bIdx ->
                    val bf = bIdx * inv
                    evaluatePixel(rf, gf, bf, grade, customLut, out)
                    var rr = out[0]
                    var gg = out[1]
                    var bb = out[2]
                    if (masterEval != null) {
                        rr = masterEval.eval(rr)
                        gg = masterEval.eval(gg)
                        bb = masterEval.eval(bb)
                    }
                    if (redEval != null) rr = redEval.eval(rr)
                    if (greenEval != null) gg = greenEval.eval(gg)
                    if (blueEval != null) bb = blueEval.eval(bb)
                    Color.rgb(
                        (rr * 255f).roundToInt().coerceIn(0, 255),
                        (gg * 255f).roundToInt().coerceIn(0, 255),
                        (bb * 255f).roundToInt().coerceIn(0, 255),
                    )
                }
            }
        }
    }

    /**
     * Bakes the current FilmCraft color grade (including Log profile, curves, and any imported
     * external LUT) into a floating-point [Lut3D] ready for `.cube` export via [Lut3D.toCubeString].
     */
    fun bakeGradeToLut3D(
        grade: FilmColorGradeSpec,
        customLut: ParsedLut? = null,
        title: String = "Emre Grade",
        size: Int = 33,
    ): Lut3D {
        val n = size.coerceIn(9, 33)
        val inv = 1f / (n - 1).toFloat()
        val hasMaster = !FilmColorGradeSpec.isIdentityCurve(grade.masterCurve)
        val hasRed = !FilmColorGradeSpec.isIdentityCurve(grade.redCurve)
        val hasGreen = !FilmColorGradeSpec.isIdentityCurve(grade.greenCurve)
        val hasBlue = !FilmColorGradeSpec.isIdentityCurve(grade.blueCurve)
        val masterEval = if (hasMaster) CurveEval(grade.masterCurve) else null
        val redEval = if (hasRed) CurveEval(grade.redCurve) else null
        val greenEval = if (hasGreen) CurveEval(grade.greenCurve) else null
        val blueEval = if (hasBlue) CurveEval(grade.blueCurve) else null

        val data = FloatArray(n * n * n * 3)
        val out = FloatArray(3)
        // Standard Adobe .cube ordering: red varies fastest (r + g*n + b*n*n)
        for (bIdx in 0 until n) {
            val bf = bIdx * inv
            for (gIdx in 0 until n) {
                val gf = gIdx * inv
                for (rIdx in 0 until n) {
                    val rf = rIdx * inv
                    evaluatePixel(rf, gf, bf, grade, customLut, out)
                    var rr = out[0]
                    var gg = out[1]
                    var bb = out[2]
                    if (masterEval != null) {
                        rr = masterEval.eval(rr)
                        gg = masterEval.eval(gg)
                        bb = masterEval.eval(bb)
                    }
                    if (redEval != null) rr = redEval.eval(rr)
                    if (greenEval != null) gg = greenEval.eval(gg)
                    if (blueEval != null) bb = blueEval.eval(bb)
                    val base = (rIdx + gIdx * n + bIdx * n * n) * 3
                    data[base] = rr.coerceIn(0f, 1f)
                    data[base + 1] = gg.coerceIn(0f, 1f)
                    data[base + 2] = bb.coerceIn(0f, 1f)
                }
            }
        }
        return Lut3D(
            title = title.ifBlank { "Emre Grade" },
            size = n,
            data = data,
        )
    }

    /** Builds a Media3 GPU-accelerated [SingleColorLut] from the FilmCraft grade & optional external LUT. */
    @OptIn(UnstableApi::class)
    fun buildMedia3LutEffect(
        grade: FilmColorGradeSpec,
        customLut: ParsedLut? = null,
        forExport: Boolean = false,
    ): SingleColorLut? {
        if (grade.isIdentity && customLut == null) return null
        val cube = bake3dLutCube(grade, customLut, size = if (forExport) 33 else 21)
        return SingleColorLut.createFromCube(cube)
    }
}
