package com.amresalehin.emre.ai.ocr

import android.graphics.Bitmap
import android.graphics.Matrix
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Shared page-orientation detection, bitmap rotation, coordinate un-rotation, and oriented
 * quadrilateral helpers used across all OCR engines (PP-OCRv5, ML Kit, Tesseract, VLM OCR).
 *
 * All bounding boxes persisted in [OcrLanguageResult.boxes] MUST remain in the original
 * EXIF-oriented image coordinate space ([0f, 1f]) so live text selection overlays stay aligned
 * even when an engine recognizes a rotated (90°/180°/270°) copy of the image.
 */
object OcrOrientationHelper {

    /**
     * Quality score threshold above which an orientation pass is considered clearly legible
     * and we can stop probing further candidate rotations.
     */
    const val STRONG_ORIENTATION_SCORE = 14.0f

    /**
     * Minimum meaningful improvement over the 0° baseline required before adopting a rotated pass.
     */
    private const val ROTATION_WIN_RATIO = 1.15f
    private const val ROTATION_WIN_ADDITIVE_MARGIN = 0.75f

    /**
     * Normalizes any angle in degrees to one of {0, 90, 180, 270}.
     */
    fun normalizeQuarterTurn(degrees: Int): Int {
        val mod = ((degrees % 360) + 360) % 360
        return when {
            mod in 45..134 -> 90
            mod in 135..224 -> 180
            mod in 225..314 -> 270
            else -> 0
        }
    }

    /**
     * Rotates [source] clockwise by [clockwiseDegrees] (0, 90, 180, or 270).
     * Returns [source] directly when the normalized rotation is 0°.
     */
    fun rotateClockwise(source: Bitmap, clockwiseDegrees: Int): Bitmap {
        val deg = normalizeQuarterTurn(clockwiseDegrees)
        if (deg == 0) return source
        val matrix = Matrix().apply { postRotate(deg.toFloat()) }
        return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
    }

    /**
     * Maps a normalized point [point] from an image that was rotated clockwise by
     * [appliedClockwiseDegrees] back into the original (0°) normalized coordinate space.
     */
    fun unrotatePoint(point: OcrPoint, appliedClockwiseDegrees: Int): OcrPoint {
        val deg = normalizeQuarterTurn(appliedClockwiseDegrees)
        val x = point.x.coerceIn(0f, 1f)
        val y = point.y.coerceIn(0f, 1f)
        return when (deg) {
            90 -> OcrPoint(y.coerceIn(0f, 1f), (1f - x).coerceIn(0f, 1f))
            180 -> OcrPoint((1f - x).coerceIn(0f, 1f), (1f - y).coerceIn(0f, 1f))
            270 -> OcrPoint((1f - y).coerceIn(0f, 1f), x.coerceIn(0f, 1f))
            else -> OcrPoint(x, y)
        }
    }

    /**
     * Maps all polygon vertices of [box] from rotated image space back to original 0° space.
     */
    fun unrotateBox(box: OcrTextBox, appliedClockwiseDegrees: Int): OcrTextBox {
        val deg = normalizeQuarterTurn(appliedClockwiseDegrees)
        if (deg == 0) return box
        return box.copy(points = box.points.map { unrotatePoint(it, deg) })
    }

    /**
     * Maps all bounding boxes inside [results] from rotated image space back to original 0° space.
     * Note: text ordering is preserved in the upright reading order produced by the winning rotation.
     */
    fun unrotateResults(
        results: List<OcrLanguageResult>,
        appliedClockwiseDegrees: Int
    ): List<OcrLanguageResult> {
        val deg = normalizeQuarterTurn(appliedClockwiseDegrees)
        if (deg == 0) return results
        return results.map { res ->
            if (res.boxes.isEmpty()) {
                res
            } else {
                res.copy(boxes = res.boxes.map { unrotateBox(it, deg) })
            }
        }
    }

