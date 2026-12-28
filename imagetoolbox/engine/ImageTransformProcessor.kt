package com.amresalehin.emregallery.studio.imagetoolbox.engine

import android.graphics.Bitmap
import android.graphics.Matrix
import com.amresalehin.emregallery.studio.imagetoolbox.CropShape
import com.amresalehin.emregallery.studio.imagetoolbox.GridSplitOptions
import com.amresalehin.emregallery.studio.imagetoolbox.TransformState
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Pure geometric bitmap transforms: auto-trimming solid borders, crop-shape alpha masks,
 * crop/rotate/straighten/flip transforms, and grid slicing.
 */
internal object ImageTransformProcessor {

    fun autoTrimSolidBorders(source: Bitmap, tolerance: Int = 18): Bitmap {
        val soft = ImageBitmapIO.ensureSoftware(source)
        try {
            val w = soft.width
            val h = soft.height
            if (w <= 4 || h <= 4) return soft.copy(Bitmap.Config.ARGB_8888, false)
            val pixels = IntArray(w * h)
            soft.getPixels(pixels, 0, w, 0, 0, w, h)

            val bg = pixels[0]
            val bgA = (bg ushr 24) and 0xFF
            val bgR = (bg ushr 16) and 0xFF
            val bgG = (bg ushr 8) and 0xFF
            val bgB = bg and 0xFF

            fun isBg(c: Int): Boolean {
                val a = (c ushr 24) and 0xFF
                if (bgA < 16 && a < 16) return true
                return abs(a - bgA) <= tolerance &&
                    abs(((c ushr 16) and 0xFF) - bgR) <= tolerance &&
                    abs(((c ushr 8) and 0xFF) - bgG) <= tolerance &&
                    abs((c and 0xFF) - bgB) <= tolerance
            }

            var top = 0
            while (top < h) {
                var rowHasContent = false
                val rowOff = top * w
                for (x in 0 until w) {
                    if (!isBg(pixels[rowOff + x])) { rowHasContent = true; break }
                }
                if (rowHasContent) break
                top++
            }
            if (top >= h) return soft.copy(Bitmap.Config.ARGB_8888, false)

            var bottom = h - 1
            while (bottom > top) {
                var rowHasContent = false
                val rowOff = bottom * w
                for (x in 0 until w) {
                    if (!isBg(pixels[rowOff + x])) { rowHasContent = true; break }
                }
                if (rowHasContent) break
                bottom--
            }

            var left = 0
            while (left < w) {
                var colHasContent = false
                for (y in top..bottom) {
                    if (!isBg(pixels[y * w + left])) { colHasContent = true; break }
                }
                if (colHasContent) break
                left++
            }

            var right = w - 1
            while (right > left) {
                var colHasContent = false
                for (y in top..bottom) {
                    if (!isBg(pixels[y * w + right])) { colHasContent = true; break }
                }
                if (colHasContent) break
                right--
            }

            val trimW = (right - left + 1).coerceAtLeast(1)
            val trimH = (bottom - top + 1).coerceAtLeast(1)
            if (left == 0 && top == 0 && trimW == w && trimH == h) {
                return soft.copy(Bitmap.Config.ARGB_8888, false)
            }
            return Bitmap.createBitmap(soft, left, top, trimW, trimH)
        } finally {
            if (soft !== source) soft.recycle()
        }
    }

    fun applyCropShapeMask(
        source: Bitmap,
        shape: CropShape,
        cornerRadiusFraction: Float = 0.14f
    ): Bitmap {
        if (shape == CropShape.RECTANGLE) {
            return source.copy(Bitmap.Config.ARGB_8888, false)
        }
        val soft = ImageBitmapIO.ensureSoftware(source)
        try {
            val w = soft.width
            val h = soft.height
            val pixels = IntArray(w * h)
            soft.getPixels(pixels, 0, w, 0, 0, w, h)
            val cx = w * 0.5f
            val cy = h * 0.5f
            val rx = (w * 0.5f).coerceAtLeast(1f)
            val ry = (h * 0.5f).coerceAtLeast(1f)
            val minR = min(rx, ry)
            val cornerR = (min(w, h) * cornerRadiusFraction.coerceIn(0.02f, 0.5f)).coerceAtMost(minR)

            for (y in 0 until h) {
                val py = y + 0.5f - cy
                val rowOff = y * w
                for (x in 0 until w) {
                    val px = x + 0.5f - cx
                    val cov = when (shape) {
                        CropShape.RECTANGLE -> 1f
                        CropShape.CIRCLE -> {
                            val nx = px / rx
                            val ny = py / ry
                            val d = sqrt(nx * nx + ny * ny)
                            ((1f - d) * minR + 0.5f).coerceIn(0f, 1f)
                        }
                        CropShape.ROUNDED -> {
                            val qx = abs(px) - (rx - cornerR)
                            val qy = abs(py) - (ry - cornerR)
                            val ox = max(qx, 0f)
                            val oy = max(qy, 0f)
                            val sdf = sqrt(ox * ox + oy * oy) + min(max(qx, qy), 0f) - cornerR
                            (0.5f - sdf).coerceIn(0f, 1f)
                        }
                        CropShape.SQUIRCLE -> {
                            val nx = abs(px / rx)
                            val ny = abs(py / ry)
                            val nx2 = nx * nx
                            val ny2 = ny * ny
                            val d = (nx2 * nx2 + ny2 * ny2).toDouble().pow(0.25).toFloat()
                            ((1f - d) * minR + 0.5f).coerceIn(0f, 1f)
                        }
                    }
                    val idx = rowOff + x
                    if (cov <= 0f) {
                        pixels[idx] = 0
                    } else if (cov < 1f) {
                        val c = pixels[idx]
                        val a = (((c ushr 24) and 0xFF) * cov).roundToInt().coerceIn(0, 255)
                        pixels[idx] = (a shl 24) or (c and 0x00FFFFFF)
                    }
                }
            }
            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            out.setHasAlpha(true)
            out.setPixels(pixels, 0, w, 0, 0, w, h)
            return out
        } finally {
            if (soft !== source) soft.recycle()
        }
    }

