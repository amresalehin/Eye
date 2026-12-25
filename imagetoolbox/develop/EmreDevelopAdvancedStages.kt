package com.amresalehin.emregallery.studio.imagetoolbox.develop

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Advanced LightCraft pipeline stages:
 *  - Unified Geometry (Perspective Homography) & Optics (Radial Distortion, Lateral CA, Optical Vignette)
 *  - Chromatic Aberration Defringe (Purple / Green)
 *  - Film Negative Density-Space Conversion (`crates/film/src/film.rs`)
 *  - Camera Calibration & RGB Channel Mixer (3x3 linear Rec.2020)
 *  - Point Color targeted OkLCh adjustments
 *  - Spot Removal (Heal log-ratio blend & Clone) + Red-Eye / Pet-Eye detection & correction
 *  - Lens Blur (multi-level disc bokeh with highlight boost & focus-weighted convolution)
 *  - Local Masking (Sky, Subject, Background, Linear, Radial, Luminance Range, Color Range)
 */
object EmreDevelopAdvancedStages {

    // -------------------------------------------------------------------------
    // 1. Unified Geometry & Optics Inverse Warp (optics.rs + geometry.rs)
    // -------------------------------------------------------------------------

    private const val DISTORTION_K = 0.20
    private const val VIGNETTE_STOPS = 1.50
    private const val CA_SCALE = 0.003

    fun applyGeometryAndOpticsWarp(
        rPlane: FloatArray,
        gPlane: FloatArray,
        bPlane: FloatArray,
        alphaPlane: IntArray,
        w: Int,
        h: Int,
        geometry: GeometrySettings,
        optics: OpticsSettings
    ) {
        if (geometry.isIdentity && !optics.hasWarp) return
        val n = w * h
        val srcR = rPlane.copyOf()
        val srcG = gPlane.copyOf()
        val srcB = bPlane.copyOf()
        val srcA = alphaPlane.copyOf()

        val cx = (w - 1) * 0.5
        val cy = (h - 1) * 0.5
        val halfLong = max(w, h) * 0.5
        val halfDiag = hypot(w.toDouble(), h.toDouble()) * 0.5

        // Perspective homography parameters
        val vTilt = (geometry.vertical / 100.0) * 0.35
        val hTilt = (geometry.horizontal / 100.0) * 0.35
        val angleRad = Math.toRadians(-geometry.rotate.toDouble())
        val cosA = cos(angleRad)
        val sinA = sin(angleRad)
        val aspectScale = 2.0.pow((geometry.aspect / 100.0) * 0.35)
        val userScale = (geometry.scale / 100.0).coerceIn(0.5, 2.0)
        // Auto-zoom slightly when constrainCrop is enabled to keep corners filled
        val autoZoom = if (geometry.constrainCrop) {
            1.0 + abs(vTilt) * 0.45 + abs(hTilt) * 0.45 + abs(sinA) * 0.40 +
                if (optics.distortion > 0f) (optics.distortion / 100.0) * 0.14 else 0.0
        } else 1.0
        val invScale = 1.0 / (userScale * autoZoom)
        val offX = (geometry.offsetX / 100.0) * w * 0.35
        val offY = (geometry.offsetY / 100.0) * h * 0.35

        // Optics parameters (LightCraft optics.rs)
        val k1 = -DISTORTION_K * (optics.distortion / 100.0)
        val vigStops = VIGNETTE_STOPS * (optics.vignetting / 100.0)
        val vigPower = 1.0 + 6.0 * (optics.vignetteMidpoint / 100.0).coerceIn(0.0, 1.0)
        val caR = 1.0 + CA_SCALE * (optics.caRed / 100.0)
        val caB = 1.0 + CA_SCALE * (optics.caBlue / 100.0)
        val hasCa = abs(optics.caRed) >= 0.1f || abs(optics.caBlue) >= 0.1f
        val hasVig = abs(optics.vignetting) >= 0.1f

        for (y in 0 until h) {
            val rowOff = y * w
            val dy0 = (y - cy - offY) / halfLong
            for (x in 0 until w) {
                val dx0 = (x - cx - offX) / halfLong

                // Inverse rotate & scale & aspect
                val rx = (dx0 * cosA - dy0 * sinA) * invScale / aspectScale
                val ry = (dx0 * sinA + dy0 * cosA) * invScale * aspectScale

                // Inverse perspective keystone
                val denom = (1.0 + hTilt * rx + vTilt * ry).coerceAtLeast(0.25)
                val px = rx / denom
                val py = ry / denom

                // Lens-corrected pixel coordinate relative to center
                var lx = px * halfLong
                var ly = py * halfLong

                // Radial distortion: r_src = r * (1 + k1 * r^2), r relative to half-diagonal
                val rNorm = hypot(lx, ly) / halfDiag
                if (abs(k1) > 1e-6) {
                    val radialFactor = 1.0 + k1 * rNorm * rNorm
                    lx *= radialFactor
                    ly *= radialFactor
                }

                val sx = (cx + lx).toFloat()
                val sy = (cy + ly).toFloat()
                val idx = rowOff + x

                if (sx < 0f || sx > w - 1 || sy < 0f || sy > h - 1) {
                    rPlane[idx] = 0f
                    gPlane[idx] = 0f
                    bPlane[idx] = 0f
                    alphaPlane[idx] = 255
                    continue
                }

                val vigGain = if (hasVig) {
                    2.0.pow(vigStops * rNorm.pow(vigPower)).toFloat()
                } else 1f

                if (hasCa) {
                    val srx = (cx + lx * caR).toFloat().coerceIn(0f, (w - 1).toFloat())
                    val sry = (cy + ly * caR).toFloat().coerceIn(0f, (h - 1).toFloat())
                    val sbx = (cx + lx * caB).toFloat().coerceIn(0f, (w - 1).toFloat())
                    val sby = (cy + ly * caB).toFloat().coerceIn(0f, (h - 1).toFloat())
                    rPlane[idx] = samplePlaneBilinear(srcR, w, h, srx, sry) * vigGain
                    gPlane[idx] = samplePlaneBilinear(srcG, w, h, sx, sy) * vigGain
                    bPlane[idx] = samplePlaneBilinear(srcB, w, h, sbx, sby) * vigGain
                } else {
                    rPlane[idx] = samplePlaneBilinear(srcR, w, h, sx, sy) * vigGain
                    gPlane[idx] = samplePlaneBilinear(srcG, w, h, sx, sy) * vigGain
                    bPlane[idx] = samplePlaneBilinear(srcB, w, h, sx, sy) * vigGain
                }
                alphaPlane[idx] = srcA[sy.roundToInt().coerceIn(0, h - 1) * w + sx.roundToInt().coerceIn(0, w - 1)]
            }
        }
    }