    /**
     * Computes a composite legibility score for a set of OCR results from a single orientation pass.
     * Rewards script-valid, high-confidence, multi-character words and penalizes noisy symbol soup.
     */
    fun scoreOrientationResults(results: List<OcrLanguageResult>): Float {
        if (results.isEmpty()) return 0f
        var totalScore = 0f
        for (res in results) {
            if (res.status != OcrResultStatus.SUCCESS) continue
            if (res.boxes.isNotEmpty()) {
                for (box in res.boxes) {
                    val trimmed = box.text.trim()
                    if (trimmed.isEmpty()) continue
                    val conf = box.confidence.coerceIn(0.05f, 1f)
                    val scriptScore = OcrMultilingualMerger.scriptQualityScore(trimmed, res.languageCode, conf)
                    val letterDigits = trimmed.count { it.isLetterOrDigit() }
                    val nonSpace = trimmed.count { !it.isWhitespace() }.coerceAtLeast(1)
                    val alnumRatio = letterDigits.toFloat() / nonSpace.toFloat()
                    // Single isolated characters are common false positives on sideways/upside-down text.
                    val lengthFactor = when {
                        letterDigits == 0 -> 0.05f
                        letterDigits == 1 -> 0.25f
                        letterDigits == 2 -> 0.60f
                        else -> min(letterDigits.toFloat(), 40f)
                    }
                    val cleanBonus = if (alnumRatio >= 0.70f) 1.0f else alnumRatio * 0.7f
                    totalScore += scriptScore * lengthFactor * cleanBonus
                }
            } else if (res.text.isNotBlank()) {
                val trimmed = res.text.trim()
                val scriptScore = OcrMultilingualMerger.scriptQualityScore(trimmed, res.languageCode, 0.75f)
                val letterDigits = trimmed.count { it.isLetterOrDigit() }
                val nonSpace = trimmed.count { !it.isWhitespace() }.coerceAtLeast(1)
                val alnumRatio = letterDigits.toFloat() / nonSpace.toFloat()
                val lengthFactor = if (letterDigits <= 1) 0.25f else min(letterDigits.toFloat(), 60f)
                totalScore += scriptScore * lengthFactor * alnumRatio
            }
        }
        return totalScore
    }

    /**
     * Returns true when a 0° OCR pass produced empty, very sparse, or low-confidence/noisy output
     * and therefore warrants probing 90°/270°/180° rotations.
     */
    fun needsOrientationFallback(
        results: List<OcrLanguageResult>,
        likelySideways: Boolean = false
    ): Boolean {
        val score = scoreOrientationResults(results)
        if (score <= 0.01f) return true
        if (likelySideways && score < STRONG_ORIENTATION_SCORE * 1.5f) return true

        val allBoxes = results.filter { it.status == OcrResultStatus.SUCCESS }.flatMap { it.boxes }
        val totalLetters = if (allBoxes.isNotEmpty()) {
            allBoxes.sumOf { box -> box.text.count { it.isLetterOrDigit() } }
        } else {
            results.filter { it.status == OcrResultStatus.SUCCESS }
                .sumOf { res -> res.text.count { it.isLetterOrDigit() } }
        }

        // If we already got a substantial amount of high-quality text, skip extra passes.
        if (totalLetters >= 16 && score >= STRONG_ORIENTATION_SCORE) return false
        if (allBoxes.isNotEmpty()) {
            val avgConf = allBoxes.map { it.confidence.coerceIn(0f, 1f) }.average().toFloat()
            if (totalLetters >= 10 && avgConf >= 0.78f && score >= 8.0f) return false
        }
        return score < STRONG_ORIENTATION_SCORE
    }

    /**
     * Returns true when [candidateScore] is a clear, statistically meaningful improvement over
     * [baselineScore] (0°), preventing spurious rotations on already-upright images.
     */
    fun isBetterOrientation(candidateScore: Float, baselineScore: Float): Boolean {
        if (candidateScore <= 0.1f) return false
        if (baselineScore <= 0.1f) return candidateScore >= 0.5f
        return candidateScore >= baselineScore * ROTATION_WIN_RATIO + ROTATION_WIN_ADDITIVE_MARGIN
    }

    private class EdgeScratch {
        var pixels = IntArray(0)
        var luma = IntArray(0)
        var rowEnergy = FloatArray(0)
        var colEnergy = FloatArray(0)

        fun ensure(w: Int, h: Int) {
            val size = w * h
            if (pixels.size < size) pixels = IntArray(size)
            if (luma.size < size) luma = IntArray(size)
            if (rowEnergy.size < h) rowEnergy = FloatArray(h)
            if (colEnergy.size < w) colEnergy = FloatArray(w)
            rowEnergy.fill(0f, 0, h)
            colEnergy.fill(0f, 0, w)
        }
    }

