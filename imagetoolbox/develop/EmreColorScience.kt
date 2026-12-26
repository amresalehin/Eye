package com.amresalehin.emregallery.studio.imagetoolbox.develop

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Scene-referred, wide-gamut color science engine ported and optimized from
 * LightCraft (`lightcraft-color`, Apache-2.0 / MIT).
 *
 * Working space: Linear Rec.2020 / D65 (32-bit float).
 * All hot-path transforms operate on primitive floats with precomputed LUTs
 * and flat 9-element matrices for zero per-pixel heap allocations.
 */
object EmreColorScience {

    // -------------------------------------------------------------------------
    // Transfer functions (IEC 61966-2-1 sRGB EOTF / OETF) & Fast LUTs
    // -------------------------------------------------------------------------

    private const val ENC_BITS = 14
    private const val ENC_N = 1 shl ENC_BITS
    private const val ENC_MAX_IDX = ENC_N - 1

    private val DEC_LUT: FloatArray = FloatArray(256) { i ->
        srgbToLinear(i / 255f)
    }

    // Sqrt-spaced domain LUT gives high precision in shadows (max error <= 1 code value).
    private val ENC_LUT: IntArray = IntArray(ENC_N) { i ->
        val t = i.toFloat() / ENC_MAX_IDX.toFloat()
        val lin = t * t
        (linearToSrgb(lin) * 255f + 0.5f).toInt().coerceIn(0, 255)
    }

    fun srgbToLinear(v: Float): Float {
        return if (v <= 0.04045f) {
            v / 12.92f
        } else {
            ((v + 0.055f) / 1.055f).toDouble().pow(2.4).toFloat()
        }
    }

    fun linearToSrgb(v: Float): Float {
        val c = v.coerceAtLeast(0f)
        return if (c <= 0.0031308f) {
            c * 12.92f
        } else {
            (1.055 * c.toDouble().pow(1.0 / 2.4) - 0.055).toFloat()
        }
    }

    fun decodeSrgb8(channel8: Int): Float = DEC_LUT[channel8 and 0xFF]

    fun encodeSrgb8(linear: Float): Int {
        val clamped = linear.coerceIn(0f, 1f)
        val idx = (sqrt(clamped) * ENC_MAX_IDX + 0.5f).toInt().coerceIn(0, ENC_MAX_IDX)
        return ENC_LUT[idx]
    }

    // -------------------------------------------------------------------------
    // CIE Chromaticity, RGB Primaries & 3x3 Matrices
    // -------------------------------------------------------------------------

    data class Xy(val x: Double, val y: Double) {
        fun toXyz(): DoubleArray = doubleArrayOf(x / y, 1.0, (1.0 - x - y) / y)
    }

    data class RgbSpace(
        val r: Xy,
        val g: Xy,
        val b: Xy,
        val white: Xy
    ) {
        fun toXyz(): DoubleArray {
            val pr = r.toXyz()
            val pg = g.toXyz()
            val pb = b.toXyz()
            val m = doubleArrayOf(
                pr[0], pg[0], pb[0],
                pr[1], pg[1], pb[1],
                pr[2], pg[2], pb[2]
            )
            val inv = invert3x3(m) ?: return IDENTITY_D.copyOf()
            val s = mulVec3(inv, white.toXyz())
            return mul3x3(
                m,
                doubleArrayOf(
                    s[0], 0.0, 0.0,
                    0.0, s[1], 0.0,
                    0.0, 0.0, s[2]
                )
            )
        }

        fun fromXyz(): DoubleArray = invert3x3(toXyz()) ?: IDENTITY_D.copyOf()
    }

    val D65 = Xy(0.3127, 0.3290)

    val SRGB = RgbSpace(
        r = Xy(0.64, 0.33),
        g = Xy(0.30, 0.60),
        b = Xy(0.15, 0.06),
        white = D65
    )

    val REC2020 = RgbSpace(
        r = Xy(0.708, 0.292),
        g = Xy(0.170, 0.797),
        b = Xy(0.131, 0.046),
        white = D65
    )

