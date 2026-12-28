package com.amresalehin.emregallery.studio.imagetoolbox.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import com.amresalehin.emregallery.studio.imagetoolbox.ImageAdjustments
import com.amresalehin.emregallery.studio.imagetoolbox.ImageFilterPreset
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Color-matrix adjustments, film presets, tone curves, convolution filters, blur,
 * pixelation, film grain, and vignette rendering.
 */
internal object ImageFilterProcessor {

    fun buildColorMatrix(adjustments: ImageAdjustments): ColorMatrix {
        val matrix = ColorMatrix()

        val presetMatrix = buildPresetColorMatrix(adjustments.preset)
        if (presetMatrix != null) {
            matrix.postConcat(presetMatrix)
        }

        if (abs(adjustments.saturation - 1f) >= 0.005f) {
            val satMatrix = ColorMatrix().apply {
                setSaturation(adjustments.saturation.coerceIn(0f, 2.5f))
            }
            matrix.postConcat(satMatrix)
        }

        val exposureScale = 2.0.pow(adjustments.exposure.coerceIn(-2f, 2f).toDouble()).toFloat()
        val warmth = adjustments.warmth.coerceIn(-1f, 1f)
        val tint = adjustments.tint.coerceIn(-1f, 1f)
        val rExp = (exposureScale * (1f + warmth * 0.18f + tint * 0.06f)).coerceAtLeast(0f)
        val gExp = (exposureScale * (1f + warmth * 0.03f - tint * 0.14f)).coerceAtLeast(0f)
        val bExp = (exposureScale * (1f - warmth * 0.18f + tint * 0.08f)).coerceAtLeast(0f)
        if (abs(rExp - 1f) >= 0.001f || abs(gExp - 1f) >= 0.001f || abs(bExp - 1f) >= 0.001f) {
            matrix.postConcat(
                ColorMatrix(
                    floatArrayOf(
                        rExp, 0f, 0f, 0f, 0f,
                        0f, gExp, 0f, 0f, 0f,
                        0f, 0f, bExp, 0f, 0f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
            )
        }

        val contrast = adjustments.contrast.coerceIn(0.2f, 2.4f)
        val brightnessOffset = adjustments.brightness.coerceIn(-1f, 1f) * 128f
        if (abs(contrast - 1f) >= 0.001f || abs(brightnessOffset) >= 0.01f) {
            val contrastTranslate = 128f * (1f - contrast) + brightnessOffset
            matrix.postConcat(
                ColorMatrix(
                    floatArrayOf(
                        contrast, 0f, 0f, 0f, contrastTranslate,
                        0f, contrast, 0f, 0f, contrastTranslate,
                        0f, 0f, contrast, 0f, contrastTranslate,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
            )
        }
        return matrix
    }

    fun applyAdjustmentsAndFilter(
        source: Bitmap,
        adjustments: ImageAdjustments
    ): Bitmap {
        val softSource = ImageBitmapIO.ensureSoftware(source)
        try {
            if (adjustments.isIdentity) {
                return softSource.copy(Bitmap.Config.ARGB_8888, false)
            }

            val w = softSource.width
            val h = softSource.height
            val output = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(output)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                colorFilter = ColorMatrixColorFilter(buildColorMatrix(adjustments))
            }
            canvas.drawBitmap(softSource, 0f, 0f, paint)
            return finishAdjustmentsInPlace(output, adjustments)
        } finally {
            if (softSource !== source) softSource.recycle()
        }
    }

    internal fun applyFastBoxBlurInPlace(bitmap: Bitmap, radius: Int) {
        val w = bitmap.width
        val h = bitmap.height
        val r = radius.coerceIn(1, 24)
        val pixels = IntArray(w * h)
        val temp = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)

        val window = r * 2 + 1
        repeat(2) {
            for (y in 0 until h) {
                val row = y * w
                var sr = 0
                var sg = 0
                var sb = 0
                for (dx in -r..r) {
                    val c = pixels[row + dx.coerceIn(0, w - 1)]
                    sr += (c ushr 16) and 0xFF
                    sg += (c ushr 8) and 0xFF
                    sb += c and 0xFF
                }
                for (x in 0 until w) {
                    val a = pixels[row + x] ushr 24
                    temp[row + x] = (a shl 24) or ((sr / window) shl 16) or ((sg / window) shl 8) or (sb / window)
                    val outC = pixels[row + (x - r).coerceIn(0, w - 1)]
                    val inC = pixels[row + (x + r + 1).coerceIn(0, w - 1)]
                    sr += ((inC ushr 16) and 0xFF) - ((outC ushr 16) and 0xFF)
                    sg += ((inC ushr 8) and 0xFF) - ((outC ushr 8) and 0xFF)
                    sb += (inC and 0xFF) - (outC and 0xFF)
                }
            }
            for (x in 0 until w) {
                var sr = 0
                var sg = 0
                var sb = 0
                for (dy in -r..r) {
                    val c = temp[dy.coerceIn(0, h - 1) * w + x]
                    sr += (c ushr 16) and 0xFF
                    sg += (c ushr 8) and 0xFF
                    sb += c and 0xFF
                }
                for (y in 0 until h) {
                    val a = temp[y * w + x] ushr 24
                    pixels[y * w + x] = (a shl 24) or ((sr / window) shl 16) or ((sg / window) shl 8) or (sb / window)
                    val outC = temp[(y - r).coerceIn(0, h - 1) * w + x]
                    val inC = temp[(y + r + 1).coerceIn(0, h - 1) * w + x]
                    sr += ((inC ushr 16) and 0xFF) - ((outC ushr 16) and 0xFF)
                    sg += ((inC ushr 8) and 0xFF) - ((outC ushr 8) and 0xFF)
                    sb += (inC and 0xFF) - (outC and 0xFF)
                }
            }
        }
        bitmap.setPixels(pixels, 0, w, 0, 0, w, h)
    }

    private fun buildPresetColorMatrix(preset: ImageFilterPreset): ColorMatrix? {
        return when (preset) {
            ImageFilterPreset.NONE,
            ImageFilterPreset.PIXELATE,
            ImageFilterPreset.VIGNETTE,
            ImageFilterPreset.SHARPEN,
            ImageFilterPreset.SOLARIZE,
            ImageFilterPreset.POSTERIZE,
            ImageFilterPreset.EMBOSS,
            ImageFilterPreset.EDGE_DETECT -> null

            ImageFilterPreset.MONOCHROME -> ColorMatrix().apply { setSaturation(0f) }

            ImageFilterPreset.NOIR -> ColorMatrix().apply {
                setSaturation(0f)
                postConcat(
                    ColorMatrix(
                        floatArrayOf(
                            1.35f, 0f, 0f, 0f, -42f,
                            0f, 1.35f, 0f, 0f, -42f,
                            0f, 0f, 1.35f, 0f, -42f,
                            0f, 0f, 0f, 1f, 0f
                        )
                    )
                )
            }

            ImageFilterPreset.SILVER -> ColorMatrix().apply {
                setSaturation(0f)
                postConcat(
                    ColorMatrix(
                        floatArrayOf(
                            1.14f, 0f, 0f, 0f, 6f,
                            0f, 1.14f, 0f, 0f, 8f,
                            0f, 0f, 1.18f, 0f, 12f,
                            0f, 0f, 0f, 1f, 0f
                        )
                    )
                )
            }

            ImageFilterPreset.SEPIA -> ColorMatrix(
                floatArrayOf(
                    0.393f, 0.769f, 0.189f, 0f, 0f,
                    0.349f, 0.686f, 0.168f, 0f, 0f,
                    0.272f, 0.534f, 0.131f, 0f, 0f,
                    0f, 0f, 0f, 1f, 0f
                )
            )

            ImageFilterPreset.WARM -> ColorMatrix(
                floatArrayOf(
                    1.12f, 0f, 0f, 0f, 8f,
                    0f, 1.03f, 0f, 0f, 2f,
                    0f, 0f, 0.88f, 0f, -6f,
                    0f, 0f, 0f, 1f, 0f
                )
            )

            ImageFilterPreset.COOL -> ColorMatrix(
                floatArrayOf(
                    0.88f, 0f, 0f, 0f, -6f,
                    0f, 1.01f, 0f, 0f, 0f,
                    0f, 0f, 1.16f, 0f, 10f,
                    0f, 0f, 0f, 1f, 0f
                )
            )

            ImageFilterPreset.FADE -> ColorMatrix(
                floatArrayOf(
                    0.84f, 0f, 0f, 0f, 24f,
                    0f, 0.84f, 0f, 0f, 24f,
                    0f, 0f, 0.84f, 0f, 28f,
                    0f, 0f, 0f, 1f, 0f
                )
            )

            ImageFilterPreset.VIVID -> ColorMatrix().apply {
                setSaturation(1.42f)
                postConcat(
                    ColorMatrix(
                        floatArrayOf(
                            1.08f, 0f, 0f, 0f, -8f,
                            0f, 1.08f, 0f, 0f, -8f,
                            0f, 0f, 1.08f, 0f, -8f,
                            0f, 0f, 0f, 1f, 0f
                        )
                    )
                )
            }

            ImageFilterPreset.MATTE -> ColorMatrix().apply {
                setSaturation(0.85f)
                postConcat(
                    ColorMatrix(
                        floatArrayOf(
                            0.90f, 0f, 0f, 0f, 18f,
                            0f, 0.90f, 0f, 0f, 16f,
                            0f, 0f, 0.88f, 0f, 14f,
                            0f, 0f, 0f, 1f, 0f
                        )
                    )
                )
            }

            ImageFilterPreset.KODAK_GOLD -> ColorMatrix(
                floatArrayOf(
                    1.15f, 0.04f, 0f, 0f, 6f,
                    0.02f, 1.06f, 0f, 0f, 4f,
                    0f, 0f, 0.86f, 0f, 8f,
                    0f, 0f, 0f, 1f, 0f
                )
            )

            ImageFilterPreset.PORTRA -> ColorMatrix(
                floatArrayOf(
                    1.06f, 0.02f, 0f, 0f, 8f,
                    0f, 1.02f, 0.01f, 0f, 6f,
                    0f, 0.02f, 0.96f, 0f, 10f,
                    0f, 0f, 0f, 1f, 0f
                )
            )

            ImageFilterPreset.CINESTILL -> ColorMatrix(
                floatArrayOf(
                    1.08f, 0f, 0.04f, 0f, -4f,
                    0f, 0.98f, 0.04f, 0f, 2f,
                    0.02f, 0.06f, 1.16f, 0f, 10f,
                    0f, 0f, 0f, 1f, 0f
                )
            )

            ImageFilterPreset.POLAROID -> ColorMatrix(
                floatArrayOf(
                    1.18f, -0.05f, -0.05f, 0f, 10f,
                    -0.02f, 1.05f, -0.02f, 0f, 8f,
                    -0.04f, -0.04f, 0.92f, 0f, 16f,
                    0f, 0f, 0f, 1f, 0f
                )
            )

            ImageFilterPreset.HIGH_CONTRAST -> ColorMatrix(
                floatArrayOf(
                    1.32f, 0f, 0f, 0f, -40f,
                    0f, 1.32f, 0f, 0f, -40f,
                    0f, 0f, 1.32f, 0f, -40f,
                    0f, 0f, 0f, 1f, 0f
                )
            )

            ImageFilterPreset.LOW_KEY -> ColorMatrix(
                floatArrayOf(
                    1.18f, 0f, 0f, 0f, -52f,
                    0f, 1.18f, 0f, 0f, -52f,
                    0f, 0f, 1.18f, 0f, -52f,
                    0f, 0f, 0f, 1f, 0f
                )
            )

            ImageFilterPreset.INVERT -> ColorMatrix(
                floatArrayOf(
                    -1f, 0f, 0f, 0f, 255f,
                    0f, -1f, 0f, 0f, 255f,
                    0f, 0f, -1f, 0f, 255f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
        }
    }

    private fun finishAdjustmentsInPlace(
        output: Bitmap,
        adjustments: ImageAdjustments
    ): Bitmap {
        val w = output.width
        val h = output.height

        if (abs(adjustments.highlights) >= 0.005f || abs(adjustments.shadows) >= 0.005f || adjustments.fade >= 0.005f) {
            applyToneCurveInPlace(output, adjustments.highlights, adjustments.shadows, adjustments.fade)
        }

        when (adjustments.preset) {
            ImageFilterPreset.SOLARIZE -> applySolarizeInPlace(output)
            ImageFilterPreset.POSTERIZE -> applyPosterizeInPlace(output, levels = 5)
            ImageFilterPreset.EMBOSS -> applyConvolution3x3InPlace(
                output,
                floatArrayOf(-2f, -1f, 0f, -1f, 1f, 1f, 0f, 1f, 2f),
                bias = 0f
            )
            ImageFilterPreset.EDGE_DETECT -> applyEdgeSketchInPlace(output)
            else -> Unit
        }

        val effectivePixelate = max(
            adjustments.pixelateSize,
            if (adjustments.preset == ImageFilterPreset.PIXELATE) max(8, min(w, h) / 48) else 0
        )
        if (effectivePixelate > 1) {
            applyPixelateInPlace(output, effectivePixelate)
        }

        if (adjustments.blurRadius > 0) {
            applyFastBoxBlurInPlace(output, adjustments.blurRadius.coerceIn(1, 24))
        }

        val effectiveSharpen = max(
            adjustments.sharpen,
            if (adjustments.preset == ImageFilterPreset.SHARPEN) 0.55f else 0f
        )
        if (effectiveSharpen >= 0.05f) {
            val k = effectiveSharpen.coerceIn(0f, 1f) * 1.4f
            applyConvolution3x3InPlace(
                output,
                floatArrayOf(
                    0f, -k * 0.25f, 0f,
                    -k * 0.25f, 1f + k, -k * 0.25f,
                    0f, -k * 0.25f, 0f
                ),
                bias = 0f
            )
        }

        if (adjustments.grain >= 0.02f) {
            applyFilmGrainInPlace(output, adjustments.grain.coerceIn(0f, 1f))
        }

        val effectiveVignette = max(
            adjustments.vignette,
            if (adjustments.preset == ImageFilterPreset.VIGNETTE) 0.65f else 0f
        )
        if (effectiveVignette >= 0.01f) {
            drawVignette(Canvas(output), w, h, effectiveVignette.coerceIn(0f, 1f))
        }

        return output
    }

    private fun drawVignette(canvas: Canvas, w: Int, h: Int, strength: Float) {
        val radius = hypot(w.toDouble(), h.toDouble()).toFloat() * 0.58f
        val gradient = RadialGradient(
            w * 0.5f,
            h * 0.5f,
            radius.coerceAtLeast(1f),
            intArrayOf(
                Color.TRANSPARENT,
                Color.argb((strength * 60f).roundToInt().coerceIn(0, 255), 0, 0, 0),
                Color.argb((strength * 215f).roundToInt().coerceIn(0, 255), 0, 0, 0)
            ),
            floatArrayOf(0.38f, 0.72f, 1f),
            Shader.TileMode.CLAMP
        )
        val vignettePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = gradient }
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), vignettePaint)
    }

    private fun applyToneCurveInPlace(
        bitmap: Bitmap,
        highlights: Float,
        shadows: Float,
        fade: Float
    ) {
        val hi = highlights.coerceIn(-1f, 1f)
        val sh = shadows.coerceIn(-1f, 1f)
        val fd = fade.coerceIn(0f, 1f)
        val lut = IntArray(256)
        val blackLift = fd * 46f
        for (i in 0..255) {
            val t = i / 255f
            val shadowDelta = sh * 0.42f * (1f - t) * (1f - t) * t * 4f
            val highlightDelta = hi * 0.42f * t * t * (1f - t) * 4f
            val curved = ((t + shadowDelta + highlightDelta).coerceIn(0f, 1f)) * (255f - blackLift) + blackLift
            lut[i] = curved.roundToInt().coerceIn(0, 255)
        }
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        for (i in pixels.indices) {
            val c = pixels[i]
            val a = c ushr 24
            val r = lut[(c ushr 16) and 0xFF]
            val g = lut[(c ushr 8) and 0xFF]
            val b = lut[c and 0xFF]
            pixels[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
        }
        bitmap.setPixels(pixels, 0, w, 0, 0, w, h)
    }

    private fun applySolarizeInPlace(bitmap: Bitmap) {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        for (i in pixels.indices) {
            val c = pixels[i]
            val a = c ushr 24
            var r = (c ushr 16) and 0xFF
            var g = (c ushr 8) and 0xFF
            var b = c and 0xFF
            if (r > 128) r = 255 - r
            if (g > 128) g = 255 - g
            if (b > 128) b = 255 - b
            pixels[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
        }
        bitmap.setPixels(pixels, 0, w, 0, 0, w, h)
    }

    private fun applyPosterizeInPlace(bitmap: Bitmap, levels: Int) {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val step = 255f / (levels.coerceAtLeast(2) - 1)
        for (i in pixels.indices) {
            val c = pixels[i]
            val a = c ushr 24
            val r = (((c ushr 16) and 0xFF) / step).roundToInt() * step
            val g = (((c ushr 8) and 0xFF) / step).roundToInt() * step
            val b = ((c and 0xFF) / step).roundToInt() * step
            pixels[i] = (a shl 24) or
                (r.roundToInt().coerceIn(0, 255) shl 16) or
                (g.roundToInt().coerceIn(0, 255) shl 8) or
                b.roundToInt().coerceIn(0, 255)
        }
        bitmap.setPixels(pixels, 0, w, 0, 0, w, h)
    }

    private fun applyEdgeSketchInPlace(bitmap: Bitmap) {
        val w = bitmap.width
        val h = bitmap.height
        val src = IntArray(w * h)
        val dst = IntArray(w * h)
        bitmap.getPixels(src, 0, w, 0, 0, w, h)
        val lum = IntArray(w * h)
        for (i in src.indices) {
            val c = src[i]
            lum[i] = (((c ushr 16) and 0xFF) * 77 + ((c ushr 8) and 0xFF) * 150 + (c and 0xFF) * 29) ushr 8
        }
        for (y in 0 until h) {
            val ym = (y - 1).coerceAtLeast(0)
            val yp = (y + 1).coerceAtMost(h - 1)
            for (x in 0 until w) {
                val xm = (x - 1).coerceAtLeast(0)
                val xp = (x + 1).coerceAtMost(w - 1)
                val gx = -lum[ym * w + xm] + lum[ym * w + xp] -
                    2 * lum[y * w + xm] + 2 * lum[y * w + xp] -
                    lum[yp * w + xm] + lum[yp * w + xp]
                val gy = -lum[ym * w + xm] - 2 * lum[ym * w + x] - lum[ym * w + xp] +
                    lum[yp * w + xm] + 2 * lum[yp * w + x] + lum[yp * w + xp]
                val mag = (abs(gx) + abs(gy)).coerceIn(0, 255)
                val ink = 255 - mag
                val a = src[y * w + x] ushr 24
                dst[y * w + x] = (a shl 24) or (ink shl 16) or (ink shl 8) or ink
            }
        }
        bitmap.setPixels(dst, 0, w, 0, 0, w, h)
    }

    private fun applyConvolution3x3InPlace(bitmap: Bitmap, kernel: FloatArray, bias: Float) {
        val w = bitmap.width
        val h = bitmap.height
        val src = IntArray(w * h)
        val dst = IntArray(w * h)
        bitmap.getPixels(src, 0, w, 0, 0, w, h)
        for (y in 0 until h) {
            val y0 = (y - 1).coerceAtLeast(0)
            val y2 = (y + 1).coerceAtMost(h - 1)
            for (x in 0 until w) {
                val x0 = (x - 1).coerceAtLeast(0)
                val x2 = (x + 1).coerceAtMost(w - 1)
                var rr = bias
                var gg = bias
                var bb = bias
                val row0 = y0 * w
                val row1 = y * w
                val row2 = y2 * w
                val c0 = src[row0 + x0]; val c1 = src[row0 + x]; val c2 = src[row0 + x2]
                val c3 = src[row1 + x0]; val c4 = src[row1 + x]; val c5 = src[row1 + x2]
                val c6 = src[row2 + x0]; val c7 = src[row2 + x]; val c8 = src[row2 + x2]
                val k0 = kernel[0]; val k1 = kernel[1]; val k2 = kernel[2]
                val k3 = kernel[3]; val k4 = kernel[4]; val k5 = kernel[5]
                val k6 = kernel[6]; val k7 = kernel[7]; val k8 = kernel[8]
                rr += ((c0 ushr 16) and 0xFF) * k0 + ((c1 ushr 16) and 0xFF) * k1 + ((c2 ushr 16) and 0xFF) * k2 +
                    ((c3 ushr 16) and 0xFF) * k3 + ((c4 ushr 16) and 0xFF) * k4 + ((c5 ushr 16) and 0xFF) * k5 +
                    ((c6 ushr 16) and 0xFF) * k6 + ((c7 ushr 16) and 0xFF) * k7 + ((c8 ushr 16) and 0xFF) * k8
                gg += ((c0 ushr 8) and 0xFF) * k0 + ((c1 ushr 8) and 0xFF) * k1 + ((c2 ushr 8) and 0xFF) * k2 +
                    ((c3 ushr 8) and 0xFF) * k3 + ((c4 ushr 8) and 0xFF) * k4 + ((c5 ushr 8) and 0xFF) * k5 +
                    ((c6 ushr 8) and 0xFF) * k6 + ((c7 ushr 8) and 0xFF) * k7 + ((c8 ushr 8) and 0xFF) * k8
                bb += (c0 and 0xFF) * k0 + (c1 and 0xFF) * k1 + (c2 and 0xFF) * k2 +
                    (c3 and 0xFF) * k3 + (c4 and 0xFF) * k4 + (c5 and 0xFF) * k5 +
                    (c6 and 0xFF) * k6 + (c7 and 0xFF) * k7 + (c8 and 0xFF) * k8
                val a = src[y * w + x] ushr 24
                dst[y * w + x] = (a shl 24) or
                    (rr.roundToInt().coerceIn(0, 255) shl 16) or
                    (gg.roundToInt().coerceIn(0, 255) shl 8) or
                    bb.roundToInt().coerceIn(0, 255)
            }
        }
        bitmap.setPixels(dst, 0, w, 0, 0, w, h)
    }

    private fun applyPixelateInPlace(bitmap: Bitmap, blockSize: Int) {
        val w = bitmap.width
        val h = bitmap.height
        val size = blockSize.coerceIn(2, min(w, h).coerceAtLeast(2))
        val smallW = (w / size).coerceAtLeast(1)
        val smallH = (h / size).coerceAtLeast(1)
        val down = Bitmap.createScaledBitmap(bitmap, smallW, smallH, false)
        val canvas = Canvas(bitmap)
        val paint = Paint().apply { isFilterBitmap = false }
        canvas.drawBitmap(down, null, Rect(0, 0, w, h), paint)
        down.recycle()
    }

    private fun applyFilmGrainInPlace(bitmap: Bitmap, intensity: Float) {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val amp = (intensity * 54f).roundToInt().coerceAtLeast(1)
        var seed = 0x517CC1B7
        for (i in pixels.indices) {
            seed = seed * 1664525 + 1013904223
            val delta = (((seed ushr 16) and 0xFF) - 128) * amp / 128
            val c = pixels[i]
            val a = c ushr 24
            val r = (((c ushr 16) and 0xFF) + delta).coerceIn(0, 255)
            val g = (((c ushr 8) and 0xFF) + delta).coerceIn(0, 255)
            val b = ((c and 0xFF) + delta).coerceIn(0, 255)
            pixels[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
        }
        bitmap.setPixels(pixels, 0, w, 0, 0, w, h)
    }
}
