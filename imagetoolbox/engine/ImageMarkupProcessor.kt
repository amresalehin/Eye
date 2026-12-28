package com.amresalehin.emregallery.studio.imagetoolbox.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import com.amresalehin.emregallery.studio.imagetoolbox.MarkupStroke
import com.amresalehin.emregallery.studio.imagetoolbox.MarkupToolType
import com.amresalehin.emregallery.studio.imagetoolbox.NormalizedPoint
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Renders vector markup strokes (pen, highlighter, line, arrow, rectangle, oval) and
 * pixel-level privacy/eraser brushes onto a bitmap copy.
 */
internal object ImageMarkupProcessor {

    fun applyMarkupStrokes(source: Bitmap, strokes: List<MarkupStroke>): Bitmap {
        val softSource = ImageBitmapIO.ensureSoftware(source)
        val output = softSource.copy(Bitmap.Config.ARGB_8888, true)
        if (strokes.isEmpty()) {
            if (softSource !== source) softSource.recycle()
            return output
        }

        var originalPixels: IntArray? = null
        val canvas = Canvas(output)
        val w = output.width.toFloat()
        val h = output.height.toFloat()
        val minDim = min(w, h).coerceAtLeast(1f)

        for (stroke in strokes) {
            if (stroke.points.isEmpty()) continue
            val strokePx = (stroke.widthFraction * minDim).coerceAtLeast(2f)

            when (stroke.tool) {
                MarkupToolType.PIXELATE_BRUSH -> {
                    val radius = (strokePx * 1.8f).roundToInt().coerceAtLeast(8)
                    val block = (radius / 2).coerceIn(6, 28)
                    val step = (radius * 0.5f).coerceAtLeast(4f)
                    forEachBrushStamp(stroke.points, w, h, step) { cx, cy ->
                        pixelateRegion(output, cx - radius, cy - radius, cx + radius, cy + radius, block)
                    }
                    continue
                }

                MarkupToolType.BLUR_BRUSH -> {
                    val radius = (strokePx * 1.8f).roundToInt().coerceAtLeast(8)
                    val blurRad = (radius / 3).coerceIn(3, 14)
                    val step = (radius * 0.5f).coerceAtLeast(4f)
                    forEachBrushStamp(stroke.points, w, h, step) { cx, cy ->
                        blurRegion(output, cx - radius, cy - radius, cx + radius, cy + radius, blurRad)
                    }
                    continue
                }

                MarkupToolType.ERASER -> {
                    if (originalPixels == null) {
                        originalPixels = IntArray(softSource.width * softSource.height).also {
                            softSource.getPixels(it, 0, softSource.width, 0, 0, softSource.width, softSource.height)
                        }
                    }
                    val radius = (strokePx * 1.6f).roundToInt().coerceAtLeast(6)
                    val step = (radius * 0.4f).coerceAtLeast(3f)
                    val orig = originalPixels!!
                    forEachBrushStamp(stroke.points, w, h, step) { cx, cy ->
                        eraseCircleFromSource(output, orig, cx, cy, radius)
                    }
                    continue
                }

                else -> Unit
            }

            val colorAlpha = ((stroke.colorArgb ushr 24) and 0xFF) / 255f
            val toolAlpha = if (stroke.tool == MarkupToolType.HIGHLIGHTER) 0.42f else stroke.alpha.coerceIn(0f, 1f)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = stroke.colorArgb
                alpha = (colorAlpha * toolAlpha * 255f).roundToInt().coerceIn(0, 255)
                style = Paint.Style.STROKE
                strokeWidth = if (stroke.tool == MarkupToolType.HIGHLIGHTER) strokePx * 2.2f else strokePx
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }

            when (stroke.tool) {
                MarkupToolType.PEN, MarkupToolType.HIGHLIGHTER -> {
                    val path = Path()
                    val first = stroke.points.first()
                    path.moveTo(first.x * w, first.y * h)
                    if (stroke.points.size == 1) {
                        canvas.drawPoint(first.x * w, first.y * h, paint)
                    } else {
                        for (i in 1 until stroke.points.size) {
                            val pt = stroke.points[i]
                            path.lineTo(pt.x * w, pt.y * h)
                        }
                        canvas.drawPath(path, paint)
                    }
                }
                MarkupToolType.LINE -> {
                    if (stroke.points.size < 2) continue
                    val start = stroke.points.first()
                    val end = stroke.points.last()
                    canvas.drawLine(start.x * w, start.y * h, end.x * w, end.y * h, paint)
                }
                MarkupToolType.ARROW -> {
                    if (stroke.points.size < 2) continue
                    val start = stroke.points.first()
                    val end = stroke.points.last()
                    val sx = start.x * w
                    val sy = start.y * h
                    val ex = end.x * w
                    val ey = end.y * h
                    val len = hypot((ex - sx).toDouble(), (ey - sy).toDouble()).toFloat()
                    if (len < 1f) continue
                    canvas.drawLine(sx, sy, ex, ey, paint)
                    val angle = atan2((ey - sy).toDouble(), (ex - sx).toDouble())
                    val headLen = min(len * 0.45f, (strokePx * 3.8f).coerceAtLeast(16f))
                    val spread = Math.toRadians(28.0)
                    val x1 = (ex - headLen * cos(angle - spread)).toFloat()
                    val y1 = (ey - headLen * sin(angle - spread)).toFloat()
                    val x2 = (ex - headLen * cos(angle + spread)).toFloat()
                    val y2 = (ey - headLen * sin(angle + spread)).toFloat()
                    canvas.drawLine(ex, ey, x1, y1, paint)
                    canvas.drawLine(ex, ey, x2, y2, paint)
                }
                MarkupToolType.RECTANGLE -> {
                    if (stroke.points.size < 2) continue
                    val start = stroke.points.first()
                    val end = stroke.points.last()
                    val rect = RectF(
                        min(start.x, end.x) * w,
                        min(start.y, end.y) * h,
                        max(start.x, end.x) * w,
                        max(start.y, end.y) * h
                    )
                    canvas.drawRect(rect, paint)
                }
                MarkupToolType.OVAL -> {
                    if (stroke.points.size < 2) continue
                    val start = stroke.points.first()
                    val end = stroke.points.last()
                    val rect = RectF(
                        min(start.x, end.x) * w,
                        min(start.y, end.y) * h,
                        max(start.x, end.x) * w,
                        max(start.y, end.y) * h
                    )
                    canvas.drawOval(rect, paint)
                }
                MarkupToolType.PIXELATE_BRUSH,
                MarkupToolType.BLUR_BRUSH,
                MarkupToolType.ERASER -> Unit
            }
        }
        if (softSource !== source) softSource.recycle()
        return output
    }

    private inline fun forEachBrushStamp(
        points: List<NormalizedPoint>,
        w: Float,
        h: Float,
        step: Float,
        action: (cx: Int, cy: Int) -> Unit
    ) {
        if (points.size == 1) {
            action((points[0].x * w).roundToInt(), (points[0].y * h).roundToInt())
            return
        }
        for (i in 0 until points.lastIndex) {
            val x0 = points[i].x * w
            val y0 = points[i].y * h
            val x1 = points[i + 1].x * w
            val y1 = points[i + 1].y * h
            val dist = hypot((x1 - x0).toDouble(), (y1 - y0).toDouble()).toFloat()
            val steps = max(1, (dist / step).roundToInt())
            for (s in 0..steps) {
                val t = s.toFloat() / steps.toFloat()
                action((x0 + (x1 - x0) * t).roundToInt(), (y0 + (y1 - y0) * t).roundToInt())
            }
        }
    }

    private fun blurRegion(
        bitmap: Bitmap,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        radius: Int
    ) {
        val l = left.coerceIn(0, bitmap.width - 1)
        val t = top.coerceIn(0, bitmap.height - 1)
        val r = right.coerceIn(l + 1, bitmap.width)
        val b = bottom.coerceIn(t + 1, bitmap.height)
        val rw = r - l
        val rh = b - t
        val sub = Bitmap.createBitmap(bitmap, l, t, rw, rh)
        try {
            ImageFilterProcessor.applyFastBoxBlurInPlace(sub, radius.coerceIn(1, 16))
            val pixels = IntArray(rw * rh)
            sub.getPixels(pixels, 0, rw, 0, 0, rw, rh)
            bitmap.setPixels(pixels, 0, rw, l, t, rw, rh)
        } finally {
            sub.recycle()
        }
    }

    private fun eraseCircleFromSource(
        target: Bitmap,
        sourcePixels: IntArray,
        cx: Int,
        cy: Int,
        radius: Int
    ) {
        val w = target.width
        val h = target.height
        val l = (cx - radius).coerceIn(0, w - 1)
        val t = (cy - radius).coerceIn(0, h - 1)
        val r = (cx + radius).coerceIn(l + 1, w)
        val b = (cy + radius).coerceIn(t + 1, h)
        val rw = r - l
        val rh = b - t
        val pixels = IntArray(rw * rh)
        target.getPixels(pixels, 0, rw, l, t, rw, rh)
        val rSq = radius * radius
        for (yy in 0 until rh) {
            val dy = (t + yy) - cy
            val dySq = dy * dy
            val rowTarget = yy * rw
            val rowSrc = (t + yy) * w + l
            for (xx in 0 until rw) {
                val dx = (l + xx) - cx
                if (dx * dx + dySq <= rSq) {
                    pixels[rowTarget + xx] = sourcePixels[rowSrc + xx]
                }
            }
        }
        target.setPixels(pixels, 0, rw, l, t, rw, rh)
    }

    private fun pixelateRegion(
        bitmap: Bitmap,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        blockSize: Int
    ) {
        val l = left.coerceIn(0, bitmap.width - 1)
        val t = top.coerceIn(0, bitmap.height - 1)
        val r = right.coerceIn(l + 1, bitmap.width)
        val b = bottom.coerceIn(t + 1, bitmap.height)
        val rw = r - l
        val rh = b - t
        val pixels = IntArray(rw * rh)
        bitmap.getPixels(pixels, 0, rw, l, t, rw, rh)
        var by = 0
        while (by < rh) {
            var bx = 0
            while (bx < rw) {
                val maxY = min(by + blockSize, rh)
                val maxX = min(bx + blockSize, rw)
                var sumA = 0L
                var sumR = 0L
                var sumG = 0L
                var sumB = 0L
                var count = 0
                for (yy in by until maxY) {
                    val row = yy * rw
                    for (xx in bx until maxX) {
                        val c = pixels[row + xx]
                        sumA += (c ushr 24) and 0xFF
                        sumR += (c ushr 16) and 0xFF
                        sumG += (c ushr 8) and 0xFF
                        sumB += c and 0xFF
                        count++
                    }
                }
                val avgColor = if (count > 0) {
                    ((sumA / count).toInt() shl 24) or
                        ((sumR / count).toInt() shl 16) or
                        ((sumG / count).toInt() shl 8) or
                        (sumB / count).toInt()
                } else {
                    0
                }
                for (yy in by until maxY) {
                    val row = yy * rw
                    for (xx in bx until maxX) {
                        pixels[row + xx] = avgColor
                    }
                }
                bx += blockSize
            }
            by += blockSize
        }
        bitmap.setPixels(pixels, 0, rw, l, t, rw, rh)
    }
}
