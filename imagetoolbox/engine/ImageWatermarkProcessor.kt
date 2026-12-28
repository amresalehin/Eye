package com.amresalehin.emregallery.studio.imagetoolbox.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import com.amresalehin.emregallery.studio.imagetoolbox.WatermarkAnchor
import com.amresalehin.emregallery.studio.imagetoolbox.WatermarkOptions
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Renders single or tiled text and logo/image watermarks onto bitmaps.
 */
internal object ImageWatermarkProcessor {

    fun applyWatermark(
        source: Bitmap,
        options: WatermarkOptions,
        watermarkBitmap: Bitmap? = null
    ): Bitmap {
        val output = source.copy(Bitmap.Config.ARGB_8888, true)
        if (!options.isActive) return output
        val canvas = Canvas(output)
        val w = output.width.toFloat()
        val h = output.height.toFloat()
        val minDim = min(w, h).coerceAtLeast(1f)
        val alphaInt = (options.opacity.coerceIn(0.05f, 1f) * 255f).roundToInt()

        // 1. Optional Logo / Image Watermark Overlay
        if (watermarkBitmap != null && !watermarkBitmap.isRecycled) {
            val softLogo = ImageBitmapIO.ensureSoftware(watermarkBitmap)
            try {
                val targetMax = (minDim * options.imageScaleRatio.coerceIn(0.06f, 0.65f)).coerceAtLeast(24f)
                val logoScale = targetMax / max(softLogo.width, softLogo.height).coerceAtLeast(1).toFloat()
                val logoW = (softLogo.width * logoScale).coerceAtLeast(8f)
                val logoH = (softLogo.height * logoScale).coerceAtLeast(8f)
                val opacityF = options.opacity.coerceIn(0.05f, 1f)
                if (options.tiled) {
                    val stepX = (logoW * 2.2f).coerceAtLeast(minDim * 0.28f)
                    val stepY = (logoH * 2.2f).coerceAtLeast(minDim * 0.24f)
                    var y = -h * 0.2f
                    var rowIdx = 0
                    while (y < h * 1.2f) {
                        var x = -w * 0.2f + if (rowIdx % 2 == 1) stepX * 0.5f else 0f
                        while (x < w * 1.2f) {
                            compositeBitmapOnto(output, softLogo, x, y, logoW, logoH, options.rotationDegrees, opacityF)
                            x += stepX
                        }
                        y += stepY
                        rowIdx++
                    }
                } else {
                    val margin = minDim * 0.045f
                    val (cx, cy) = anchorCenter(options.anchor, w, h, logoW, logoH, margin)
                    compositeBitmapOnto(output, softLogo, cx, cy, logoW, logoH, options.rotationDegrees, opacityF)
                }
            } finally {
                if (softLogo !== watermarkBitmap) softLogo.recycle()
            }
        }

        if (options.text.isBlank()) return output
        val textSizePx = (minDim * options.fontSizeRatio.coerceIn(0.015f, 0.18f)).coerceAtLeast(14f)

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (options.darkInk) Color.BLACK else Color.WHITE
            alpha = alphaInt
            textSize = textSizePx
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            val shadowAlpha = ((if (options.darkInk) 0x55 else 0x88) * options.opacity.coerceIn(0.05f, 1f))
                .roundToInt()
                .coerceIn(0, 255)
            val shadowColor = (shadowAlpha shl 24) or (if (options.darkInk) 0x00FFFFFF else 0x000000)
            setShadowLayer(textSizePx * 0.12f, 0f, textSizePx * 0.05f, shadowColor)
        }