    private val edgeScratch = ThreadLocal<EdgeScratch>()

    /**
     * Combined ~1-2ms edge-structure probe on a 192px downsample using reusable ThreadLocal buffers.
     * Returns `(likelySideways, hasTextLikeStructure)` so OCR engines can skip wasteful 3x rotated
     * fallback passes and multi-tile passes on genuinely textless photos (portraits, sky, food, blur).
     */
    fun analyzeEdgeStructure(bitmap: Bitmap): Pair<Boolean, Boolean> {
        if (bitmap.width < 24 || bitmap.height < 24) return false to false
        val maxSide = 192
        val scale = min(1f, maxSide.toFloat() / max(bitmap.width, bitmap.height).toFloat())
        val w = (bitmap.width * scale).roundToInt().coerceAtLeast(16)
        val h = (bitmap.height * scale).roundToInt().coerceAtLeast(16)
        val sample = if (w != bitmap.width || h != bitmap.height) {
            Bitmap.createScaledBitmap(bitmap, w, h, true)
        } else {
            bitmap
        }
        return try {
            val scratch = edgeScratch.get() ?: EdgeScratch().also { edgeScratch.set(it) }
            scratch.ensure(w, h)
            val pixels = scratch.pixels
            val luma = scratch.luma
            val rowEnergy = scratch.rowEnergy
            val colEnergy = scratch.colEnergy
            val pixelCount = w * h
            sample.getPixels(pixels, 0, w, 0, 0, w, h)
            for (i in 0 until pixelCount) {
                val p = pixels[i]
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                luma[i] = (r * 77 + g * 150 + b * 29) shr 8
            }
            var strongEdgePixels = 0
            for (y in 1 until h - 1) {
                val rowOff = y * w
                for (x in 1 until w - 1) {
                    val gx = abs(luma[rowOff + x + 1] - luma[rowOff + x - 1])
                    val gy = abs(luma[rowOff + w + x] - luma[rowOff - w + x])
                    val edge = gx + gy
                    if (edge > 28) {
                        rowEnergy[y] += edge.toFloat()
                        colEnergy[x] += edge.toFloat()
                        if (edge > 48) strongEdgePixels++
                    }
                }
            }
            val rowVar = normalizedVariancePrefix(rowEnergy, h)
            val colVar = normalizedVariancePrefix(colEnergy, w)
            val likelySideways = colVar > rowVar * 1.45f && colVar > 0.05f
            val interiorPixels = ((w - 2) * (h - 2)).coerceAtLeast(1)
            val strongEdgeDensity = strongEdgePixels.toFloat() / interiorPixels.toFloat()
            val peakVar = max(rowVar, colVar)
            // Text regions produce sharp high-contrast strokes (>= 1.2% strong edge pixels)
            // with structured row/column line modulation (peakVar >= 0.025).
            val hasTextLike = strongEdgeDensity >= 0.012f && peakVar >= 0.025f
            likelySideways to hasTextLike
        } catch (_: Throwable) {
            false to true
        } finally {
            if (sample !== bitmap && !sample.isRecycled) sample.recycle()
        }
    }

    private fun normalizedVariancePrefix(values: FloatArray, length: Int): Float {
        if (length <= 1) return 0f
        var sum = 0.0
        for (i in 0 until length) sum += values[i]
        val mean = sum / length
        if (mean <= 1e-6) return 0f
        var sq = 0.0
        for (i in 0 until length) {
            val d = values[i] - mean
            sq += d * d
        }
        val variance = sq / length
        return (variance / (mean * mean + 1e-6)).toFloat()
    }

    /**
     * Fast (~1-2ms) edge-gradient heuristic that estimates whether text lines in [bitmap]
     * run predominantly vertically (suggesting the image is rotated 90° or 270°).
     */
    fun isLikelySideways(bitmap: Bitmap): Boolean = analyzeEdgeStructure(bitmap).first

    /**
     * Fast (~1-2ms) check for sharp high-contrast text-like edge structure.
     */
    fun hasTextLikeStructure(bitmap: Bitmap): Boolean = analyzeEdgeStructure(bitmap).second

    /**
     * Returns the candidate non-zero rotations to test, prioritized so the most likely
     * upright rotation is tried first.
     */
    fun prioritizeCandidateRotations(preferSideways: Boolean): List<Int> =
        if (preferSideways) listOf(90, 270, 180) else listOf(180, 90, 270)