    private fun samplePlaneBilinear(src: FloatArray, w: Int, h: Int, x: Float, y: Float): Float {
        val x0 = floor(x).toInt().coerceIn(0, w - 1)
        val y0 = floor(y).toInt().coerceIn(0, h - 1)
        val x1 = min(x0 + 1, w - 1)
        val y1 = min(y0 + 1, h - 1)
        val fx = x - x0
        val fy = y - y0
        val top = src[y0 * w + x0] * (1f - fx) + src[y0 * w + x1] * fx
        val bot = src[y1 * w + x0] * (1f - fx) + src[y1 * w + x1] * fx
        return top * (1f - fy) + bot * fy
    }

    // -------------------------------------------------------------------------
    // 2. Defringe (Purple / Green Chromatic Aberration Suppression)
    // -------------------------------------------------------------------------

    fun applyDefringe(
        rPlane: FloatArray,
        gPlane: FloatArray,
        bPlane: FloatArray,
        w: Int,
        h: Int,
        optics: OpticsSettings
    ) {
        if (!optics.hasDefringe) return
        val n = w * h
        val purpleAmt = (optics.defringePurple / 100f).coerceIn(0f, 1f)
        val greenAmt = (optics.defringeGreen / 100f).coerceIn(0f, 1f)

        val lum = FloatArray(n) { i -> EmreColorScience.luminance2020(rPlane[i], gPlane[i], bPlane[i]) }
        val blurredLum = EmreDevelopFilters.boxBlur(lum, w, h, 2)
        val lab = FloatArray(3)
        val rgb = FloatArray(3)

        for (i in 0 until n) {
            val edge = abs(lum[i] - blurredLum[i])
            if (edge < 0.015f) continue
            val edgeWeight = EmreColorScience.smoothstep(0.015f, 0.14f, edge)

            EmreColorScience.oklabFrom2020(rPlane[i], gPlane[i], bPlane[i], lab)
            val c = hypot(lab[1], lab[2])
            if (c < 0.03f) continue
            val hueDeg = ((Math.toDegrees(atan2(lab[2], lab[1]).toDouble()).toFloat() % 360f) + 360f) % 360f

            var suppress = 0f
            if (purpleAmt > 0f) {
                val dp = abs(EmreColorScience.wrapAngleDeg(hueDeg - 315f))
                if (dp < 50f) {
                    suppress = max(suppress, purpleAmt * (1f - EmreColorScience.smoothstep(18f, 50f, dp)))
                }
            }
            if (greenAmt > 0f) {
                val dg = abs(EmreColorScience.wrapAngleDeg(hueDeg - 142f))
                if (dg < 45f) {
                    suppress = max(suppress, greenAmt * (1f - EmreColorScience.smoothstep(16f, 45f, dg)))
                }
            }
            val k = (suppress * edgeWeight).coerceIn(0f, 0.95f)
            if (k > 0.01f) {
                EmreColorScience.oklabTo2020(lab[0], lab[1] * (1f - k), lab[2] * (1f - k), rgb)
                rPlane[i] = rgb[0].coerceAtLeast(0f)
                gPlane[i] = rgb[1].coerceAtLeast(0f)
                bPlane[i] = rgb[2].coerceAtLeast(0f)
            }
        }
    }

    // -------------------------------------------------------------------------
    // 3. Convert Film Negative in Optical Density Space (crates/film/src/film.rs)
    // -------------------------------------------------------------------------