    fun applyTransform(source: Bitmap, transform: TransformState): Bitmap {
        if (transform.isIdentity) {
            return source.copy(Bitmap.Config.ARGB_8888, false)
        }
        val base = if (transform.autoTrimBorders) autoTrimSolidBorders(source) else source
        val crop = transform.cropRect.clamped()
        val cropLeft = (crop.left * base.width).roundToInt().coerceIn(0, base.width - 1)
        val cropTop = (crop.top * base.height).roundToInt().coerceIn(0, base.height - 1)
        val cropRight = (crop.right * base.width).roundToInt().coerceIn(cropLeft + 1, base.width)
        val cropBottom = (crop.bottom * base.height).roundToInt().coerceIn(cropTop + 1, base.height)

        val cropped = if (crop.isFull) {
            base
        } else {
            Bitmap.createBitmap(
                base,
                cropLeft,
                cropTop,
                (cropRight - cropLeft).coerceAtLeast(1),
                (cropBottom - cropTop).coerceAtLeast(1)
            ).also {
                if (base !== source) base.recycle()
            }
        }

        val totalRotation = ((transform.rotationDegrees % 360) + 360) % 360
        val hasAngle = totalRotation != 0 || abs(transform.straightenDegrees) >= 0.05f
        val hasFlip = transform.flipHorizontal || transform.flipVertical

        val rotatedOrFlipped = if (!hasAngle && !hasFlip) {
            if (cropped === source) source.copy(Bitmap.Config.ARGB_8888, false) else cropped
        } else {
            val matrix = Matrix().apply {
                if (hasAngle) {
                    postRotate(totalRotation.toFloat() + transform.straightenDegrees)
                }
                if (hasFlip) {
                    postScale(
                        if (transform.flipHorizontal) -1f else 1f,
                        if (transform.flipVertical) -1f else 1f
                    )
                }
            }
            Bitmap.createBitmap(
                cropped,
                0,
                0,
                cropped.width,
                cropped.height,
                matrix,
                true
            ).also {
                if (cropped !== source) cropped.recycle()
            }
        }

        return if (transform.cropShape != CropShape.RECTANGLE) {
            applyCropShapeMask(rotatedOrFlipped, transform.cropShape, transform.shapeCornerRadiusFraction).also {
                if (rotatedOrFlipped !== source) rotatedOrFlipped.recycle()
            }
        } else {
            rotatedOrFlipped
        }
    }

    fun splitImageGrid(source: Bitmap, options: GridSplitOptions): List<Bitmap> {
        val soft = ImageBitmapIO.ensureSoftware(source)
        val rows = options.rows.coerceIn(1, 6)
        val cols = options.cols.coerceIn(1, 6)
        val tiles = ArrayList<Bitmap>(rows * cols)
        try {
            val w = soft.width
            val h = soft.height
            for (r in 0 until rows) {
                val top = (r * h) / rows
                val bottom = ((r + 1) * h) / rows
                val tileH = (bottom - top).coerceAtLeast(1)
                for (c in 0 until cols) {
                    val left = (c * w) / cols
                    val right = ((c + 1) * w) / cols
                    val tileW = (right - left).coerceAtLeast(1)
                    tiles += Bitmap.createBitmap(soft, left, top, tileW, tileH)
                }
            }
            return tiles
        } finally {
            if (soft !== source) soft.recycle()
        }
    }
}