    /**
     * Convenience overload that inspects [bitmap] to prioritize sideways vs upside-down candidates.
     */
    fun prioritizeCandidateRotations(bitmap: Bitmap, forcePreferSideways: Boolean = false): List<Int> =
        prioritizeCandidateRotations(forcePreferSideways || isLikelySideways(bitmap))

    /**
     * Lightweight pre-rotation detector for heavy engines like [com.amresalehin.emre.ocr.vlm.VlmOcrEngine].
     * Uses a fast ML Kit Latin probe on a downscaled copy (<= 720px) so a sideways or upside-down
     * document is rotated upright *once* before expensive VLM inference.
     * Always fails open to 0° if ML Kit is unavailable.
     */
    fun detectUprightRotationDegreesForVlm(bitmap: Bitmap): Int {
        if (bitmap.width < 32 || bitmap.height < 32) return 0
        val maxProbeDim = 720
        val longest = max(bitmap.width, bitmap.height)
        val probe = if (longest > maxProbeDim) {
            val scale = maxProbeDim.toFloat() / longest.toFloat()
            val tw = (bitmap.width * scale).roundToInt().coerceAtLeast(32)
            val th = (bitmap.height * scale).roundToInt().coerceAtLeast(32)
            Bitmap.createScaledBitmap(bitmap, tw, th, true)
        } else {
            bitmap
        }
        return try {
            MlKitOcr.detectBestRotationDegrees(probe)
        } catch (_: Throwable) {
            0
        } finally {
            if (probe !== bitmap && !probe.isRecycled) probe.recycle()
        }
    }

    /**
     * Computes an oriented 4-corner quadrilateral (top-left, top-right, bottom-right, bottom-left)
     * in normalized [0f, 1f] coordinates for a connected-component pixel set.
     *
     * When the component is within ~4.5° of horizontal or vertical, returns the exact axis-aligned
     * expanded rectangle. When tilted/skewed, uses PCA principal-axis projection so downstream
     * perspective-warp cropping produces a deskewed horizontal strip.
     */
    fun computeOrientedQuadFromIndices(
        pixelIndices: IntArray,
        count: Int,
        minX: Int,
        maxX: Int,
        minY: Int,
        maxY: Int,
        mapWidth: Int,
        mapHeight: Int,
        unclipRatio: Float
    ): List<OcrPoint>? {
        if (count <= 0 || mapWidth <= 0 || mapHeight <= 0) return null
        val stride = max(1, count / 1024)
        val sampledCount = (count + stride - 1) / stride
        val xs = IntArray(sampledCount)
        val ys = IntArray(sampledCount)
        var outIdx = 0
        var i = 0
        while (i < count && outIdx < sampledCount) {
            val idx = pixelIndices[i]
            val py = idx / mapWidth
            xs[outIdx] = idx - py * mapWidth
            ys[outIdx] = py
            outIdx++
            i += stride
        }
        return computeOrientedQuad(
            xs = xs,
            ys = ys,
            count = outIdx,
            minX = minX,
            maxX = maxX,
            minY = minY,
            maxY = maxY,
            mapWidth = mapWidth,
            mapHeight = mapHeight,
            unclipRatio = unclipRatio
        )
    }

