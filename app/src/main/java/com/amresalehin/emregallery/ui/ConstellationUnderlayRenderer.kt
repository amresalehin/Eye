package com.amresalehin.emregallery.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import com.amresalehin.emregallery.semantic.EmbeddingGraphEngine
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Zero-allocation procedural spatial underlay renderer for the 3D 360° Constellation screen
 * (Celestial Dome): dome vignette, clipped celestial graticule, starfield, and cluster nebulae.
 */
internal object ConstellationUnderlayRenderer {

    private const val DOME_RADIUS = 1.95f
    private const val STAR_RADIUS = 2.10f
    private const val STAR_COUNT = 180
    private const val RING_SEGMENTS = 48

    private class PolylineLoop3D(
        val xs: FloatArray,
        val ys: FloatArray,
        val zs: FloatArray,
        val isEquator: Boolean
    )

    private val starX = FloatArray(STAR_COUNT)
    private val starY = FloatArray(STAR_COUNT)
    private val starZ = FloatArray(STAR_COUNT)
    private val starSize = FloatArray(STAR_COUNT)
    private val starAlpha = FloatArray(STAR_COUNT)
    private val graticuleLoops: List<PolylineLoop3D>

    init {
        val goldenAngle = 2.3999632f
        for (i in 0 until STAR_COUNT) {
            val y = 1f - (2f * (i + 0.5f) / STAR_COUNT.toFloat())
            val r = sqrt((1f - y * y).coerceAtLeast(0f))
            val theta = goldenAngle * i
            starX[i] = cos(theta) * r * STAR_RADIUS
            starY[i] = y * STAR_RADIUS
            starZ[i] = sin(theta) * r * STAR_RADIUS
            val t = (((i * 2654435761L) ushr 24) and 0xFFL) / 255f
            starSize[i] = 0.9f + t * 1.45f
            starAlpha[i] = 0.14f + t * 0.36f
        }

        val twoPi = 2f * PI.toFloat()
        val loops = ArrayList<PolylineLoop3D>(11)
        for (latDeg in floatArrayOf(-60f, -30f, 0f, 30f, 60f)) {
            val latRad = latDeg * (PI.toFloat() / 180f)
            val y = sin(latRad) * DOME_RADIUS
            val ringR = cos(latRad) * DOME_RADIUS
            val xs = FloatArray(RING_SEGMENTS) { s -> cos((s.toFloat() / RING_SEGMENTS) * twoPi) * ringR }
            val ys = FloatArray(RING_SEGMENTS) { y }
            val zs = FloatArray(RING_SEGMENTS) { s -> sin((s.toFloat() / RING_SEGMENTS) * twoPi) * ringR }
            loops.add(PolylineLoop3D(xs, ys, zs, isEquator = latDeg == 0f))
        }
        for (m in 0 until 6) {
            val az = m * (PI.toFloat() / 6f)
            val cosA = cos(az)
            val sinA = sin(az)
            val xs = FloatArray(RING_SEGMENTS) { s -> cos((s.toFloat() / RING_SEGMENTS) * twoPi) * DOME_RADIUS * cosA }
            val ys = FloatArray(RING_SEGMENTS) { s -> sin((s.toFloat() / RING_SEGMENTS) * twoPi) * DOME_RADIUS }
            val zs = FloatArray(RING_SEGMENTS) { s -> cos((s.toFloat() / RING_SEGMENTS) * twoPi) * DOME_RADIUS * sinA }
            loops.add(PolylineLoop3D(xs, ys, zs, isEquator = false))
        }
        graticuleLoops = loops
    }

    /**
     * Near-plane-clipped 3D segment projection shared by the celestial graticule and similarity edges.
     */
    internal inline fun clipAndProjectSegment3D(
        x1: Float, y1: Float, z1: Float,
        x2: Float, y2: Float, z2: Float,
        cx: Float, cy: Float, focal: Float,
        onSegment: (ax: Float, ay: Float, bx: Float, by: Float) -> Unit
    ) {
        val near = EmbeddingGraphEngine.INTERIOR_NEAR_PLANE
        if (z1 <= near && z2 <= near) return
        val ax: Float; val ay: Float; val bx: Float; val by: Float
        if (z1 > near && z2 > near) {
            ax = cx + (x1 / z1) * focal; ay = cy + (y1 / z1) * focal
            bx = cx + (x2 / z2) * focal; by = cy + (y2 / z2) * focal
        } else if (z1 > near) {
            ax = cx + (x1 / z1) * focal; ay = cy + (y1 / z1) * focal
            val t = (near - z1) / (z2 - z1)
            bx = cx + ((x1 + t * (x2 - x1)) / near) * focal
            by = cy + ((y1 + t * (y2 - y1)) / near) * focal
        } else {
            bx = cx + (x2 / z2) * focal; by = cy + (y2 / z2) * focal
            val t = (near - z2) / (z1 - z2)
            ax = cx + ((x2 + t * (x1 - x2)) / near) * focal
            ay = cy + ((y2 + t * (y1 - y2)) / near) * focal
        }
        onSegment(ax, ay, bx, by)
    }