    private val IDENTITY_D = doubleArrayOf(
        1.0, 0.0, 0.0,
        0.0, 1.0, 0.0,
        0.0, 0.0, 1.0
    )

    // Precomputed linear sRGB <-> linear Rec.2020 3x3 float matrices (row-major).
    val SRGB_TO_REC2020: FloatArray = toFloat3x3(mul3x3(REC2020.fromXyz(), SRGB.toXyz()))
    val REC2020_TO_SRGB: FloatArray = toFloat3x3(mul3x3(SRGB.fromXyz(), REC2020.toXyz()))

    // Rec.2020 D65 luminance weights.
    fun luminance2020(r: Float, g: Float, b: Float): Float =
        r * 0.2627f + g * 0.6780f + b * 0.0593f

    // -------------------------------------------------------------------------
    // Bradford Chromatic Adaptation & Planckian CCT / Tint White Balance
    // -------------------------------------------------------------------------

    private const val TINT_SCALE = 3000.0
    private const val MIN_K = 1667.0
    private const val MAX_K = 25000.0

    private val BRADFORD_M = doubleArrayOf(
        0.8951000, 0.2664000, -0.1614000,
        -0.7502000, 1.7135000, 0.0367000,
        0.0389000, -0.0685000, 1.0296000
    )
    private val BRADFORD_INV = invert3x3(BRADFORD_M) ?: IDENTITY_D.copyOf()

    private val REC2020_TO_XYZ = REC2020.toXyz()
    private val REC2020_FROM_XYZ = REC2020.fromXyz()

    private fun kimXy(tRaw: Double): Xy {
        val t = tRaw.coerceIn(MIN_K, MAX_K)
        val t2 = t * t
        val t3 = t2 * t
        val x = if (t <= 4000.0) {
            -0.2661239e9 / t3 - 0.2343589e6 / t2 + 0.8776956e3 / t + 0.179910
        } else {
            -3.0258469e9 / t3 + 2.1070379e6 / t2 + 0.2226347e3 / t + 0.240390
        }
        val x2 = x * x
        val x3 = x2 * x
        val y = when {
            t <= 2222.0 -> -1.1063814 * x3 - 1.34811020 * x2 + 2.18555832 * x - 0.20219683
            t <= 4000.0 -> -0.9549476 * x3 - 1.37418593 * x2 + 2.09137015 * x - 0.16748867
            else -> 3.0817580 * x3 - 5.87338670 * x2 + 3.75112997 * x - 0.37001483
        }
        return Xy(x, y)
    }

    fun xyToUv(p: Xy): Pair<Double, Double> {
        val d = -2.0 * p.x + 12.0 * p.y + 3.0
        return (4.0 * p.x / d) to (6.0 * p.y / d)
    }

    fun uvToXy(u: Double, v: Double): Xy {
        val d = 2.0 * u - 8.0 * v + 4.0
        return Xy(3.0 * u / d, 2.0 * v / d)
    }

    private fun locusUv(tRaw: Double): Pair<Double, Double> {
        val t = max(1000.0, tRaw)
        if (t in MIN_K..MAX_K) return xyToUv(kimXy(t))
        val (a, b) = if (t < MIN_K) MIN_K to (MIN_K + 50.0) else (MAX_K - 500.0) to MAX_K
        val (ua, va) = xyToUv(kimXy(a))
        val (ub, vb) = xyToUv(kimXy(b))
        val ma = 1e6 / a
        val mb = 1e6 / b
        val m = 1e6 / t
        val s = (m - ma) / (mb - ma)
        return (ua + (ub - ua) * s) to (va + (vb - va) * s)
    }

    private fun locusNormal(t: Double): Pair<Double, Double> {
        val m = 1e6 / t
        val (u0, v0) = locusUv(1e6 / (m + 1.0))
        val (u1, v1) = locusUv(1e6 / max(1.0, m - 1.0))
        val du = u1 - u0
        val dv = v1 - v0
        val len = max(1e-12, hypot(du, dv))
        val nx = -dv / len
        val ny = du / len
        return if (ny < 0.0) (-nx to -ny) else (nx to ny)
    }