    fun computeOrientedQuad(
        xs: IntArray,
        ys: IntArray,
        count: Int,
        minX: Int,
        maxX: Int,
        minY: Int,
        maxY: Int,
        mapWidth: Int,
        mapHeight: Int,
        unclipRatio: Float
    ): List<OcrPoint>? {
        if (count <= 0 || mapWidth <= 0 || mapHeight <= 0) return null
        val boxW = maxX - minX + 1
        val boxH = maxY - minY + 1

        // Default axis-aligned unclip distance
        val aaArea = (boxW * boxH).toFloat()
        val aaPerimeter = 2f * (boxW + boxH).toFloat()
        val aaDist = aaArea * unclipRatio / max(1f, aaPerimeter)

        if (count < 8) {
            return axisAlignedQuad(minX, maxX, minY, maxY, aaDist, mapWidth, mapHeight)
        }

        var meanX = 0.0
        var meanY = 0.0
        for (i in 0 until count) {
            meanX += xs[i]
            meanY += ys[i]
        }
        meanX /= count
        meanY /= count

        var cxx = 0.0
        var cyy = 0.0
        var cxy = 0.0
        for (i in 0 until count) {
            val dx = xs[i] - meanX
            val dy = ys[i] - meanY
            cxx += dx * dx
            cyy += dy * dy
            cxy += dx * dy
        }

        // Principal axis angle in [-pi/2, pi/2]
        val theta = 0.5 * atan2(2.0 * cxy, cxx - cyy)
        val cosT = cos(theta)
        val sinT = sin(theta)

        // If nearly horizontal or vertical (within ~4.5°), keep the crisp axis-aligned rectangle.
        if (abs(sinT) < 0.08 || abs(cosT) < 0.08) {
            return axisAlignedQuad(minX, maxX, minY, maxY, aaDist, mapWidth, mapHeight)
        }

        var uMin = Double.POSITIVE_INFINITY
        var uMax = Double.NEGATIVE_INFINITY
        var vMin = Double.POSITIVE_INFINITY
        var vMax = Double.NEGATIVE_INFINITY
        for (i in 0 until count) {
            val dx = xs[i] - meanX
            val dy = ys[i] - meanY
            val u = dx * cosT + dy * sinT
            val v = -dx * sinT + dy * cosT
            if (u < uMin) uMin = u
            if (u > uMax) uMax = u
            if (v < vMin) vMin = v
            if (v > vMax) vMax = v
        }

        var ux = cosT
        var uy = sinT
        var vx = -sinT
        var vy = cosT
        var majorMin = uMin
        var majorMax = uMax
        var minorMin = vMin
        var minorMax = vMax

        // Ensure major axis is the longer side (text-line direction).
        if ((minorMax - minorMin) > (majorMax - majorMin)) {
            ux = -sinT
            uy = cosT
            vx = cosT
            vy = sinT
            majorMin = vMin
            majorMax = vMax
            minorMin = uMin
            minorMax = uMax
        }

        // Ensure major axis points left-to-right (ux >= 0) so text strip isn't mirrored.
        if (ux < 0.0) {
            ux = -ux
            uy = -uy
            val tmp = -majorMax
            majorMax = -majorMin
            majorMin = tmp
        }
        // Ensure minor axis points downward relative to major axis (cross product u x v > 0).
        if (ux * vy - uy * vx < 0.0) {
            vx = -vx
            vy = -vy
            val tmp = -minorMax
            minorMax = -minorMin
            minorMin = tmp
        }

        val obbW = (majorMax - majorMin + 1.0).toFloat()
        val obbH = (minorMax - minorMin + 1.0).toFloat()
        // If oriented box isn't actually tighter/elongated, stick to axis-aligned.
        if (obbW < obbH * 1.15f) {
            return axisAlignedQuad(minX, maxX, minY, maxY, aaDist, mapWidth, mapHeight)
        }

        val obbArea = obbW * obbH
        val obbPerimeter = 2f * (obbW + obbH)
        val dist = (obbArea * unclipRatio / max(1f, obbPerimeter)).toDouble()

        val u0 = majorMin - dist
        val u1 = majorMax + 1.0 + dist
        val v0 = minorMin - dist
        val v1 = minorMax + 1.0 + dist

        fun corner(u: Double, v: Double): OcrPoint {
            val px = (meanX + u * ux + v * vx) / mapWidth.toDouble()
            val py = (meanY + u * uy + v * vy) / mapHeight.toDouble()
            return OcrPoint(px.toFloat().coerceIn(0f, 1f), py.toFloat().coerceIn(0f, 1f))
        }

        val tl = corner(u0, v0)
        val tr = corner(u1, v0)
        val br = corner(u1, v1)
        val bl = corner(u0, v1)

        // Verify non-degenerate edges.
        if (hypot((tr.x - tl.x).toDouble(), (tr.y - tl.y).toDouble()) < 1e-4 ||
            hypot((bl.x - tl.x).toDouble(), (bl.y - tl.y).toDouble()) < 1e-4
        ) {
            return axisAlignedQuad(minX, maxX, minY, maxY, aaDist, mapWidth, mapHeight)
        }
        return listOf(tl, tr, br, bl)
    }