    fun applyConvertNegative(
        rPlane: FloatArray,
        gPlane: FloatArray,
        bPlane: FloatArray,
        w: Int,
        h: Int,
        neg: NegativeSettings
    ) {
        if (!neg.isActive) return
        val n = w * h
        if (n == 0) return

        // Measure per-channel film base (98th percentile transmittance) & densest highlight (2nd percentile)
        val step = max(1, n / 4096)
        val rSamples = ArrayList<Float>(n / step + 1)
        val gSamples = ArrayList<Float>(n / step + 1)
        val bSamples = ArrayList<Float>(n / step + 1)
        var i = 0
        while (i < n) {
            rSamples.add(rPlane[i].coerceAtLeast(1e-4f))
            gSamples.add(gPlane[i].coerceAtLeast(1e-4f))
            bSamples.add(bPlane[i].coerceAtLeast(1e-4f))
            i += step
        }
        rSamples.sort(); gSamples.sort(); bSamples.sort()
        fun pct(list: List<Float>, p: Float): Float =
            list[((list.size - 1) * p).roundToInt().coerceIn(0, list.lastIndex)]

        val baseR = if (neg.autoMeasureBase) pct(rSamples, 0.98f).coerceAtLeast(0.02f) else 0.85f
        val baseG = if (neg.autoMeasureBase) pct(gSamples, 0.98f).coerceAtLeast(0.02f) else 0.55f
        val baseB = if (neg.autoMeasureBase) pct(bSamples, 0.98f).coerceAtLeast(0.02f) else 0.35f

        val denseR = pct(rSamples, 0.02f).coerceIn(1e-4f, baseR * 0.95f)
        val denseG = pct(gSamples, 0.02f).coerceIn(1e-4f, baseG * 0.95f)
        val denseB = pct(bSamples, 0.02f).coerceIn(1e-4f, baseB * 0.95f)

        val invGamma = 1.0 / neg.densityGamma.coerceIn(0.35f, 1.5f).toDouble()
        val maxExpR = (baseR / denseR).toDouble().pow(invGamma).toFloat().coerceAtLeast(1.05f)
        val maxExpG = (baseG / denseG).toDouble().pow(invGamma).toFloat().coerceAtLeast(1.05f)
        val maxExpB = (baseB / denseB).toDouble().pow(invGamma).toFloat().coerceAtLeast(1.05f)

        val blackOffset = (neg.blackPoint / 100f) * 0.12f
        val whiteScale = 1f + (neg.whitePoint / 100f) * 0.35f
        val warmR = 1f + (neg.warmth / 100f) * 0.25f
        val warmB = 1f - (neg.warmth / 100f) * 0.25f
        val tintG = 1f - (neg.tint / 100f) * 0.20f

        for (idx in 0 until n) {
            // LightCraft film::exposure: E = (t_base / t)^(1/gamma), normalized to [0..1]
            val tr = rPlane[idx].coerceIn(1e-4f, baseR)
            val tg = gPlane[idx].coerceIn(1e-4f, baseG)
            val tb = bPlane[idx].coerceIn(1e-4f, baseB)

            var er = (((baseR / tr).toDouble().pow(invGamma).toFloat() - 1f) / (maxExpR - 1f))
            var eg = (((baseG / tg).toDouble().pow(invGamma).toFloat() - 1f) / (maxExpG - 1f))
            var eb = (((baseB / tb).toDouble().pow(invGamma).toFloat() - 1f) / (maxExpB - 1f))

            er = ((er * whiteScale + blackOffset) * warmR).coerceAtLeast(0f)
            eg = ((eg * whiteScale + blackOffset) * tintG).coerceAtLeast(0f)
            eb = ((eb * whiteScale + blackOffset) * warmB).coerceAtLeast(0f)

            if (neg.isMonochrome) {
                val y = EmreColorScience.luminance2020(er, eg, eb)
                rPlane[idx] = y; gPlane[idx] = y; bPlane[idx] = y
            } else {
                rPlane[idx] = er; gPlane[idx] = eg; bPlane[idx] = eb
            }
        }
    }

    // -------------------------------------------------------------------------
    // 4. Camera Calibration & RGB Channel Mixer (colorops.rs)
    // -------------------------------------------------------------------------

    fun applyCalibrationAndChannelMixer(
        rPlane: FloatArray,
        gPlane: FloatArray,
        bPlane: FloatArray,
        n: Int,
        calibration: CameraCalibrationSettings,
        channelMixer: ChannelMixerSettings
    ) {
        if (calibration.isIdentity && channelMixer.isIdentity) return

        // Start with Channel Mixer 3x3 matrix (or identity)
        var mat = if (!channelMixer.isIdentity) {
            doubleArrayOf(
                channelMixer.rr / 100.0, channelMixer.rg / 100.0, channelMixer.rb / 100.0,
                channelMixer.gr / 100.0, channelMixer.gg / 100.0, channelMixer.gb / 100.0,
                channelMixer.br / 100.0, channelMixer.bg / 100.0, channelMixer.bb / 100.0
            )
        } else {
            doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0)
        }

        // Compose white-preserving Camera Calibration primary shifts
        if (!calibration.isIdentity) {
            val rHue = (calibration.redHue / 100.0) * 0.25
            val gHue = (calibration.greenHue / 100.0) * 0.25
            val bHue = (calibration.blueHue / 100.0) * 0.25
            val rSat = 1.0 + (calibration.redSat / 100.0) * 0.35
            val gSat = 1.0 + (calibration.greenSat / 100.0) * 0.35
            val bSat = 1.0 + (calibration.blueSat / 100.0) * 0.35

            // Build primary columns and normalize each row sum to 1.0 so neutral white stays neutral
            val raw = doubleArrayOf(
                rSat, -gHue * 0.6, bHue * 0.6,
                rHue * 0.6, gSat, -bHue * 0.6,
                -rHue * 0.6, gHue * 0.6, bSat
            )
            for (row in 0 until 3) {
                val sum = raw[row * 3] + raw[row * 3 + 1] + raw[row * 3 + 2]
                if (abs(sum) > 1e-4) {
                    raw[row * 3] /= sum
                    raw[row * 3 + 1] /= sum
                    raw[row * 3 + 2] /= sum
                }
            }
            mat = EmreColorScience.mul3x3(raw, mat)
        }

