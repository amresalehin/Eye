package com.amresalehin.emregallery.studio.imagetoolbox.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import com.amresalehin.emregallery.studio.imagetoolbox.StitchCollageLayout
import com.amresalehin.emregallery.studio.imagetoolbox.StitchCollageOptions
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Composes multiple bitmaps into vertical/horizontal stitches, 2x2 or 3x3 grids,
 * and 1+2 split collages with rounded corners and background framing.
 */
internal object ImageCollageComposer {

    private const val MAX_STITCH_LENGTH_PX = 12_000

    fun composeStitchOrCollage(
        bitmaps: List<Bitmap>,
        options: StitchCollageOptions
    ): Bitmap? {
        if (bitmaps.isEmpty()) return null
        val spacing = options.spacingPx.coerceIn(0, 96)
        val radius = options.cornerRadiusPx.coerceIn(0, 128).toFloat()
        val maxEdge = options.targetMaxEdgePx.coerceIn(512, 4096)

        return when (options.layout) {
            StitchCollageLayout.VERTICAL_STITCH -> {
                val targetW = min(maxEdge, bitmaps.maxOf { it.width }.coerceAtLeast(1))
                val rawHeights = bitmaps.map { bmp ->
                    ((bmp.height.toFloat() / bmp.width.toFloat()) * targetW).roundToInt().coerceAtLeast(1)
                }
                val spacingTotal = spacing * (bitmaps.size + 1)
                val rawContentH = rawHeights.sum()
                val fitScale = if (rawContentH + spacingTotal > MAX_STITCH_LENGTH_PX) {
                    ((MAX_STITCH_LENGTH_PX - spacingTotal).coerceAtLeast(bitmaps.size)).toFloat() /
                        rawContentH.coerceAtLeast(1).toFloat()
                } else {
                    1f
                }
                val effectiveW = (targetW * fitScale).roundToInt().coerceAtLeast(1)
                val scaledHeights = rawHeights.map { (it * fitScale).roundToInt().coerceAtLeast(1) }
                val totalH = (scaledHeights.sum() + spacingTotal).coerceIn(1, MAX_STITCH_LENGTH_PX)
                val outW = effectiveW + spacing * 2
                val out = Bitmap.createBitmap(outW, totalH, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(out)
                canvas.drawColor(options.backgroundArgb)
                var top = spacing.toFloat()
                bitmaps.forEachIndexed { idx, bmp ->
                    val cellH = scaledHeights[idx].toFloat()
                    drawCenterCropRounded(
                        canvas,
                        bmp,
                        RectF(spacing.toFloat(), top, (spacing + effectiveW).toFloat(), top + cellH),
                        radius
                    )
                    top += cellH + spacing
                }
                out
            }

            StitchCollageLayout.HORIZONTAL_STITCH -> {
                val targetH = min(maxEdge, bitmaps.maxOf { it.height }.coerceAtLeast(1))
                val rawWidths = bitmaps.map { bmp ->
                    ((bmp.width.toFloat() / bmp.height.toFloat()) * targetH).roundToInt().coerceAtLeast(1)
                }
                val spacingTotal = spacing * (bitmaps.size + 1)
                val rawContentW = rawWidths.sum()
                val fitScale = if (rawContentW + spacingTotal > MAX_STITCH_LENGTH_PX) {
                    ((MAX_STITCH_LENGTH_PX - spacingTotal).coerceAtLeast(bitmaps.size)).toFloat() /
                        rawContentW.coerceAtLeast(1).toFloat()
                } else {
                    1f
                }
                val effectiveH = (targetH * fitScale).roundToInt().coerceAtLeast(1)
                val scaledWidths = rawWidths.map { (it * fitScale).roundToInt().coerceAtLeast(1) }
                val totalW = (scaledWidths.sum() + spacingTotal).coerceIn(1, MAX_STITCH_LENGTH_PX)
                val outH = effectiveH + spacing * 2
                val out = Bitmap.createBitmap(totalW, outH, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(out)
                canvas.drawColor(options.backgroundArgb)
                var left = spacing.toFloat()
                bitmaps.forEachIndexed { idx, bmp ->
                    val cellW = scaledWidths[idx].toFloat()
                    drawCenterCropRounded(
                        canvas,
                        bmp,
                        RectF(left, spacing.toFloat(), left + cellW, (spacing + effectiveH).toFloat()),
                        radius
                    )
                    left += cellW + spacing
                }
                out
            }

            StitchCollageLayout.GRID_2X2 -> composeGridCollage(bitmaps.take(4), cols = 2, rows = 2, options = options)
            StitchCollageLayout.GRID_3X3 -> composeGridCollage(bitmaps.take(9), cols = 3, rows = 3, options = options)
            StitchCollageLayout.SPLIT_1_2 -> {
                val size = maxEdge
                val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(out)
                canvas.drawColor(options.backgroundArgb)
                val halfW = (size - spacing * 3) / 2f
                val fullH = (size - spacing * 2).toFloat()
                val halfH = (size - spacing * 3) / 2f
                val leftRect = RectF(spacing.toFloat(), spacing.toFloat(), spacing + halfW, spacing + fullH)
                drawCenterCropRounded(canvas, bitmaps[0], leftRect, radius)
                if (bitmaps.size >= 2) {
                    val topRight = RectF(spacing * 2 + halfW, spacing.toFloat(), size - spacing.toFloat(), spacing + halfH)
                    drawCenterCropRounded(canvas, bitmaps[1], topRight, radius)
                }
                if (bitmaps.size >= 3) {
                    val bottomRight = RectF(spacing * 2 + halfW, spacing * 2 + halfH, size - spacing.toFloat(), size - spacing.toFloat())
                    drawCenterCropRounded(canvas, bitmaps[2], bottomRight, radius)
                }
                out
            }
        }
    }

    private fun composeGridCollage(
        bitmaps: List<Bitmap>,
        cols: Int,
        rows: Int,
        options: StitchCollageOptions
    ): Bitmap {
        val size = options.targetMaxEdgePx.coerceIn(512, 4096)
        val spacing = options.spacingPx.coerceIn(0, 96)
        val radius = options.cornerRadiusPx.coerceIn(0, 128).toFloat()
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(options.backgroundArgb)
        val cellW = (size - spacing * (cols + 1)).toFloat() / cols
        val cellH = (size - spacing * (rows + 1)).toFloat() / rows
        bitmaps.forEachIndexed { idx, bmp ->
            val r = idx / cols
            val c = idx % cols
            if (r < rows) {
                val left = spacing + c * (cellW + spacing)
                val top = spacing + r * (cellH + spacing)
                drawCenterCropRounded(canvas, bmp, RectF(left, top, left + cellW, top + cellH), radius)
            }
        }
        return out
    }

    private fun drawCenterCropRounded(canvas: Canvas, bitmap: Bitmap, dest: RectF, cornerRadius: Float) {
        val soft = ImageBitmapIO.ensureSoftware(bitmap)
        try {
            canvas.save()
            if (cornerRadius > 0f) {
                val clipPath = Path().apply { addRoundRect(dest, cornerRadius, cornerRadius, Path.Direction.CW) }
                canvas.clipPath(clipPath)
            } else {
                canvas.clipRect(dest)
            }
            val scale = max(dest.width() / soft.width.toFloat(), dest.height() / soft.height.toFloat())
            val drawW = soft.width * scale
            val drawH = soft.height * scale
            val left = dest.left + (dest.width() - drawW) * 0.5f
            val top = dest.top + (dest.height() - drawH) * 0.5f
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            canvas.drawBitmap(soft, null, RectF(left, top, left + drawW, top + drawH), paint)
            canvas.restore()
        } finally {
            if (soft !== bitmap) soft.recycle()
        }
    }
}