    private fun axisAlignedQuad(
        minX: Int,
        maxX: Int,
        minY: Int,
        maxY: Int,
        distance: Float,
        mapWidth: Int,
        mapHeight: Int
    ): List<OcrPoint>? {
        val left = ((minX - distance) / mapWidth.toFloat()).coerceIn(0f, 1f)
        val top = ((minY - distance) / mapHeight.toFloat()).coerceIn(0f, 1f)
        val right = ((maxX + 1 + distance) / mapWidth.toFloat()).coerceIn(0f, 1f)
        val bottom = ((maxY + 1 + distance) / mapHeight.toFloat()).coerceIn(0f, 1f)
        if (right <= left || bottom <= top) return null
        return listOf(
            OcrPoint(left, top),
            OcrPoint(right, top),
            OcrPoint(right, bottom),
            OcrPoint(left, bottom)
        )
    }

    /**
     * Pixel-space crop rectangle for adaptive multi-scale / tiled OCR passes.
     */
    data class TileRect(
        val left: Int,
        val top: Int,
        val width: Int,
        val height: Int
    )

    /**
     * Computes overlapping tiles for high-resolution images or extreme-aspect-ratio screenshots
     * so fine-print text is not crushed below detector/recognizer resolution limits.
     * Returns an empty list when the image is small enough for a single crisp pass.
     */
    fun computeAdaptiveTiles(
        width: Int,
        height: Int,
        minTriggerSide: Int = 1280,
        maxTileSide: Int = 1024,
        overlapRatio: Float = 0.16f,
        maxTiles: Int = Int.MAX_VALUE
    ): List<TileRect> {
        if (width < 32 || height < 32) return emptyList()
        val longSide = max(width, height)
        val shortSide = max(1, min(width, height))
        val extremeAspect = longSide.toFloat() / shortSide.toFloat() >= 2.2f
        if (longSide < minTriggerSide && !extremeAspect) return emptyList()

        val targetTile = if (extremeAspect) {
            min(shortSide, maxTileSide).coerceAtLeast(256)
        } else {
            maxTileSide.coerceAtLeast(256)
        }
        val overlap = (targetTile * overlapRatio.coerceIn(0.05f, 0.35f)).roundToInt()
        val step = (targetTile - overlap).coerceAtLeast(targetTile / 2)

        fun axisStarts(total: Int, tileSize: Int): List<Int> {
            if (total <= tileSize) return listOf(0)
            val starts = ArrayList<Int>()
            var pos = 0
            while (pos + tileSize < total) {
                starts.add(pos)
                pos += step
            }
            starts.add(max(0, total - tileSize))
            return starts.distinct()
        }

        val xs = axisStarts(width, if (extremeAspect && height > width) width else targetTile)
        val ys = axisStarts(height, if (extremeAspect && width > height) height else targetTile)

        val tileW = if (extremeAspect && height > width) width else min(width, targetTile)
        val tileH = if (extremeAspect && width > height) height else min(height, targetTile)

        val tiles = ArrayList<TileRect>(xs.size * ys.size)
        for (y in ys) {
            for (x in xs) {
                tiles.add(
                    TileRect(
                        left = x,
                        top = y,
                        width = min(tileW, width - x),
                        height = min(tileH, height - y)
                    )
                )
            }
        }
        // Honor explicit caller limit if provided; default is uncapped (Int.MAX_VALUE).
        if (maxTiles <= 0 || tiles.size <= maxTiles) return tiles
        return (0 until maxTiles).map { i ->
            val idx = ((i.toFloat() / (maxTiles - 1).coerceAtLeast(1)) * (tiles.size - 1)).roundToInt()
            tiles[idx.coerceIn(0, tiles.lastIndex)]
        }.distinct()
    }

    /**
     * Maps a normalized polygon detected inside [tile] back into full-image [0f, 1f] coordinates.
     */
    fun mapTilePolygonToFull(
        polygon: List<OcrPoint>,
        tile: TileRect,
        fullWidth: Int,
        fullHeight: Int
    ): List<OcrPoint> {
        val fw = fullWidth.coerceAtLeast(1).toFloat()
        val fh = fullHeight.coerceAtLeast(1).toFloat()
        return polygon.map { pt ->
            val x = (tile.left + pt.x.coerceIn(0f, 1f) * tile.width) / fw
            val y = (tile.top + pt.y.coerceIn(0f, 1f) * tile.height) / fh
            OcrPoint(x.coerceIn(0f, 1f), y.coerceIn(0f, 1f))
        }
    }