    /**
     * Source illuminant chromaticity for temperature [tempK] and correction [tint].
     * Positive tint neutralizes a green cast (adds magenta).
     */
    fun tempTintToXy(tempK: Double, tint: Double): Xy {
        val (u, v) = locusUv(tempK)
        val (nu, nv) = locusNormal(tempK)
        val duv = tint / TINT_SCALE
        return uvToXy(u + nu * duv, v + nv * duv)
    }

    /**
     * Inverse of [tempTintToXy]: nearest Planckian locus temperature (K) and tint.
     */
    fun xyToTempTint(p: Xy): Pair<Double, Double> {
        val (u, v) = xyToUv(p)
        fun dist(m: Double): Double {
            val (lu, lv) = locusUv(1e6 / m)
            val du = u - lu
            val dv = v - lv
            return du * du + dv * dv
        }
        var best = 20.0
        var bd = Double.MAX_VALUE
        var m = 20.0
        while (m <= 1000.0) {
            val d = dist(m)
            if (d < bd) {
                bd = d
                best = m
            }
            m += 5.0
        }
        var a = max(20.0, best - 5.0)
        var b = min(1000.0, best + 5.0)
        val g = 0.61803398875
        repeat(60) {
            val c = b - g * (b - a)
            val d = a + g * (b - a)
            if (dist(c) < dist(d)) b = d else a = c
        }
        val mMid = (a + b) * 0.5
        val t = 1e6 / mMid
        val (lu, lv) = locusUv(t)
        val (nu, nv) = locusNormal(t)
        val duv = (u - lu) * nu + (v - lv) * nv
        return t to (duv * TINT_SCALE)
    }

    /**
     * Checked Bradford white-balance matrix in linear Rec.2020 (LightCraft V26 floor).
     * Maps source illuminant (tempK, tint) to D65 neutral white, with cone-response
     * floor so extreme warm+green settings never invert or blow up.
     */
    fun whiteBalanceMatrix2020(tempK: Double, tint: Double): FloatArray {
        val src = tempTintToXy(tempK.coerceIn(2000.0, 25000.0), tint.coerceIn(-150.0, 150.0))
        val srcCone = mulVec3(BRADFORD_M, src.toXyz())
        val dstCone = mulVec3(BRADFORD_M, D65.toXyz())
        val coneFloor = 1e-4
        val g0 = dstCone[0] / max(srcCone[0], coneFloor)
        val g1 = dstCone[1] / max(srcCone[1], coneFloor)
        val g2 = dstCone[2] / max(srcCone[2], coneFloor)
        val diag = doubleArrayOf(
            g0, 0.0, 0.0,
            0.0, g1, 0.0,
            0.0, 0.0, g2
        )
        val adapt = mul3x3(BRADFORD_INV, mul3x3(diag, BRADFORD_M))
        val m2020 = mul3x3(REC2020_FROM_XYZ, mul3x3(adapt, REC2020_TO_XYZ))
        return toFloat3x3(m2020)
    }

    // -------------------------------------------------------------------------
    // Perceptual OkLab / OkLCh <-> Linear Rec.2020 (Björn Ottosson, 2020)
    // -------------------------------------------------------------------------

    private val XYZ_TO_OKLMS = doubleArrayOf(
        0.8189330101, 0.3618667424, -0.1288597137,
        0.0329845436, 0.9293118715, 0.0361456387,
        0.0482003018, 0.2643662691, 0.6338517070
    )
    private val OKLMS_TO_LAB = doubleArrayOf(
        0.2104542553, 0.7936177850, -0.0040720468,
        1.9779984951, -2.4285922050, 0.4505937099,
        0.0259040371, 0.7827717662, -0.8086757660
    )

    private val REC2020_TO_OKLMS_D = mul3x3(XYZ_TO_OKLMS, REC2020_TO_XYZ)
    private val REC2020_TO_OKLMS: FloatArray = toFloat3x3(REC2020_TO_OKLMS_D)
    private val OKLMS_TO_REC2020: FloatArray = toFloat3x3(invert3x3(REC2020_TO_OKLMS_D) ?: IDENTITY_D)
    private val OKLMS_TO_LAB_F: FloatArray = toFloat3x3(OKLMS_TO_LAB)
    private val LAB_TO_OKLMS_F: FloatArray = toFloat3x3(invert3x3(OKLMS_TO_LAB) ?: IDENTITY_D)

