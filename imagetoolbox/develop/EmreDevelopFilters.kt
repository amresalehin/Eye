package com.amresalehin.emregallery.studio.imagetoolbox.develop

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Spatial & edge-aware operators ported and optimized from LightCraft
 * (`lightcraft-raster` and `lightcraft-pipeline/src/haze.rs`, Apache-2.0 / MIT).
 *
 * Uses O(N) sliding-window separable box filters, Van Herk min-filter erosion,
 * and He-Sun-Tang Guided Image Filtering on proxy planes for resolution-independent,
 * halo-free local tone and dehaze processing.
 */
object EmreDevelopFilters {

    /**
     * O(N) separable box blur on a single-channel float plane, radius-independent.
     */
    fun boxBlur(src: FloatArray, w: Int, h: Int, radius: Int): FloatArray {
        if (radius <= 0 || w <= 1 || h <= 1) return src.copyOf()
        val tmp = FloatArray(w * h)
        val out = FloatArray(w * h)
        val r = radius.coerceAtMost(max(w, h) - 1)
        val invWindow = 1f / (2 * r + 1).toFloat()

        // Horizontal pass
        for (y in 0 until h) {
            val rowOff = y * w
            var acc = 0f
            val first = src[rowOff]
            val last = src[rowOff + w - 1]
            acc += first * (r + 1)
            for (x in 1..r) {
                acc += src[rowOff + min(x, w - 1)]
            }
            for (x in 0 until w) {
                tmp[rowOff + x] = acc * invWindow
                val addIdx = x + r + 1
                val subIdx = x - r
                val addVal = if (addIdx < w) src[rowOff + addIdx] else last
                val subVal = if (subIdx >= 0) src[rowOff + subIdx] else first
                acc += addVal - subVal
            }
        }

        // Vertical pass
        for (x in 0 until w) {
            var acc = 0f
            val first = tmp[x]
            val last = tmp[(h - 1) * w + x]
            acc += first * (r + 1)
            for (y in 1..r) {
                acc += tmp[min(y, h - 1) * w + x]
            }
            for (y in 0 until h) {
                out[y * w + x] = acc * invWindow
                val addIdx = y + r + 1
                val subIdx = y - r
                val addVal = if (addIdx < h) tmp[addIdx * w + x] else last
                val subVal = if (subIdx >= 0) tmp[subIdx * w + x] else first
                acc += addVal - subVal
            }
        }

        return out
    }

    /**
     * Fast 2-pass box blur approximating Gaussian blur (sigma ~= radius * 0.8).
     */
    fun fastGaussianBlur(src: FloatArray, w: Int, h: Int, radius: Int): FloatArray {
        if (radius <= 0 || w <= 1 || h <= 1) return src.copyOf()
        val r1 = max(1, (radius * 0.65f).roundToInt())
        val pass1 = boxBlur(src, w, h, r1)
        return boxBlur(pass1, w, h, r1)
    }

    /**
     * O(N) separable morphological min filter (sliding deque erosion) for Dark-Channel Prior.
     */
    fun minFilter(src: FloatArray, w: Int, h: Int, radius: Int): FloatArray {
        if (radius <= 0 || w <= 1 || h <= 1) return src.copyOf()
        val tmp = FloatArray(w * h)
        val out = FloatArray(w * h)
        val r = radius.coerceAtMost(max(w, h) - 1)
        val dequeIdx = IntArray(max(w, h) + 2)

        // Horizontal erosion
        for (y in 0 until h) {
            val rowOff = y * w
            var head = 0
            var tail = 0
            for (x in 0 until w + r) {
                if (x < w) {
                    val v = src[rowOff + x]
                    while (tail > head && src[rowOff + dequeIdx[tail - 1]] >= v) {
                        tail--
                    }
                    dequeIdx[tail++] = x
                }
                val outX = x - r
                if (outX >= 0) {
                    val minValid = outX - r
                    while (tail > head && dequeIdx[head] < minValid) {
                        head++
                    }
                    tmp[rowOff + outX] = src[rowOff + dequeIdx[head]]
                }
            }
        }

        // Vertical erosion
        for (x in 0 until w) {
            var head = 0
            var tail = 0
            for (y in 0 until h + r) {
                if (y < h) {
                    val v = tmp[y * w + x]
                    while (tail > head && tmp[dequeIdx[tail - 1] * w + x] >= v) {
                        tail--
                    }
                    dequeIdx[tail++] = y
                }
                val outY = y - r
                if (outY >= 0) {
                    val minValid = outY - r
                    while (tail > head && dequeIdx[head] < minValid) {
                        head++
                    }
                    out[outY * w + x] = tmp[dequeIdx[head] * w + x]
                }
            }
        }
        return out
    }