        val bounds = Rect()
        textPaint.getTextBounds(options.text, 0, options.text.length, bounds)
        val textW = textPaint.measureText(options.text)
        val textH = bounds.height().toFloat().coerceAtLeast(textSizePx * 0.8f)
        val padH = textSizePx * 0.55f
        val padV = textSizePx * 0.32f

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (options.darkInk) Color.WHITE else Color.BLACK
            alpha = (alphaInt * 0.52f).roundToInt()
        }

        if (options.tiled) {
            val stepX = (textW + padH * 4f).coerceAtLeast(minDim * 0.28f)
            val stepY = (textH + padV * 6f).coerceAtLeast(minDim * 0.22f)
            var y = -h * 0.25f
            var rowIdx = 0
            while (y < h * 1.25f) {
                var x = -w * 0.25f + if (rowIdx % 2 == 1) stepX * 0.5f else 0f
                while (x < w * 1.25f) {
                    canvas.save()
                    canvas.rotate(options.rotationDegrees, x, y)
                    canvas.drawText(options.text, x - textW * 0.5f, y + textH * 0.35f, textPaint)
                    canvas.restore()
                    x += stepX
                }
                y += stepY
                rowIdx++
            }
            return output
        }

        val margin = minDim * 0.045f
        val boxW = textW + padH * 2f
        val boxH = textH + padV * 2f
        val (cx, cy) = anchorCenter(options.anchor, w, h, boxW, boxH, margin)

        canvas.save()
        canvas.rotate(options.rotationDegrees, cx, cy)
        if (options.withPillBackdrop) {
            val pill = RectF(cx - boxW * 0.5f, cy - boxH * 0.5f, cx + boxW * 0.5f, cy + boxH * 0.5f)
            canvas.drawRoundRect(pill, boxH * 0.5f, boxH * 0.5f, bgPaint)
        }
        canvas.drawText(options.text, cx - textW * 0.5f, cy + textH * 0.36f, textPaint)
        canvas.restore()
        return output
    }

    private fun anchorCenter(
        anchor: WatermarkAnchor,
        canvasW: Float,
        canvasH: Float,
        boxW: Float,
        boxH: Float,
        margin: Float
    ): Pair<Float, Float> {
        val cx = when (anchor) {
            WatermarkAnchor.TOP_LEFT, WatermarkAnchor.CENTER_LEFT, WatermarkAnchor.BOTTOM_LEFT -> margin + boxW * 0.5f
            WatermarkAnchor.TOP_CENTER, WatermarkAnchor.CENTER, WatermarkAnchor.BOTTOM_CENTER -> canvasW * 0.5f
            WatermarkAnchor.TOP_RIGHT, WatermarkAnchor.CENTER_RIGHT, WatermarkAnchor.BOTTOM_RIGHT -> canvasW - margin - boxW * 0.5f
        }
        val cy = when (anchor) {
            WatermarkAnchor.TOP_LEFT, WatermarkAnchor.TOP_CENTER, WatermarkAnchor.TOP_RIGHT -> margin + boxH * 0.5f
            WatermarkAnchor.CENTER_LEFT, WatermarkAnchor.CENTER, WatermarkAnchor.CENTER_RIGHT -> canvasH * 0.5f
            WatermarkAnchor.BOTTOM_LEFT, WatermarkAnchor.BOTTOM_CENTER, WatermarkAnchor.BOTTOM_RIGHT -> canvasH - margin - boxH * 0.5f
        }
        return cx to cy
    }

    private fun compositeBitmapOnto(
        dest: Bitmap,
        src: Bitmap,
        cx: Float,
        cy: Float,
        drawW: Float,
        drawH: Float,
        rotationDegrees: Float,
        opacity: Float
    ) {
        val dstW = dest.width
        val dstH = dest.height
        val srcW = src.width
        val srcH = src.height
        if (dstW <= 0 || dstH <= 0 || srcW <= 0 || srcH <= 0 || drawW < 1f || drawH < 1f) return

        val rad = Math.toRadians(rotationDegrees.toDouble())
        val cosA = cos(rad).toFloat()
        val sinA = sin(rad).toFloat()
        val halfW = drawW * 0.5f
        val halfH = drawH * 0.5f
        val boundW = abs(halfW * cosA) + abs(halfH * sinA)
        val boundH = abs(halfW * sinA) + abs(halfH * cosA)

        val l = (cx - boundW).toInt().coerceIn(0, dstW - 1)
        val t = (cy - boundH).toInt().coerceIn(0, dstH - 1)
        val r = (cx + boundW + 1f).toInt().coerceIn(l + 1, dstW)
        val b = (cy + boundH + 1f).toInt().coerceIn(t + 1, dstH)
        val rw = r - l
        val rh = b - t

        val dstPixels = IntArray(rw * rh)
        dest.getPixels(dstPixels, 0, rw, l, t, rw, rh)
        val srcPixels = IntArray(srcW * srcH)
        src.getPixels(srcPixels, 0, srcW, 0, 0, srcW, srcH)

        val scaleX = srcW.toFloat() / drawW
        val scaleY = srcH.toFloat() / drawH

        for (yy in 0 until rh) {
            val dy = (t + yy + 0.5f) - cy
            val rowOff = yy * rw
            for (xx in 0 until rw) {
                val dx = (l + xx + 0.5f) - cx
                val localX = dx * cosA + dy * sinA + halfW
                val localY = -dx * sinA + dy * cosA + halfH
                if (localX < 0f || localX >= drawW || localY < 0f || localY >= drawH) continue
                val sx = (localX * scaleX).toInt().coerceIn(0, srcW - 1)
                val sy = (localY * scaleY).toInt().coerceIn(0, srcH - 1)
                val sc = srcPixels[sy * srcW + sx]
                val sa = (((sc ushr 24) and 0xFF) * opacity).roundToInt().coerceIn(0, 255)
                if (sa == 0) continue
                val idx = rowOff + xx
                if (sa == 255) {
                    dstPixels[idx] = (0xFF shl 24) or (sc and 0x00FFFFFF)
                } else {
                    val dc = dstPixels[idx]
                    val inv = 255 - sa
                    val outR = (((sc ushr 16) and 0xFF) * sa + ((dc ushr 16) and 0xFF) * inv + 127) / 255
                    val outG = (((sc ushr 8) and 0xFF) * sa + ((dc ushr 8) and 0xFF) * inv + 127) / 255
                    val outB = ((sc and 0xFF) * sa + (dc and 0xFF) * inv + 127) / 255
                    val outA = max((dc ushr 24) and 0xFF, sa)
                    dstPixels[idx] = (outA shl 24) or (outR shl 16) or (outG shl 8) or outB
                }
            }
        }
        dest.setPixels(dstPixels, 0, rw, l, t, rw, rh)
    }
}