    /**
     * Converts linear Rec.2020 (r, g, b) into OkLab [L, a, b], written into [out] at [offset].
     */
    fun oklabFrom2020(r: Float, g: Float, b: Float, out: FloatArray, offset: Int = 0) {
        val m = REC2020_TO_OKLMS
        val l = cbrt((m[0] * r + m[1] * g + m[2] * b).toDouble()).toFloat()
        val ms = cbrt((m[3] * r + m[4] * g + m[5] * b).toDouble()).toFloat()
        val s = cbrt((m[6] * r + m[7] * g + m[8] * b).toDouble()).toFloat()
        val n = OKLMS_TO_LAB_F
        out[offset] = n[0] * l + n[1] * ms + n[2] * s
        out[offset + 1] = n[3] * l + n[4] * ms + n[5] * s
        out[offset + 2] = n[6] * l + n[7] * ms + n[8] * s
    }

    /**
     * Converts OkLab (L, a, b) back to linear Rec.2020 [r, g, b], written into [out] at [offset].
     */
    fun oklabTo2020(L: Float, a: Float, b: Float, out: FloatArray, offset: Int = 0) {
        val n = LAB_TO_OKLMS_F
        val lc = n[0] * L + n[1] * a + n[2] * b
        val mc = n[3] * L + n[4] * a + n[5] * b
        val sc = n[6] * L + n[7] * a + n[8] * b
        val l = lc * lc * lc
        val ms = mc * mc * mc
        val s = sc * sc * sc
        val m = OKLMS_TO_REC2020
        out[offset] = m[0] * l + m[1] * ms + m[2] * s
        out[offset + 1] = m[3] * l + m[4] * ms + m[5] * s
        out[offset + 2] = m[6] * l + m[7] * ms + m[8] * s
    }

    // -------------------------------------------------------------------------
    // Fritsch-Carlson Monotone Cubic Hermite Spline & LUT (lightcraft-color/spline.rs)
    // -------------------------------------------------------------------------

    class MonotoneCurve(rawPoints: List<Pair<Float, Float>>) {
        private val xs: DoubleArray
        private val ys: DoubleArray
        private val ms: DoubleArray

        init {
            val cleaned = rawPoints
                .filter { (x, y) -> x.isFinite() && y.isFinite() }
                .sortedBy { it.first }
                .fold(ArrayList<Pair<Double, Double>>()) { acc, (x, y) ->
                    if (acc.isEmpty() || abs(acc.last().first - x.toDouble()) > 1e-6) {
                        acc.add(x.toDouble() to y.toDouble())
                    }
                    acc
                }
            val pts = if (cleaned.size < 2) {
                listOf(0.0 to 0.0, 1.0 to 1.0)
            } else {
                cleaned
            }
            val n = pts.size
            xs = DoubleArray(n) { pts[it].first }
            ys = DoubleArray(n) { pts[it].second }
            val d = DoubleArray(n - 1) { i -> (ys[i + 1] - ys[i]) / (xs[i + 1] - xs[i]) }
            ms = DoubleArray(n)
            ms[0] = d[0]
            ms[n - 1] = d[n - 2]
            for (i in 1 until n - 1) {
                ms[i] = if (d[i - 1] * d[i] <= 0.0) 0.0 else (d[i - 1] + d[i]) * 0.5
            }
            for (i in 0 until n - 1) {
                if (d[i] == 0.0) {
                    ms[i] = 0.0
                    ms[i + 1] = 0.0
                    continue
                }
                val a = ms[i] / d[i]
                val b = ms[i + 1] / d[i]
                val s = a * a + b * b
                if (s > 9.0) {
                    val t = 3.0 / sqrt(s)
                    ms[i] = t * a * d[i]
                    ms[i + 1] = t * b * d[i]
                }
            }
        }