    /**
     * Guided Image Filter (He, Sun & Tang, ECCV 2010): returns linear model coefficients (a, b)
     * such that `q = a * guide + b` preserves edges of [guide] while smoothing [input].
     */
    fun guidedCrossCoeffs(
        guide: FloatArray,
        input: FloatArray,
        w: Int,
        h: Int,
        radius: Int,
        eps: Float
    ): Pair<FloatArray, FloatArray> {
        val n = w * h
        val meanI = boxBlur(guide, w, h, radius)
        val meanP = if (guide === input) meanI else boxBlur(input, w, h, radius)

        val ii = FloatArray(n) { i -> guide[i] * guide[i] }
        val ip = if (guide === input) ii else FloatArray(n) { i -> guide[i] * input[i] }

        val corrI = boxBlur(ii, w, h, radius)
        val corrIp = if (guide === input) corrI else boxBlur(ip, w, h, radius)

        val a = FloatArray(n)
        val b = FloatArray(n)
        for (i in 0 until n) {
            val varI = (corrI[i] - meanI[i] * meanI[i]).coerceAtLeast(0f)
            val covIp = corrIp[i] - meanI[i] * meanP[i]
            val ai = covIp / (varI + eps)
            a[i] = ai
            b[i] = meanP[i] - ai * meanI[i]
        }
        val meanA = boxBlur(a, w, h, radius)
        val meanB = boxBlur(b, w, h, radius)
        return meanA to meanB
    }

    /**
     * Self-guided edge-preserving filter (fast O(N) bilateral alternative for Highlights, Shadows,
     * Clarity, and Luminance NR).
     */
    fun guidedSelfFilter(
        plane: FloatArray,
        w: Int,
        h: Int,
        radius: Int,
        eps: Float
    ): FloatArray {
        val (a, b) = guidedCrossCoeffs(plane, plane, w, h, radius, eps)
        return FloatArray(w * h) { i -> a[i] * plane[i] + b[i] }
    }

    /**
     * Box-downsamples a float plane to target proxy dimensions (pw x ph).
     */
    fun downsamplePlane(src: FloatArray, w: Int, h: Int, pw: Int, ph: Int): FloatArray {
        if (w == pw && h == ph) return src.copyOf()
        val dst = FloatArray(pw * ph)
        val scaleX = w.toFloat() / pw.toFloat()
        val scaleY = h.toFloat() / ph.toFloat()
        for (py in 0 until ph) {
            val y0 = floor(py * scaleY).toInt().coerceIn(0, h - 1)
            val y1 = ceil((py + 1) * scaleY).toInt().coerceIn(y0 + 1, h)
            for (px in 0 until pw) {
                val x0 = floor(px * scaleX).toInt().coerceIn(0, w - 1)
                val x1 = ceil((px + 1) * scaleX).toInt().coerceIn(x0 + 1, w)
                var sum = 0f
                var count = 0
                for (y in y0 until y1) {
                    val row = y * w
                    for (x in x0 until x1) {
                        sum += src[row + x]
                        count++
                    }
                }
                dst[py * pw + px] = if (count > 0) sum / count else 0f
            }
        }
        return dst
    }

    /**
     * Bilinear sample of a proxy plane at normalized coordinates (nx, ny) in [0..1].
     */
    fun sampleBilinear(plane: FloatArray, pw: Int, ph: Int, nx: Float, ny: Float): Float {
        val fx = (nx * pw - 0.5f).coerceIn(0f, (pw - 1).toFloat())
        val fy = (ny * ph - 0.5f).coerceIn(0f, (ph - 1).toFloat())
        val x0 = fx.toInt()
        val y0 = fy.toInt()
        val x1 = min(x0 + 1, pw - 1)
        val y1 = min(y0 + 1, ph - 1)
        val dx = fx - x0
        val dy = fy - y0
        val v00 = plane[y0 * pw + x0]
        val v10 = plane[y0 * pw + x1]
        val v01 = plane[y1 * pw + x0]
        val v11 = plane[y1 * pw + x1]
        val top = v00 + (v10 - v00) * dx
        val bot = v01 + (v11 - v01) * dx
        return top + (bot - top) * dy
    }

    // -------------------------------------------------------------------------
    // LightCraft V30 Dark-Channel Prior Dehaze (crates/pipeline/src/haze.rs)
    // -------------------------------------------------------------------------

    data class HazeModel(
        val pw: Int,
        val ph: Int,
        val a: FloatArray,
        val b: FloatArray,
        val airSqrtR: Float,
        val airSqrtG: Float,
        val airSqrtB: Float,
        val airLinR: Float,
        val airLinG: Float,
        val airLinB: Float
    )

