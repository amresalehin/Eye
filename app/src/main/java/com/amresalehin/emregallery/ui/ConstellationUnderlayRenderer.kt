package com.amresalehin.emregallery.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import com.amresalehin.emregallery.semantic.EmbeddingCluster
import com.amresalehin.emregallery.semantic.EmbeddingGraphEngine
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Zero-allocation procedural spatial underlay renderer for the Constellation screen:
 * - **2D Mode (Semantic Atlas)**: Zoom-adaptive coordinate grid, polar rings, and cluster contours.
 * - **3D 360° Mode (Celestial Dome)**: Dome vignette, clipped celestial graticule, starfield, and cluster nebulae.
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

    private val territoryDash = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
    private val polarRingDash = PathEffect.dashPathEffect(floatArrayOf(6f, 10f), 0f)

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

    private fun DrawScope.drawGridLines(
        step: Float,
        minX: Float, maxX: Float,
        minY: Float, maxY: Float,
        unitPx: Float, cx: Float, cy: Float, pan: Offset,
        color: Color, strokeWidth: Float
    ) {
        if (step <= 0f || !step.isFinite()) return
        var gx = floor(minX / step) * step
        var count = 0
        while (gx <= maxX && count++ < 96) {
            val sx = gx * unitPx + cx + pan.x
            drawLine(color, Offset(sx, 0f), Offset(sx, size.height), strokeWidth = strokeWidth)
            gx += step
        }
        var gy = floor(minY / step) * step
        count = 0
        while (gy <= maxY && count++ < 96) {
            val sy = gy * unitPx + cy + pan.y
            drawLine(color, Offset(0f, sy), Offset(size.width, sy), strokeWidth = strokeWidth)
            gy += step
        }
    }

    fun DrawScope.drawSemanticAtlas2D(
        scale: Float,
        panOffset: Offset,
        clusters: List<EmbeddingCluster>,
        outlineColor: Color,
        onSurfaceVariant: Color,
        clusterAccent: (Int) -> Color
    ) {
        val w = size.width; val h = size.height
        if (w <= 0f || h <= 0f) return
        val cx = w * 0.5f; val cy = h * 0.5f
        val unitPx = min(w, h) * 0.41f * scale
        if (unitPx <= 1f) return

        val minNormX = (-cx - panOffset.x) / unitPx
        val maxNormX = (w - cx - panOffset.x) / unitPx
        val minNormY = (-cy - panOffset.y) / unitPx
        val maxNormY = (h - cy - panOffset.y) / unitPx

        // Power-of-2 adaptive grid spacing so uncapped zoom stays crisp at any magnification
        val rawStep = 120f / unitPx
        val exp = floor(kotlin.math.ln(rawStep.coerceAtLeast(1e-6f)) / kotlin.math.ln(2f)).toInt()
        val majorStep = Math.pow(2.0, exp.toDouble()).toFloat()
        val minorStep = majorStep * 0.5f
        val minorPx = minorStep * unitPx
        val minorAlpha = ((minorPx - 28f) / 48f).coerceIn(0f, 1f) * 0.085f
        if (minorAlpha > 0.01f) {
            drawGridLines(minorStep, minNormX, maxNormX, minNormY, maxNormY, unitPx, cx, cy, panOffset, outlineColor.copy(alpha = minorAlpha), 0.75f)
        }
        drawGridLines(majorStep, minNormX, maxNormX, minNormY, maxNormY, unitPx, cx, cy, panOffset, outlineColor.copy(alpha = 0.16f), 1f)

        val originX = cx + panOffset.x; val originY = cy + panOffset.y
        val polarColor = onSurfaceVariant.copy(alpha = 0.13f)
        val polarStroke = Stroke(width = 1f, pathEffect = polarRingDash)
        for (rNorm in floatArrayOf(0.38f, 0.76f, 1.14f)) {
            val rPx = rNorm * unitPx
            if (rPx in 24f..(maxOf(w, h) * 2.5f)) {
                drawCircle(polarColor, rPx, Offset(originX, originY), style = polarStroke)
            }
        }
        val axisColor = onSurfaceVariant.copy(alpha = 0.24f)
        drawLine(axisColor, Offset(originX - 9f, originY), Offset(originX + 9f, originY), strokeWidth = 1.2f)
        drawLine(axisColor, Offset(originX, originY - 9f), Offset(originX, originY + 9f), strokeWidth = 1.2f)

        val contourFade = (1.15f - (scale - 0.9f) * 0.35f).coerceIn(0.18f, 0.75f)
        val contourStroke = Stroke(width = 1.2f, pathEffect = territoryDash)
        for (cluster in clusters) {
            if (cluster.memberUris.size < 3) continue
            val sx = cluster.centerX * unitPx + cx + panOffset.x
            val sy = cluster.centerY * unitPx + cy + panOffset.y
            val rPx = (0.09f + sqrt(cluster.memberUris.size.toFloat()) * 0.022f).coerceIn(0.11f, 0.28f) * unitPx
            if (sx + rPx < -24f || sx - rPx > w + 24f || sy + rPx < -24f || sy - rPx > h + 24f) continue
            drawCircle(clusterAccent(cluster.id).copy(alpha = 0.24f * contourFade), rPx, Offset(sx, sy), style = contourStroke)
        }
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
        if (w <= 0f || h <= 0f) return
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
            val glowR = (focal * 0.24f * invZ * sizeBoost).coerceIn(48f, min(w, h) * 0.52f)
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
                        if (!((ax < -80f && bx < -80f) || (ax > w + 80f && bx > w + 80f) ||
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