        fun eval(xRaw: Double): Double {
            if (xRaw.isNaN()) return xRaw
            val n = xs.size
            if (xRaw <= xs[0]) return ys[0]
            if (xRaw >= xs[n - 1]) return ys[n - 1]
            var lo = 0
            var hi = n - 1
            while (hi - lo > 1) {
                val mid = (lo + hi) ushr 1
                if (xs[mid] <= xRaw) lo = mid else hi = mid
            }
            val h = xs[lo + 1] - xs[lo]
            val t = (xRaw - xs[lo]) / h
            val t2 = t * t
            val t3 = t2 * t
            return (2.0 * t3 - 3.0 * t2 + 1.0) * ys[lo] +
                (t3 - 2.0 * t2 + t) * h * ms[lo] +
                (-2.0 * t3 + 3.0 * t2) * ys[lo + 1] +
                (t3 - t2) * h * ms[lo + 1]
        }

        fun toLut(size: Int = 1024): FloatArray {
            val n = size.coerceAtLeast(2)
            return FloatArray(n) { i ->
                eval(i.toDouble() / (n - 1).toDouble()).toFloat().coerceIn(0f, 1f)
            }
        }
    }

    fun sampleLut(lut: FloatArray, x: Float): Float {
        if (lut.isEmpty()) return x.coerceIn(0f, 1f)
        val clamped = x.coerceIn(0f, 1f)
        val pos = clamped * (lut.size - 1)
        val idx = pos.toInt().coerceIn(0, lut.size - 2)
        val frac = pos - idx
        return lut[idx] + (lut[idx + 1] - lut[idx]) * frac
    }

    // -------------------------------------------------------------------------
    // Smoothstep & Matrix Helpers
    // -------------------------------------------------------------------------

    fun smoothstep(e0: Float, e1: Float, x: Float): Float {
        val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    fun wrapAngleRad(angle: Float): Float {
        val twoPi = (2.0 * PI).toFloat()
        val pi = PI.toFloat()
        var a = (angle + pi) % twoPi
        if (a < 0f) a += twoPi
        return a - pi
    }

    fun wrapAngleDeg(angle: Float): Float {
        var a = (angle + 180f) % 360f
        if (a < 0f) a += 360f
        return a - 180f
    }

    fun mul3x3(a: DoubleArray, b: DoubleArray): DoubleArray {
        val r = DoubleArray(9)
        for (row in 0 until 3) {
            for (col in 0 until 3) {
                r[row * 3 + col] =
                    a[row * 3 + 0] * b[0 * 3 + col] +
                    a[row * 3 + 1] * b[1 * 3 + col] +
                    a[row * 3 + 2] * b[2 * 3 + col]
            }
        }
        return r
    }

    fun mulVec3(m: DoubleArray, v: DoubleArray): DoubleArray = doubleArrayOf(
        m[0] * v[0] + m[1] * v[1] + m[2] * v[2],
        m[3] * v[0] + m[4] * v[1] + m[5] * v[2],
        m[6] * v[0] + m[7] * v[1] + m[8] * v[2]
    )

    fun invert3x3(m: DoubleArray): DoubleArray? {
        val a00 = m[0]; val a01 = m[1]; val a02 = m[2]
        val a10 = m[3]; val a11 = m[4]; val a12 = m[5]
        val a20 = m[6]; val a21 = m[7]; val a22 = m[8]
        val det = a00 * (a11 * a22 - a12 * a21) -
            a01 * (a10 * a22 - a12 * a20) +
            a02 * (a10 * a21 - a11 * a20)
        if (abs(det) < 1e-30) return null
        val inv = 1.0 / det
        return doubleArrayOf(
            (a11 * a22 - a12 * a21) * inv,
            (a02 * a21 - a01 * a22) * inv,
            (a01 * a12 - a02 * a11) * inv,
            (a12 * a20 - a10 * a22) * inv,
            (a00 * a22 - a02 * a20) * inv,
            (a02 * a10 - a00 * a12) * inv,
            (a10 * a21 - a11 * a20) * inv,
            (a01 * a20 - a00 * a21) * inv,
            (a00 * a11 - a01 * a10) * inv
        )
    }

    private fun toFloat3x3(m: DoubleArray): FloatArray = FloatArray(9) { m[it].toFloat() }
}