    private const val HAZE_AIR_NEUTRAL = 0.7f
    private const val HAZE_AIR_FLOOR = 0.05f
    private const val HAZE_OMEGA = 0.95f
    private const val HAZE_T_FLOOR = 0.35f
    private const val HAZE_SKY_K = 0.30f
    private const val HAZE_CHROMA_KEEP = 0.50f
    private const val HAZE_VEIL_LIMIT = 0.90f
    private const val HAZE_NEG_VEIL = 0.45f

    /**
     * Estimates atmospheric airlight and guided-filter refined dark-channel coefficients
     * on a downsampled proxy of the linear Rec.2020 working image.
     */
    fun buildHazeModel(
        rPlane: FloatArray,
        gPlane: FloatArray,
        bPlane: FloatArray,
        w: Int,
        h: Int,
        maxProxyEdge: Int = 256
    ): HazeModel {
        val longEdge = max(w, h)
        val scale = if (longEdge > maxProxyEdge) maxProxyEdge.toFloat() / longEdge.toFloat() else 1f
        val pw = max(4, (w * scale).roundToInt())
        val ph = max(4, (h * scale).roundToInt())

        val pr = downsamplePlane(rPlane, w, h, pw, ph)
        val pg = downsamplePlane(gPlane, w, h, pw, ph)
        val pb = downsamplePlane(bPlane, w, h, pw, ph)
        val pn = pw * ph

        // Sqrt encoding (LightCraft V30) compresses bright highlights for stable dark-channel estimation.
        val er = FloatArray(pn) { i -> sqrt(pr[i].coerceAtLeast(0f)) }
        val eg = FloatArray(pn) { i -> sqrt(pg[i].coerceAtLeast(0f)) }
        val eb = FloatArray(pn) { i -> sqrt(pb[i].coerceAtLeast(0f)) }

        val rawDark = FloatArray(pn) { i -> min(er[i], min(eg[i], eb[i])) }
        val patchR = max(1, (0.012f * max(pw, ph)).roundToInt())
        val erodedDark = minFilter(rawDark, pw, ph, patchR)

        // Pick top 0.5% brightest dark-channel pixels to estimate airlight.
        val sortedIdx = (0 until pn).sortedByDescending { erodedDark[it] }
        val topCount = max(1, (pn * 0.005f).roundToInt())
        var sumR = 0f
        var sumG = 0f
        var sumB = 0f
        for (k in 0 until topCount) {
            val idx = sortedIdx[k]
            sumR += er[idx]
            sumG += eg[idx]
            sumB += eb[idx]
        }
        val pickR = sumR / topCount
        val pickG = sumG / topCount
        val pickB = sumB / topCount
        val neutral = EmreColorScience.luminance2020(pickR, pickG, pickB)
        val airR = (pickR + (neutral - pickR) * HAZE_AIR_NEUTRAL).coerceAtLeast(HAZE_AIR_FLOOR)
        val airG = (pickG + (neutral - pickG) * HAZE_AIR_NEUTRAL).coerceAtLeast(HAZE_AIR_FLOOR)
        val airB = (pickB + (neutral - pickB) * HAZE_AIR_NEUTRAL).coerceAtLeast(HAZE_AIR_FLOOR)

        // Normalized dark channel guide & patch erosion.
        val guide = FloatArray(pn) { i ->
            min(er[i] / airR, min(eg[i] / airG, eb[i] / airB)).coerceIn(0f, 1.5f)
        }
        val patch = minFilter(guide, pw, ph, patchR)
        val guideR = max(2, (0.045f * max(pw, ph)).roundToInt())
        val (a, b) = guidedCrossCoeffs(guide, patch, pw, ph, guideR, 1e-3f)

        return HazeModel(
            pw = pw,
            ph = ph,
            a = a,
            b = b,
            airSqrtR = airR,
            airSqrtG = airG,
            airSqrtB = airB,
            airLinR = airR * airR,
            airLinG = airG * airG,
            airLinB = airB * airB
        )
    }