    fun DrawScope.drawCelestialDome3D(
        yawRad: Float,
        pitchRad: Float,
        scale: Float,
        clusterCenters3DX: FloatArray,
        clusterCenters3DY: FloatArray,
        clusterCenters3DZ: FloatArray,
        clusterIds: IntArray,
        clusterSizes: IntArray,
        outlineColor: Color,
        onSurfaceColor: Color,
        onSurfaceVariant: Color,
        primaryColor: Color,
        clusterAccent: (Int) -> Color
    ) {
        val w = size.width; val h = size.height
        if (w <= 0f || h <= 0f || !w.isFinite() || !h.isFinite() ||
            !yawRad.isFinite() || !pitchRad.isFinite() || !scale.isFinite()
        ) return
        val cx = w * 0.5f; val cy = h * 0.5f
        val dollyDist = EmbeddingGraphEngine.dollyDistanceForScale(scale)
        val fovZoom = EmbeddingGraphEngine.dollyFovZoomForScale(scale)
        val focal = min(w, h) * EmbeddingGraphEngine.INTERIOR_FOCAL_FACTOR * fovZoom
        val near = EmbeddingGraphEngine.INTERIOR_NEAR_PLANE

        drawRect(
            brush = Brush.radialGradient(
                0.0f to Color.Transparent,
                0.65f to onSurfaceColor.copy(alpha = 0.025f),
                1.0f to onSurfaceColor.copy(alpha = 0.085f),
                center = Offset(cx, cy),
                radius = maxOf(w, h) * 0.78f
            )
        )

        val cosY = cos(yawRad); val sinY = sin(yawRad)
        val cosP = cos(pitchRad); val sinP = sin(pitchRad)

        // 1. Soft 3D cluster nebulae
        for (c in clusterIds.indices) {
            val rx = clusterCenters3DX[c] * cosY - clusterCenters3DZ[c] * sinY
            val rz1 = clusterCenters3DX[c] * sinY + clusterCenters3DZ[c] * cosY
            val ry = clusterCenters3DY[c] * cosP - rz1 * sinP
            val camZ = clusterCenters3DY[c] * sinP + rz1 * cosP + dollyDist
            if (camZ <= near) continue

            val invZ = 1f / camZ
            val sx = cx + rx * focal * invZ
            val sy = cy + ry * focal * invZ
            val sizeBoost = (0.75f + sqrt(clusterSizes[c].toFloat()) * 0.14f).coerceIn(0.8f, 1.9f)
            val maxGlowR = (min(w, h) * 0.52f).coerceAtLeast(1f)
            val minGlowR = min(48f, maxGlowR)
            val glowR = (focal * 0.24f * invZ * sizeBoost).coerceIn(minGlowR, maxGlowR)
            if (!sx.isFinite() || !sy.isFinite() || !glowR.isFinite() || glowR <= 1f) continue
            if (sx + glowR < 0f || sx - glowR > w || sy + glowR < 0f || sy - glowR > h) continue

            val accent = clusterAccent(clusterIds[c])
            val depthFade = (1.0f - (camZ - 0.35f) * 0.35f).coerceIn(0.35f, 1f)
            drawCircle(
                brush = Brush.radialGradient(
                    0.0f to accent.copy(alpha = 0.17f * depthFade),
                    0.55f to accent.copy(alpha = 0.065f * depthFade),
                    1.0f to Color.Transparent,
                    center = Offset(sx, sy),
                    radius = glowR
                ),
                radius = glowR,
                center = Offset(sx, sy)
            )
        }

        // 2. Clipped spherical celestial graticule
        val equatorColor = primaryColor.copy(alpha = 0.22f)
        val gridLineColor = outlineColor.copy(alpha = 0.14f)
        for (loop in graticuleLoops) {
            val lineColor = if (loop.isEquator) equatorColor else gridLineColor
            val strokeW = if (loop.isEquator) 1.35f else 0.9f
            var prevRx = 0f; var prevRy = 0f; var prevZ = 0f
            for (s in 0..loop.xs.size) {
                val idx = if (s == loop.xs.size) 0 else s
                val rx = loop.xs[idx] * cosY - loop.zs[idx] * sinY
                val rz1 = loop.xs[idx] * sinY + loop.zs[idx] * cosY
                val ry = loop.ys[idx] * cosP - rz1 * sinP
                val camZ = loop.ys[idx] * sinP + rz1 * cosP + dollyDist
                if (s > 0) {
                    clipAndProjectSegment3D(prevRx, prevRy, prevZ, rx, ry, camZ, cx, cy, focal) { ax, ay, bx, by ->
                        if (ax.isFinite() && ay.isFinite() && bx.isFinite() && by.isFinite() &&
                            !((ax < -80f && bx < -80f) || (ax > w + 80f && bx > w + 80f) ||
                                (ay < -80f && by < -80f) || (ay > h + 80f && by > h + 80f))
                        ) {
                            drawLine(lineColor, Offset(ax, ay), Offset(bx, by), strokeWidth = strokeW)
                        }
                    }
                }
                prevRx = rx; prevRy = ry; prevZ = camZ
            }
        }

        // 3. Deterministic outer starfield
        for (i in 0 until STAR_COUNT) {
            val rx = starX[i] * cosY - starZ[i] * sinY
            val rz1 = starX[i] * sinY + starZ[i] * cosY
            val ry = starY[i] * cosP - rz1 * sinP
            val camZ = starY[i] * sinP + rz1 * cosP
            if (camZ <= near) continue
            val invZ = 1f / camZ
            val sx = cx + rx * focal * invZ
            val sy = cy + ry * focal * invZ
            if (sx in -6f..(w + 6f) && sy in -6f..(h + 6f)) {
                drawCircle(onSurfaceVariant.copy(alpha = starAlpha[i]), starSize[i], Offset(sx, sy))
            }
        }
    }
}