        val m00 = mat[0].toFloat(); val m01 = mat[1].toFloat(); val m02 = mat[2].toFloat()
        val m10 = mat[3].toFloat(); val m11 = mat[4].toFloat(); val m12 = mat[5].toFloat()
        val m20 = mat[6].toFloat(); val m21 = mat[7].toFloat(); val m22 = mat[8].toFloat()
        val shTint = (calibration.shadowTint / 100f) * 0.04f

        for (i in 0 until n) {
            val r = rPlane[i]; val g = gPlane[i]; val b = bPlane[i]
            var nr = (m00 * r + m01 * g + m02 * b).coerceAtLeast(0f)
            var ng = (m10 * r + m11 * g + m12 * b).coerceAtLeast(0f)
            var nb = (m20 * r + m21 * g + m22 * b).coerceAtLeast(0f)
            if (abs(shTint) > 1e-4f) {
                val lum = EmreColorScience.luminance2020(nr, ng, nb)
                val shW = (1f - EmreColorScience.smoothstep(0f, 0.25f, lum))
                // Positive shadowTint adds magenta (+R/+B, -G); negative adds green
                nr = (nr + shTint * shW * 0.5f).coerceAtLeast(0f)
                ng = (ng - shTint * shW).coerceAtLeast(0f)
                nb = (nb + shTint * shW * 0.5f).coerceAtLeast(0f)
            }
            rPlane[i] = nr; gPlane[i] = ng; bPlane[i] = nb
        }
    }

    // -------------------------------------------------------------------------
    // 5. Point Color (targeted OkLCh color swatch adjustments)
    // -------------------------------------------------------------------------

    fun applyPointColors(
        rPlane: FloatArray,
        gPlane: FloatArray,
        bPlane: FloatArray,
        n: Int,
        entries: List<PointColorEntry>
    ) {
        val active = entries.filter { !it.isIdentity }
        if (active.isEmpty()) return

        val lab = FloatArray(3)
        val rgb = FloatArray(3)
        for (i in 0 until n) {
            EmreColorScience.oklabFrom2020(rPlane[i], gPlane[i], bPlane[i], lab)
            var l = lab[0]
            var c = hypot(lab[1], lab[2])
            if (c < 1e-4f) continue
            var hueRad = atan2(lab[2], lab[1])
            var changed = false

            for (p in active) {
                val hueDeg = ((Math.toDegrees(hueRad.toDouble()).toFloat() % 360f) + 360f) % 360f
                val rangeScale = (p.range / 50f).coerceIn(0.2f, 2.0f)
                val dh = EmreColorScience.wrapAngleDeg(hueDeg - p.targetHueDeg) / (28f * rangeScale)
                val dc = (c - p.targetChroma) / (0.12f * rangeScale)
                val dl = (l - p.targetLightness) / (0.35f * rangeScale)
                val w = exp(-0.5f * (dh * dh + dc * dc + dl * dl))
                if (w > 1e-3f) {
                    hueRad += (p.hueShift / 100f) * 0.65f * w
                    c = (c * (1f + (p.satShift / 100f) * w).coerceAtLeast(0f))
                    l = (l + (p.lumShift / 100f) * 0.28f * w).coerceIn(0f, 1.2f)
                    changed = true
                }
            }
            if (changed) {
                EmreColorScience.oklabTo2020(l, c * cos(hueRad), c * sin(hueRad), rgb)
                rPlane[i] = rgb[0].coerceAtLeast(0f)
                gPlane[i] = rgb[1].coerceAtLeast(0f)
                bPlane[i] = rgb[2].coerceAtLeast(0f)
            }
        }
    }

    // -------------------------------------------------------------------------
    // 6. Spot Removal (Heal log-ratio blend & Clone) + Red-Eye / Pet-Eye
    // -------------------------------------------------------------------------

    fun applySpots(
        rPlane: FloatArray,
        gPlane: FloatArray,
        bPlane: FloatArray,
        w: Int,
        h: Int,
        spots: List<SpotRemovalEntry>
    ) {
        if (spots.isEmpty()) return
        val longEdge = max(w, h).toFloat()

        for (spot in spots) {
            val radPx = (spot.radius * longEdge).coerceAtLeast(2f)
            val tx = spot.x * w
            val ty = spot.y * h
            val sx = spot.sourceX * w
            val sy = spot.sourceY * h
            val opacity = (spot.opacity / 100f).coerceIn(0f, 1f)
            val featherFrac = (spot.feather / 100f).coerceIn(0.05f, 0.95f)
            val innerR = radPx * (1f - featherFrac)

            val x0 = max(0, floor(tx - radPx - 1).toInt())
            val x1 = min(w - 1, floor(tx + radPx + 1).toInt())
            val y0 = max(0, floor(ty - radPx - 1).toInt())
            val y1 = min(h - 1, floor(ty + radPx + 1).toInt())

            // For HEAL mode, estimate destination-to-source mean illumination ratio along perimeter
            var gainR = 1f; var gainG = 1f; var gainB = 1f
            if (spot.kind == SpotRemovalKind.HEAL) {
                var dstR = 0f; var dstG = 0f; var dstB = 0f
                var srcR = 0f; var srcG = 0f; var srcB = 0f
                var count = 0
                val samples = 24
                for (k in 0 until samples) {
                    val ang = (2.0 * PI * k / samples)
                    val ox = (cos(ang) * radPx).toFloat()
                    val oy = (sin(ang) * radPx).toFloat()
                    val px = (tx + ox).roundToInt().coerceIn(0, w - 1)
                    val py = (ty + oy).roundToInt().coerceIn(0, h - 1)
                    val qx = (sx + ox).roundToInt().coerceIn(0, w - 1)
                    val qy = (sy + oy).roundToInt().coerceIn(0, h - 1)
                    val pi = py * w + px
                    val qi = qy * w + qx
                    dstR += rPlane[pi]; dstG += gPlane[pi]; dstB += bPlane[pi]
                    srcR += rPlane[qi]; srcG += gPlane[qi]; srcB += bPlane[qi]
                    count++
                }
                if (count > 0) {
                    gainR = ((dstR + 1e-3f) / (srcR + 1e-3f)).coerceIn(0.4f, 2.5f)
                    gainG = ((dstG + 1e-3f) / (srcG + 1e-3f)).coerceIn(0.4f, 2.5f)
                    gainB = ((dstB + 1e-3f) / (srcB + 1e-3f)).coerceIn(0.4f, 2.5f)
                }
            }

            // Copy patch buffer first so overlapping src/dst regions never smear
            val bw = (x1 - x0 + 1).coerceAtLeast(1)
            val bh = (y1 - y0 + 1).coerceAtLeast(1)
            val patchR = FloatArray(bw * bh)
            val patchG = FloatArray(bw * bh)
            val patchB = FloatArray(bw * bh)
            for (y in y0..y1) {
                for (x in x0..x1) {
                    val qx = (sx + (x - tx)).roundToInt().coerceIn(0, w - 1)
                    val qy = (sy + (y - ty)).roundToInt().coerceIn(0, h - 1)
                    val qi = qy * w + qx
                    val bi = (y - y0) * bw + (x - x0)
                    patchR[bi] = rPlane[qi] * gainR
                    patchG[bi] = gPlane[qi] * gainG
                    patchB[bi] = bPlane[qi] * gainB
                }
            }

            for (y in y0..y1) {
                for (x in x0..x1) {
                    val dist = hypot(x - tx, y - ty)
                    if (dist >= radPx) continue
                    val mask = (1f - EmreColorScience.smoothstep(innerR, radPx, dist)) * opacity
                    val idx = y * w + x
                    val bi = (y - y0) * bw + (x - x0)
                    rPlane[idx] = rPlane[idx] + (patchR[bi] - rPlane[idx]) * mask
                    gPlane[idx] = gPlane[idx] + (patchG[bi] - gPlane[idx]) * mask
                    bPlane[idx] = bPlane[idx] + (patchB[bi] - bPlane[idx]) * mask
                }
            }
        }
    }

    fun applyRedEyes(
        rPlane: FloatArray,
        gPlane: FloatArray,
        bPlane: FloatArray,
        w: Int,
        h: Int,
        eyes: List<RedEyeEntry>
    ) {
        if (eyes.isEmpty()) return
        val longEdge = max(w, h).toFloat()

        for (eye in eyes) {
            val radPx = (eye.radius * longEdge).coerceAtLeast(2f)
            val cx = eye.x * w
            val cy = eye.y * h
            val darken = (eye.darken / 100f).coerceIn(0f, 1f)

            val x0 = max(0, floor(cx - radPx).toInt())
            val x1 = min(w - 1, floor(cx + radPx).toInt())
            val y0 = max(0, floor(cy - radPx).toInt())
            val y1 = min(h - 1, floor(cy + radPx).toInt())

            for (y in y0..y1) {
                for (x in x0..x1) {
                    val dist = hypot(x - cx, y - cy)
                    if (dist >= radPx) continue
                    val edgeFalloff = 1f - EmreColorScience.smoothstep(radPx * 0.55f, radPx, dist)
                    val idx = y * w + x
                    val r = rPlane[idx]; val g = gPlane[idx]; val b = bPlane[idx]

                    if (eye.petEye) {
                        // Pet eye: darken bright tapetum glow to natural dark pupil
                        val lum = EmreColorScience.luminance2020(r, g, b)
                        val glowMask = EmreColorScience.smoothstep(0.08f, 0.35f, lum) * edgeFalloff
                        val darkLevel = 0.015f * (1f - darken * 0.7f)
                        rPlane[idx] = r + (darkLevel - r) * glowMask
                        gPlane[idx] = g + (darkLevel - g) * glowMask
                        bPlane[idx] = b + (darkLevel - b) * glowMask
                    } else {
                        // Red eye (LightCraft redeye.rs): red-dominant pixel gate preserves iris & catchlights
                        val sum = (r + g + b).coerceAtLeast(1e-5f)
                        val redness = (r - max(g, b)) / sum
                        val redMask = EmreColorScience.smoothstep(0.08f, 0.28f, redness) * edgeFalloff
                        if (redMask > 0.01f) {
                            val neutral = (g + b) * 0.5f * (1f - darken * 0.75f)
                            rPlane[idx] = r + (neutral - r) * redMask
                            gPlane[idx] = g + (neutral - g) * redMask * 0.65f
                            bPlane[idx] = b + (neutral - b) * redMask * 0.65f
                        }
                    }
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // 7. Lens Blur (Multi-Level Bokeh Depth-of-Field, lens_blur.rs)
    // -------------------------------------------------------------------------

    fun applyLensBlur(
        rPlane: FloatArray,
        gPlane: FloatArray,
        bPlane: FloatArray,
        w: Int,
        h: Int,
        blur: LensBlurSettings,
        draft: Boolean
    ) {
        if (!blur.isActive) return
        val n = w * h
        val longEdge = max(w, h).toFloat()
        val maxRadPx = ((blur.amount / 100f) * 0.032f * longEdge).coerceIn(1f, if (draft) 14f else 28f)
        val boost = (blur.bokehBoost / 100f) * 3.0f

        // Compute per-pixel Circle of Confusion (0 = sharp in-focus, 1 = max background blur)
        val coc = FloatArray(n)
        val transitionW = 0.05f + (blur.transition / 100f) * 0.35f
        val invW = 1f / w.toFloat()
        val invH = 1f / h.toFloat()

        if (blur.focusMode == LensBlurFocusMode.SUBJECT) {
            val subjectMatte = buildSubjectMatte(rPlane, gPlane, bPlane, w, h)
            for (i in 0 until n) {
                coc[i] = (1f - subjectMatte[i]).coerceIn(0f, 1f)
            }
        } else {
            for (y in 0 until h) {
                val ny = (y + 0.5f) * invH
                val rowOff = y * w
                for (x in 0 until w) {
                    val nx = (x + 0.5f) * invW
                    val dist = when (blur.focusMode) {
                        LensBlurFocusMode.TILT_SHIFT -> abs(ny - blur.focusY)
                        else -> hypot(nx - blur.focusX, ny - blur.focusY)
                    }
                    coc[rowOff + x] = EmreColorScience.smoothstep(
                        blur.focusRadius,
                        blur.focusRadius + transitionW,
                        dist
                    )
                }
            }
        }

        // Apply highlight specular boost before spreading (LightCraft BOOST_GAIN)
        val br = FloatArray(n)
        val bg = FloatArray(n)
        val bb = FloatArray(n)
        for (i in 0 until n) {
            val wOut = coc[i]
            val lum = EmreColorScience.luminance2020(rPlane[i], gPlane[i], bPlane[i])
            val hiGain = if (boost > 0.01f && lum > 0.55f) {
                1f + boost * wOut * EmreColorScience.smoothstep(0.55f, 1.0f, lum)
            } else 1f
            br[i] = rPlane[i] * hiGain
            bg[i] = gPlane[i] * hiGain
            bb[i] = bPlane[i] * hiGain
        }

        // 2-tier fast Gaussian blur levels (mid + far) blended smoothly by CoC
        val rMid = max(1, (maxRadPx * 0.45f).roundToInt())
        val rFar = max(2, maxRadPx.roundToInt())
        val midR = EmreDevelopFilters.fastGaussianBlur(br, w, h, rMid)
        val midG = EmreDevelopFilters.fastGaussianBlur(bg, w, h, rMid)
        val midB = EmreDevelopFilters.fastGaussianBlur(bb, w, h, rMid)

        val farR = EmreDevelopFilters.fastGaussianBlur(br, w, h, rFar)
        val farG = EmreDevelopFilters.fastGaussianBlur(bg, w, h, rFar)
        val farB = EmreDevelopFilters.fastGaussianBlur(bb, w, h, rFar)

        for (i in 0 until n) {
            val c = coc[i]
            if (c <= 0.005f) continue
            if (c < 0.5f) {
                val t = c * 2f
                rPlane[i] = rPlane[i] + (midR[i] - rPlane[i]) * t
                gPlane[i] = gPlane[i] + (midG[i] - gPlane[i]) * t
                bPlane[i] = bPlane[i] + (midB[i] - bPlane[i]) * t
            } else {
                val t = (c - 0.5f) * 2f
                rPlane[i] = midR[i] + (farR[i] - midR[i]) * t
                gPlane[i] = midG[i] + (farG[i] - midG[i]) * t
                bPlane[i] = midB[i] + (farB[i] - midB[i]) * t
            }
        }
    }

    // -------------------------------------------------------------------------
    // 8. Local Masking (Sky, Subject, Background, Linear, Radial, Luma, Color)
    // -------------------------------------------------------------------------

    fun applyMasks(
        rPlane: FloatArray,
        gPlane: FloatArray,
        bPlane: FloatArray,
        w: Int,
        h: Int,
        masks: List<DevelopMaskLayer>,
        draft: Boolean
    ) {
        val activeMasks = masks.filter { it.isActive }
        if (activeMasks.isEmpty()) return

        val n = w * h
        val invW = 1f / w.toFloat()
        val invH = 1f / h.toFloat()
        var cachedSubject: FloatArray? = null
        var cachedSky: FloatArray? = null
        var cachedLogLumBlur: FloatArray? = null

        for (mask in activeMasks) {
            val matte = when (mask.kind) {
                MaskShapeKind.SKY -> {
                    val sky = cachedSky ?: buildSkyMatte(rPlane, gPlane, bPlane, w, h).also { cachedSky = it }
                    sky
                }
                MaskShapeKind.SUBJECT -> {
                    val subj = cachedSubject ?: buildSubjectMatte(rPlane, gPlane, bPlane, w, h).also { cachedSubject = it }
                    subj
                }
                MaskShapeKind.BACKGROUND -> {
                    val subj = cachedSubject ?: buildSubjectMatte(rPlane, gPlane, bPlane, w, h).also { cachedSubject = it }
                    FloatArray(n) { i -> 1f - subj[i] }
                }
                MaskShapeKind.LINEAR_GRADIENT -> {
                    val dx = mask.x1 - mask.x0
                    val dy = mask.y1 - mask.y0
                    val len2 = (dx * dx + dy * dy).coerceAtLeast(1e-4f)
                    FloatArray(n).also { out ->
                        for (y in 0 until h) {
                            val ny = (y + 0.5f) * invH
                            val rowOff = y * w
                            for (x in 0 until w) {
                                val nx = (x + 0.5f) * invW
                                val proj = ((nx - mask.x0) * dx + (ny - mask.y0) * dy) / len2
                                out[rowOff + x] = 1f - EmreColorScience.smoothstep(0f, 1f, proj)
                            }
                        }
                    }
                }
                MaskShapeKind.RADIAL_GRADIENT -> {
                    val rx = mask.radiusX.coerceAtLeast(0.02f)
                    val ry = mask.radiusY.coerceAtLeast(0.02f)
                    val inner = (1f - (mask.feather / 100f).coerceIn(0.05f, 0.98f))
                    FloatArray(n).also { out ->
                        for (y in 0 until h) {
                            val ny = (y + 0.5f) * invH
                            val rowOff = y * w
                            for (x in 0 until w) {
                                val nx = (x + 0.5f) * invW
                                val d = hypot((nx - mask.x0) / rx, (ny - mask.y0) / ry)
                                out[rowOff + x] = 1f - EmreColorScience.smoothstep(inner, 1f, d)
                            }
                        }
                    }
                }
                MaskShapeKind.LUMINANCE_RANGE -> {
                    val smooth = 0.02f + (mask.rangeSmooth / 100f) * 0.25f
                    FloatArray(n) { i ->
                        val lum = EmreColorScience.linearToSrgb(
                            EmreColorScience.luminance2020(rPlane[i], gPlane[i], bPlane[i]).coerceIn(0f, 1f)
                        )
                        val lo = EmreColorScience.smoothstep(mask.rangeMin - smooth, mask.rangeMin + smooth * 0.5f, lum)
                        val hi = 1f - EmreColorScience.smoothstep(mask.rangeMax - smooth * 0.5f, mask.rangeMax + smooth, lum)
                        (lo * hi).coerceIn(0f, 1f)
                    }
                }
                MaskShapeKind.COLOR_RANGE -> {
                    val spread = 18f + (mask.rangeSmooth / 100f) * 55f
                    val lab = FloatArray(3)
                    FloatArray(n) { i ->
                        EmreColorScience.oklabFrom2020(rPlane[i], gPlane[i], bPlane[i], lab)
                        val c = hypot(lab[1], lab[2])
                        if (c < 0.015f) 0f else {
                            val deg = ((Math.toDegrees(atan2(lab[2], lab[1]).toDouble()).toFloat() % 360f) + 360f) % 360f
                            val d = abs(EmreColorScience.wrapAngleDeg(deg - mask.targetHueDeg))
                            val hueW = 1f - EmreColorScience.smoothstep(spread * 0.35f, spread, d)
                            val cW = EmreColorScience.smoothstep(0.015f, 0.06f, c)
                            (hueW * cW).coerceIn(0f, 1f)
                        }
                    }
                }
            }

            val adj = mask.adjust
            val opacity = (mask.opacity / 100f).coerceIn(0f, 1f)
            val expEv = adj.exposure
            val contrast = adj.contrast / 100f
            val highlights = adj.highlights / 100f
            val shadows = adj.shadows / 100f
            val temp = adj.tempShift / 100f
            val tint = adj.tintShift / 100f
            val sat = adj.saturation / 100f
            val hueRadShift = Math.toRadians(adj.hueShift.toDouble()).toFloat()
            val clarity = adj.clarity / 100f
            val dehaze = adj.dehaze / 100f

            if (abs(clarity) >= 0.01f && cachedLogLumBlur == null) {
                val ll = FloatArray(n) { i ->
                    EmreColorScience.linearToSrgb(
                        EmreColorScience.luminance2020(rPlane[i], gPlane[i], bPlane[i]).coerceIn(0f, 1f)
                    )
                }
                val rad = max(2, (0.02f * max(w, h)).roundToInt().coerceAtMost(if (draft) 8 else 16))
                cachedLogLumBlur = EmreDevelopFilters.boxBlur(ll, w, h, rad)
            }

            val lab = FloatArray(3)
            val rgb = FloatArray(3)

            for (i in 0 until n) {
                val rawW = if (mask.inverted) 1f - matte[i] else matte[i]
                val wMask = (rawW * opacity).coerceIn(0f, 1f)
                if (wMask < 0.004f) continue

                var r = rPlane[i]
                var g = gPlane[i]
                var b = bPlane[i]

                // Local Exposure + Highlights/Shadows
                if (abs(expEv) >= 0.005f || abs(highlights) >= 0.01f || abs(shadows) >= 0.01f) {
                    val lum = EmreColorScience.luminance2020(r, g, b).coerceIn(0f, 1f)
                    val sLum = EmreColorScience.linearToSrgb(lum)
                    val hiW = EmreColorScience.smoothstep(0.45f, 0.95f, sLum)
                    val shW = 1f - EmreColorScience.smoothstep(0.05f, 0.55f, sLum)
                    val totalEv = (expEv + highlights * 1.1f * hiW + shadows * 1.1f * shW) * wMask
                    val gain = 2.0.pow(totalEv.coerceIn(-4f, 4f).toDouble()).toFloat()
                    r *= gain; g *= gain; b *= gain
                }

                // Local Temp / Tint
                if (abs(temp) >= 0.01f || abs(tint) >= 0.01f) {
                    r *= (1f + temp * 0.25f * wMask + tint * 0.10f * wMask).coerceAtLeast(0.1f)
                    g *= (1f - tint * 0.18f * wMask).coerceAtLeast(0.1f)
                    b *= (1f - temp * 0.25f * wMask + tint * 0.10f * wMask).coerceAtLeast(0.1f)
                }

                // Local Contrast / Dehaze / Clarity
                if (abs(contrast) >= 0.01f || abs(dehaze) >= 0.01f || abs(clarity) >= 0.01f) {
                    val lum = EmreColorScience.luminance2020(r, g, b).coerceIn(0f, 1f)
                    var s = EmreColorScience.linearToSrgb(lum)
                    if (abs(contrast) >= 0.01f) {
                        val cFactor = 1f + contrast * 0.65f * wMask
                        s = ((s - 0.5f) * cFactor + 0.5f).coerceIn(0f, 1f)
                    }
                    if (abs(dehaze) >= 0.01f) {
                        val dh = dehaze * 0.22f * wMask
                        s = ((s - dh * 0.5f) / (1f - dh * 0.45f).coerceAtLeast(0.4f)).coerceIn(0f, 1f)
                    }
                    val blurArr = cachedLogLumBlur
                    if (abs(clarity) >= 0.01f && blurArr != null) {
                        val detail = s - blurArr[i]
                        s = (s + detail * clarity * 0.9f * wMask).coerceIn(0f, 1f)
                    }
                    val newLin = EmreColorScience.srgbToLinear(s)
                    if (lum > 1e-5f) {
                        val ratio = (newLin / lum).coerceIn(0.1f, 5f)
                        r *= ratio; g *= ratio; b *= ratio
                    }
                }

                // Local Saturation & Hue Shift in OkLCh
                if (abs(sat) >= 0.01f || abs(hueRadShift) >= 0.01f) {
                    EmreColorScience.oklabFrom2020(r, g, b, lab)
                    var c = hypot(lab[1], lab[2])
                    var hRad = atan2(lab[2], lab[1])
                    c *= (1f + sat * wMask).coerceAtLeast(0f)
                    hRad += hueRadShift * wMask
                    EmreColorScience.oklabTo2020(lab[0], c * cos(hRad), c * sin(hRad), rgb)
                    r = rgb[0].coerceAtLeast(0f)
                    g = rgb[1].coerceAtLeast(0f)
                    b = rgb[2].coerceAtLeast(0f)
                }

                rPlane[i] = r; gPlane[i] = g; bPlane[i] = b
            }
        }
    }

    /**
     * Classical Sky heuristic (upper-frame bias + brightness + blue/neutral chromaticity + guided refine).
     */
    private fun buildSkyMatte(rPlane: FloatArray, gPlane: FloatArray, bPlane: FloatArray, w: Int, h: Int): FloatArray {
        val n = w * h
        val raw = FloatArray(n)
        val guide = FloatArray(n)
        val invH = 1f / h.toFloat()
        for (y in 0 until h) {
            val ny = (y + 0.5f) * invH
            val topBias = 1f - EmreColorScience.smoothstep(0.32f, 0.78f, ny)
            val rowOff = y * w
            for (x in 0 until w) {
                val i = rowOff + x
                val r = rPlane[i]; val g = gPlane[i]; val b = bPlane[i]
                val lum = EmreColorScience.linearToSrgb(EmreColorScience.luminance2020(r, g, b).coerceIn(0f, 1f))
                guide[i] = lum
                val brightW = EmreColorScience.smoothstep(0.28f, 0.65f, lum)
                val blueCoolW = EmreColorScience.smoothstep(-0.08f, 0.12f, b - r * 0.85f)
                raw[i] = (topBias * brightW * (0.45f + 0.55f * blueCoolW)).coerceIn(0f, 1f)
            }
        }
        val rad = max(2, (0.025f * max(w, h)).roundToInt().coerceAtMost(14))
        val (a, b) = EmreDevelopFilters.guidedCrossCoeffs(guide, raw, w, h, rad, 0.01f)
        return FloatArray(n) { i -> (a[i] * guide[i] + b[i]).coerceIn(0f, 1f) }
    }

    /**
     * Classical Subject saliency heuristic (center prior + local contrast + chroma + guided refine).
     */
    private fun buildSubjectMatte(rPlane: FloatArray, gPlane: FloatArray, bPlane: FloatArray, w: Int, h: Int): FloatArray {
        val n = w * h
        val guide = FloatArray(n) { i ->
            EmreColorScience.linearToSrgb(EmreColorScience.luminance2020(rPlane[i], gPlane[i], bPlane[i]).coerceIn(0f, 1f))
        }
        val blur = EmreDevelopFilters.boxBlur(guide, w, h, max(2, (0.02f * max(w, h)).roundToInt().coerceAtMost(10)))
        val raw = FloatArray(n)
        val invW = 1f / w.toFloat()
        val invH = 1f / h.toFloat()
        for (y in 0 until h) {
            val ny = (y + 0.5f) * invH
            val rowOff = y * w
            for (x in 0 until w) {
                val nx = (x + 0.5f) * invW
                val i = rowOff + x
                val dist = hypot((nx - 0.5f) * 1.45f, (ny - 0.52f) * 1.25f)
                val centerPrior = 1f - EmreColorScience.smoothstep(0.22f, 0.78f, dist)
                val localDetail = EmreColorScience.smoothstep(0.02f, 0.18f, abs(guide[i] - blur[i]))
                raw[i] = (centerPrior * (0.65f + 0.35f * localDetail)).coerceIn(0f, 1f)
            }
        }
        val rad = max(2, (0.03f * max(w, h)).roundToInt().coerceAtMost(16))
        val (a, b) = EmreDevelopFilters.guidedCrossCoeffs(guide, raw, w, h, rad, 0.015f)
        return FloatArray(n) { i -> (a[i] * guide[i] + b[i]).coerceIn(0f, 1f) }
    }
}