    /**
     * Applies LightCraft V30 Dehaze to a single linear Rec.2020 pixel (r, g, b), writing result to [out].
     * Positive [amount] (-1..+1) removes atmospheric haze; negative adds gentle atmospheric veil.
     */
    fun applyDehazePixel(
        r: Float,
        g: Float,
        b: Float,
        nx: Float,
        ny: Float,
        model: HazeModel,
        amount: Float,
        out: FloatArray
    ) {
        val rr = r.coerceAtLeast(0f)
        val gg = g.coerceAtLeast(0f)
        val bb = b.coerceAtLeast(0f)
        val aCoeff = sampleBilinear(model.a, model.pw, model.ph, nx, ny)
        val bCoeff = sampleBilinear(model.b, model.pw, model.ph, nx, ny)
        val normDark = min(
            sqrt(rr) / model.airSqrtR,
            min(sqrt(gg) / model.airSqrtG, sqrt(bb) / model.airSqrtB)
        ).coerceIn(0f, 1.5f)
        val refinedDark = (aCoeff * normDark + bCoeff).coerceIn(0f, 1f)

        if (amount > 0f) {
            // Eased strength curve (LightCraft V30).
            val k = amount.coerceIn(0f, 1f)
            val eased = k * (0.65f + 0.35f * k)
            // Sky weight fades recovery near the airlight chromaticity to prevent sky banding.
            val dr = sqrt(rr) - model.airSqrtR
            val dg = sqrt(gg) - model.airSqrtG
            val db = sqrt(bb) - model.airSqrtB
            val dist = sqrt(dr * dr + dg * dg + db * db)
            val skyFade = EmreColorScience.smoothstep(0f, HAZE_SKY_K, dist)
            val eff = eased * (0.35f + 0.65f * skyFade)

            val tMin = 1f - (1f - HAZE_T_FLOOR) * eff
            val t = (1f - HAZE_OMEGA * eff * refinedDark).coerceIn(tMin, 1f)
            val veil = 1f - t

            // Limit subtracted veil per channel to prevent crushed negative colors.
            val subR = min(model.airLinR * veil, rr * HAZE_VEIL_LIMIT)
            val subG = min(model.airLinG * veil, gg * HAZE_VEIL_LIMIT)
            val subB = min(model.airLinB * veil, bb * HAZE_VEIL_LIMIT)

            var nr = (rr - subR) / t
            var ng = (gg - subG) / t
            var nb = (bb - subB) / t

            // Blend back partial input chromaticity to avoid oversaturated dehazed foliage/skies.
            val oldLum = EmreColorScience.luminance2020(rr, gg, bb).coerceAtLeast(1e-6f)
            val newLum = EmreColorScience.luminance2020(nr, ng, nb).coerceAtLeast(0f)
            val lumRatio = newLum / oldLum
            val keepR = rr * lumRatio
            val keepG = gg * lumRatio
            val keepB = bb * lumRatio
            nr = nr + (keepR - nr) * HAZE_CHROMA_KEEP
            ng = ng + (keepG - ng) * HAZE_CHROMA_KEEP
            nb = nb + (keepB - nb) * HAZE_CHROMA_KEEP

            out[0] = nr.coerceAtLeast(0f)
            out[1] = ng.coerceAtLeast(0f)
            out[2] = nb.coerceAtLeast(0f)
        } else {
            // Negative dehaze: adds atmospheric mist toward soft airlight.
            val k = (-amount).coerceIn(0f, 1f) * HAZE_NEG_VEIL
            val veilR = model.airLinR.coerceIn(0.25f, 1.0f)
            val veilG = model.airLinG.coerceIn(0.25f, 1.0f)
            val veilB = model.airLinB.coerceIn(0.25f, 1.0f)
            val mixK = k * (0.4f + 0.6f * (1f - refinedDark * 0.5f))
            out[0] = rr + (veilR - rr) * mixK
            out[1] = gg + (veilG - gg) * mixK
            out[2] = bb + (veilB - bb) * mixK
        }
    }

    // -------------------------------------------------------------------------
    // Resolution-Independent Film Grain (LightCraft V7 luminance-modulated)
    // -------------------------------------------------------------------------

    fun grainNoise(nx: Float, ny: Float, grainScale: Float, roughness: Float): Float {
        val sx = nx * grainScale
        val sy = ny * grainScale
        val ix = floor(sx).toInt()
        val iy = floor(sy).toInt()
        val fx = sx - ix
        val fy = sy - iy
        val ux = fx * fx * (3f - 2f * fx)
        val uy = fy * fy * (3f - 2f * fy)

        val n00 = hash2d(ix, iy)
        val n10 = hash2d(ix + 1, iy)
        val n01 = hash2d(ix, iy + 1)
        val n11 = hash2d(ix + 1, iy + 1)
        val smoothNoise = (n00 + (n10 - n00) * ux) + ((n01 + (n11 - n01) * ux) - (n00 + (n10 - n00) * ux)) * uy
        val fineNoise = hash2d(floor(sx * 2.13f).toInt(), floor(sy * 2.13f).toInt())
        return smoothNoise * (1f - roughness * 0.55f) + fineNoise * (roughness * 0.55f)
    }

    private fun hash2d(x: Int, y: Int): Float {
        var h = (x * 374761393) xor (y * 668265263) xor 0x5BF03635
        h = (h xor (h ushr 13)) * 1274126177
        h = h xor (h ushr 16)
        return ((h and 0xFFFF).toFloat() / 32767.5f) - 1f
    }
}