    /**
     * Deduplicates polygons from overlapping full-image + tiled detection passes via axis-aligned IoU.
     * Keeps the larger/earlier polygon when heavily overlapping to avoid splitting whole headlines.
     */
    fun deduplicatePolygons(
        polygons: List<List<OcrPoint>>,
        iouThreshold: Float = 0.45f
    ): List<List<OcrPoint>> {
        if (polygons.size <= 1) return polygons
        val kept = ArrayList<List<OcrPoint>>(polygons.size)
        for (candidate in polygons) {
            if (candidate.size < 3) continue
            val cMinX = candidate.minOf { it.x }
            val cMaxX = candidate.maxOf { it.x }
            val cMinY = candidate.minOf { it.y }
            val cMaxY = candidate.maxOf { it.y }
            val cArea = max(0f, cMaxX - cMinX) * max(0f, cMaxY - cMinY)
            if (cArea <= 1e-6f) continue

            var duplicate = false
            for (existing in kept) {
                val eMinX = existing.minOf { it.x }
                val eMaxX = existing.maxOf { it.x }
                val eMinY = existing.minOf { it.y }
                val eMaxY = existing.maxOf { it.y }
                val interW = max(0f, min(cMaxX, eMaxX) - max(cMinX, eMinX))
                val interH = max(0f, min(cMaxY, eMaxY) - max(cMinY, eMinY))
                val inter = interW * interH
                if (inter <= 0f) continue
                val eArea = max(0f, eMaxX - eMinX) * max(0f, eMaxY - eMinY)
                val iou = inter / max(1e-6f, cArea + eArea - inter)
                val minContainment = inter / max(1e-6f, min(cArea, eArea))
                if (iou >= iouThreshold || minContainment >= 0.80f) {
                    duplicate = true
                    break
                }
            }
            if (!duplicate) kept.add(candidate)
        }
        return kept
    }

    /**
     * Deduplicates recognized [OcrTextBox] entries produced across overlapping tiles,
     * preferring higher confidence and longer non-empty text.
     */
    fun deduplicateTileBoxes(
        boxes: List<OcrTextBox>,
        iouThreshold: Float = 0.45f
    ): List<OcrTextBox> {
        if (boxes.size <= 1) return boxes
        val sorted = boxes.sortedByDescending { it.confidence * min(it.text.trim().length, 40).coerceAtLeast(1) }
        val kept = ArrayList<OcrTextBox>(sorted.size)
        for (candidate in sorted) {
            if (!candidate.isValid) continue
            val cMinX = candidate.points.minOf { it.x }
            val cMaxX = candidate.points.maxOf { it.x }
            val cMinY = candidate.points.minOf { it.y }
            val cMaxY = candidate.points.maxOf { it.y }
            val cArea = max(0f, cMaxX - cMinX) * max(0f, cMaxY - cMinY)
            if (cArea <= 1e-6f) continue

            var duplicate = false
            for (existing in kept) {
                val eMinX = existing.points.minOf { it.x }
                val eMaxX = existing.points.maxOf { it.x }
                val eMinY = existing.points.minOf { it.y }
                val eMaxY = existing.points.maxOf { it.y }
                val interW = max(0f, min(cMaxX, eMaxX) - max(cMinX, eMinX))
                val interH = max(0f, min(cMaxY, eMaxY) - max(cMinY, eMinY))
                val inter = interW * interH
                if (inter <= 0f) continue
                val eArea = max(0f, eMaxX - eMinX) * max(0f, eMaxY - eMinY)
                val iou = inter / max(1e-6f, cArea + eArea - inter)
                if (iou >= iouThreshold) {
                    duplicate = true
                    break
                }
            }
            if (!duplicate) kept.add(candidate)
        }
        return OcrMultilingualMerger.sortBoxesReadingOrder(kept)
    }

    private fun normalizedVariance(values: FloatArray): Float {
        if (values.isEmpty()) return 0f
        var sum = 0.0
        for (v in values) sum += v
        val mean = sum / values.size
        if (mean <= 1e-3) return 0f
        var varSum = 0.0
        for (v in values) {
            val d = (v - mean) / mean
            varSum += d * d
        }
        return (varSum / values.size).toFloat()
    }
}
