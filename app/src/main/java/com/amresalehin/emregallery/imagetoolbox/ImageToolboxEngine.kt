package com.amresalehin.emregallery.imagetoolbox

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import androidx.exifinterface.media.ExifInterface
import com.amresalehin.emregallery.data.MediaItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure Android-native image processing & MediaStore persistence engine for Emre Gallery's
 * bundled Image Toolbox suite.
 *
 * Uses zero third-party native dependencies so APK size, 16 KB page alignment, R8 shrinking,
 * and AGP 9.1.1 / Kotlin 2.2.10 compatibility stay untouched.
 */
object ImageToolboxEngine {

    private const val TOOLBOX_RELATIVE_PICTURES_DIR = "Pictures/EmreGallery/ImageToolbox"
    private const val TOOLBOX_RELATIVE_DOCUMENTS_DIR = "Documents/EmreGallery"

    private val PRESERVED_EXIF_TAGS = listOf(
        ExifInterface.TAG_DATETIME,
        ExifInterface.TAG_DATETIME_ORIGINAL,
        ExifInterface.TAG_DATETIME_DIGITIZED,
        ExifInterface.TAG_MAKE,
        ExifInterface.TAG_MODEL,
        ExifInterface.TAG_APERTURE_VALUE,
        ExifInterface.TAG_EXPOSURE_TIME,
        ExifInterface.TAG_F_NUMBER,
        ExifInterface.TAG_FOCAL_LENGTH,
        ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
        ExifInterface.TAG_GPS_LATITUDE,
        ExifInterface.TAG_GPS_LATITUDE_REF,
        ExifInterface.TAG_GPS_LONGITUDE,
        ExifInterface.TAG_GPS_LONGITUDE_REF,
        ExifInterface.TAG_GPS_ALTITUDE,
        ExifInterface.TAG_GPS_ALTITUDE_REF,
        ExifInterface.TAG_ARTIST,
        ExifInterface.TAG_COPYRIGHT,
        ExifInterface.TAG_USER_COMMENT,
        ExifInterface.TAG_IMAGE_DESCRIPTION
    )

    // -------------------------------------------------------------------------
    // Safe EXIF-aware Bitmap decoding
    // -------------------------------------------------------------------------

    suspend fun decodeBitmap(
        context: Context,
        uriString: String,
        maxEdgePx: Int = 1440
    ): Bitmap? = withContext(Dispatchers.IO) {
        val uri = Uri.parse(uriString)
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        openUriStream(context, uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, boundsOpts)
        }
        val rawW = boundsOpts.outWidth
        val rawH = boundsOpts.outHeight
        if (rawW <= 0 || rawH <= 0) return@withContext null

        var sampleSize = 1
        if (maxEdgePx > 0) {
            val longest = max(rawW, rawH)
            while ((longest / (sampleSize * 2)) >= maxEdgePx) {
                sampleSize *= 2
            }
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inMutable = false
        }
        val decoded = openUriStream(context, uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOpts)
        } ?: return@withContext null

        val orientation = readExifOrientation(context, uri)
        val oriented = applyExifOrientation(decoded, orientation)
        if (oriented !== decoded) decoded.recycle()

        if (maxEdgePx > 0 && max(oriented.width, oriented.height) > maxEdgePx) {
            val scale = maxEdgePx.toFloat() / max(oriented.width, oriented.height).toFloat()
            val targetW = (oriented.width * scale).roundToInt().coerceAtLeast(1)
            val targetH = (oriented.height * scale).roundToInt().coerceAtLeast(1)
            val scaled = Bitmap.createScaledBitmap(oriented, targetW, targetH, true)
            if (scaled !== oriented) oriented.recycle()
            scaled
        } else {
            oriented
        }
    }

    private fun openUriStream(context: Context, uri: Uri): InputStream? {
        return runCatching {
            if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
                File(uri.path!!).inputStream()
            } else {
                context.contentResolver.openInputStream(uri)
            }
        }.getOrNull()
    }

    private fun readExifOrientation(context: Context, uri: Uri): Int {
        return runCatching {
            openUriStream(context, uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    }

    private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    // -------------------------------------------------------------------------
    // Geometry & Resize Calculations (Pure & Unit-Tested)
    // -------------------------------------------------------------------------

    fun computeTargetDimensions(
        sourceWidth: Int,
        sourceHeight: Int,
        options: ResizeConvertOptions
    ): Pair<Int, Int> {
        val safeW = sourceWidth.coerceAtLeast(1)
        val safeH = sourceHeight.coerceAtLeast(1)
        return when (options.mode) {
            ResizeMode.KEEP_SIZE, ResizeMode.TARGET_SIZE_KB -> safeW to safeH
            ResizeMode.PERCENTAGE -> {
                val factor = options.scalePercent.coerceIn(5, 400) / 100f
                (safeW * factor).roundToInt().coerceAtLeast(1) to
                    (safeH * factor).roundToInt().coerceAtLeast(1)
            }
            ResizeMode.DIMENSIONS -> {
                val reqW = options.widthPx.coerceIn(1, 16384)
                val reqH = options.heightPx.coerceIn(1, 16384)
                if (!options.lockAspectRatio) {
                    reqW to reqH
                } else {
                    val scale = min(reqW.toFloat() / safeW.toFloat(), reqH.toFloat() / safeH.toFloat())
                    (safeW * scale).roundToInt().coerceAtLeast(1) to
                        (safeH * scale).roundToInt().coerceAtLeast(1)
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // Full Studio Pipeline
    // -------------------------------------------------------------------------

    fun renderStudioSnapshot(
        source: Bitmap,
        snapshot: StudioEditSnapshot
    ): Bitmap {
        var current = source
        var ownsCurrent = false

        if (!snapshot.transform.isIdentity) {
            val next = applyTransform(current, snapshot.transform)
            if (ownsCurrent && next !== current) current.recycle()
            current = next
            ownsCurrent = true
        }

        if (!snapshot.adjustments.isIdentity) {
            val next = applyAdjustmentsAndFilter(current, snapshot.adjustments)
            if (ownsCurrent && next !== current) current.recycle()
            current = next
            ownsCurrent = true
        }

        if (snapshot.strokes.isNotEmpty()) {
            val next = applyMarkupStrokes(current, snapshot.strokes)
            if (ownsCurrent && next !== current) current.recycle()
            current = next
            ownsCurrent = true
        }

        if (snapshot.watermark.isActive) {
            val next = applyWatermark(current, snapshot.watermark)
            if (ownsCurrent && next !== current) current.recycle()
            current = next
            ownsCurrent = true
        }

        return if (ownsCurrent) current else current.copy(Bitmap.Config.ARGB_8888, false)
    }

    // -------------------------------------------------------------------------
    // Crop, Rotate, Straighten & Flip
    // -------------------------------------------------------------------------

    fun applyTransform(source: Bitmap, transform: TransformState): Bitmap {
        if (transform.isIdentity) {
            return source.copy(Bitmap.Config.ARGB_8888, false)
        }
        val crop = transform.cropRect.clamped()
        val cropLeft = (crop.left * source.width).roundToInt().coerceIn(0, source.width - 1)
        val cropTop = (crop.top * source.height).roundToInt().coerceIn(0, source.height - 1)
        val cropRight = (crop.right * source.width).roundToInt().coerceIn(cropLeft + 1, source.width)
        val cropBottom = (crop.bottom * source.height).roundToInt().coerceIn(cropTop + 1, source.height)

        val cropped = if (crop.isFull) {
            source
        } else {
            Bitmap.createBitmap(
                source,
                cropLeft,
                cropTop,
                (cropRight - cropLeft).coerceAtLeast(1),
                (cropBottom - cropTop).coerceAtLeast(1)
            )
        }

        val totalRotation = ((transform.rotationDegrees % 360) + 360) % 360
        val hasAngle = totalRotation != 0 || abs(transform.straightenDegrees) >= 0.05f
        val hasFlip = transform.flipHorizontal || transform.flipVertical

        if (!hasAngle && !hasFlip) {
            return if (cropped === source) source.copy(Bitmap.Config.ARGB_8888, false) else cropped
        }

        val matrix = Matrix().apply {
            if (hasFlip) {
                postScale(
                    if (transform.flipHorizontal) -1f else 1f,
                    if (transform.flipVertical) -1f else 1f
                )
            }
            if (hasAngle) {
                postRotate(totalRotation.toFloat() + transform.straightenDegrees)
            }
        }
        val transformed = Bitmap.createBitmap(
            cropped,
            0,
            0,
            cropped.width,
            cropped.height,
            matrix,
            true
        )
        if (cropped !== source) cropped.recycle()
        return transformed
    }

    // -------------------------------------------------------------------------
    // Filters & Color Adjustments
    // -------------------------------------------------------------------------

    fun buildColorMatrix(adjustments: ImageAdjustments): ColorMatrix {
        val matrix = ColorMatrix()

        // 1. Filter preset base matrix
        val presetMatrix = buildPresetColorMatrix(adjustments.preset)
        if (presetMatrix != null) {
            matrix.postConcat(presetMatrix)
        }

        // 2. Saturation
        if (abs(adjustments.saturation - 1f) >= 0.005f) {
            val satMatrix = ColorMatrix().apply {
                setSaturation(adjustments.saturation.coerceIn(0f, 2.5f))
            }
            matrix.postConcat(satMatrix)
        }

        // 3. Exposure (EV stop multiplier), Contrast, Brightness, Warmth & Tint
        val exposureScale = 2.0.pow(adjustments.exposure.coerceIn(-2f, 2f).toDouble()).toFloat()
        val contrast = adjustments.contrast.coerceIn(0.2f, 2.4f)
        val brightnessOffset = adjustments.brightness.coerceIn(-1f, 1f) * 128f
        val warmth = adjustments.warmth.coerceIn(-1f, 1f)
        val tint = adjustments.tint.coerceIn(-1f, 1f)

        val rScale = (contrast * exposureScale * (1f + warmth * 0.18f + tint * 0.06f)).coerceAtLeast(0f)
        val gScale = (contrast * exposureScale * (1f + warmth * 0.03f - tint * 0.14f)).coerceAtLeast(0f)
        val bScale = (contrast * exposureScale * (1f - warmth * 0.18f + tint * 0.08f)).coerceAtLeast(0f)

        val contrastTranslate = 128f * (1f - contrast)
        val adjustMatrix = ColorMatrix(
            floatArrayOf(
                rScale, 0f, 0f, 0f, contrastTranslate + brightnessOffset,
                0f, gScale, 0f, 0f, contrastTranslate + brightnessOffset,
                0f, 0f, bScale, 0f, contrastTranslate + brightnessOffset,
                0f, 0f, 0f, 1f, 0f
            )
        )
        matrix.postConcat(adjustMatrix)
        return matrix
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

    fun applyAdjustmentsAndFilter(
        source: Bitmap,
        adjustments: ImageAdjustments
    ): Bitmap {
        if (adjustments.isIdentity) {
            return source.copy(Bitmap.Config.ARGB_8888, false)
        }

        val w = source.width
        val h = source.height
        val output = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(buildColorMatrix(adjustments))
        }
        canvas.drawBitmap(source, 0f, 0f, paint)

        // Pixel-level preset passes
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
            drawVignette(canvas, w, h, effectiveVignette.coerceIn(0f, 1f))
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
                val idxs = intArrayOf(
                    y0 * w + x0, y0 * w + x, y0 * w + x2,
                    y * w + x0, y * w + x, y * w + x2,
                    y2 * w + x0, y2 * w + x, y2 * w + x2
                )
                for (k in 0 until 9) {
                    val c = src[idxs[k]]
                    val weight = kernel[k]
                    rr += ((c ushr 16) and 0xFF) * weight
                    gg += ((c ushr 8) and 0xFF) * weight
                    bb += (c and 0xFF) * weight
                }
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

    private fun applyFastBoxBlurInPlace(bitmap: Bitmap, radius: Int) {
        val w = bitmap.width
        val h = bitmap.height
        val r = radius.coerceIn(1, 24)
        val pixels = IntArray(w * h)
        val temp = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)

        val window = r * 2 + 1
        // Two separable passes (horizontal + vertical) for smooth Gaussian-like blur
        repeat(2) {
            // Horizontal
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
            // Vertical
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

    // -------------------------------------------------------------------------
    // Draw & Markup (including Privacy Pixelate Brush)
    // -------------------------------------------------------------------------

    fun applyMarkupStrokes(source: Bitmap, strokes: List<MarkupStroke>): Bitmap {
        val output = source.copy(Bitmap.Config.ARGB_8888, true)
        if (strokes.isEmpty()) return output
        val canvas = Canvas(output)
        val w = output.width.toFloat()
        val h = output.height.toFloat()
        val minDim = min(w, h).coerceAtLeast(1f)

        for (stroke in strokes) {
            if (stroke.points.isEmpty()) continue
            val strokePx = (stroke.widthFraction * minDim).coerceAtLeast(2f)

            if (stroke.tool == MarkupToolType.PIXELATE_BRUSH) {
                val radius = (strokePx * 1.8f).roundToInt().coerceAtLeast(8)
                val block = (radius / 2).coerceIn(6, 28)
                for (pt in stroke.points) {
                    val cx = (pt.x * w).roundToInt()
                    val cy = (pt.y * h).roundToInt()
                    pixelateRegion(output, cx - radius, cy - radius, cx + radius, cy + radius, block)
                }
                continue
            }

            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = stroke.colorArgb
                alpha = ((if (stroke.tool == MarkupToolType.HIGHLIGHTER) 0.42f else stroke.alpha) * 255f)
                    .roundToInt()
                    .coerceIn(0, 255)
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
                    val start = stroke.points.first()
                    val end = stroke.points.last()
                    canvas.drawLine(start.x * w, start.y * h, end.x * w, end.y * h, paint)
                }
                MarkupToolType.ARROW -> {
                    val start = stroke.points.first()
                    val end = stroke.points.last()
                    val sx = start.x * w
                    val sy = start.y * h
                    val ex = end.x * w
                    val ey = end.y * h
                    canvas.drawLine(sx, sy, ex, ey, paint)
                    val angle = atan2((ey - sy).toDouble(), (ex - sx).toDouble())
                    val headLen = (strokePx * 3.8f).coerceAtLeast(16f)
                    val spread = Math.toRadians(28.0)
                    val x1 = (ex - headLen * cos(angle - spread)).toFloat()
                    val y1 = (ey - headLen * sin(angle - spread)).toFloat()
                    val x2 = (ex - headLen * cos(angle + spread)).toFloat()
                    val y2 = (ey - headLen * sin(angle + spread)).toFloat()
                    canvas.drawLine(ex, ey, x1, y1, paint)
                    canvas.drawLine(ex, ey, x2, y2, paint)
                }
                MarkupToolType.RECTANGLE -> {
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
                MarkupToolType.PIXELATE_BRUSH -> Unit
            }
        }
        return output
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
                val sample = pixels[min(by + blockSize / 2, rh - 1) * rw + min(bx + blockSize / 2, rw - 1)]
                val maxY = min(by + blockSize, rh)
                val maxX = min(bx + blockSize, rw)
                for (yy in by until maxY) {
                    val row = yy * rw
                    for (xx in bx until maxX) {
                        pixels[row + xx] = sample
                    }
                }
                bx += blockSize
            }
            by += blockSize
        }
        bitmap.setPixels(pixels, 0, rw, l, t, rw, rh)
    }

    // -------------------------------------------------------------------------
    // Watermark
    // -------------------------------------------------------------------------

    fun applyWatermark(source: Bitmap, options: WatermarkOptions): Bitmap {
        val output = source.copy(Bitmap.Config.ARGB_8888, true)
        if (!options.isActive) return output
        val canvas = Canvas(output)
        val w = output.width.toFloat()
        val h = output.height.toFloat()
        val minDim = min(w, h).coerceAtLeast(1f)
        val textSizePx = (minDim * options.fontSizeRatio.coerceIn(0.015f, 0.18f)).coerceAtLeast(14f)
        val alphaInt = (options.opacity.coerceIn(0.05f, 1f) * 255f).roundToInt()

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (options.darkInk) Color.BLACK else Color.WHITE
            alpha = alphaInt
            textSize = textSizePx
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            setShadowLayer(textSizePx * 0.12f, 0f, textSizePx * 0.05f, if (options.darkInk) 0x55FFFFFF else 0x88000000.toInt())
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
        val cx = when (options.anchor) {
            WatermarkAnchor.TOP_LEFT, WatermarkAnchor.CENTER_LEFT, WatermarkAnchor.BOTTOM_LEFT -> margin + boxW * 0.5f
            WatermarkAnchor.TOP_CENTER, WatermarkAnchor.CENTER, WatermarkAnchor.BOTTOM_CENTER -> w * 0.5f
            WatermarkAnchor.TOP_RIGHT, WatermarkAnchor.CENTER_RIGHT, WatermarkAnchor.BOTTOM_RIGHT -> w - margin - boxW * 0.5f
        }
        val cy = when (options.anchor) {
            WatermarkAnchor.TOP_LEFT, WatermarkAnchor.TOP_CENTER, WatermarkAnchor.TOP_RIGHT -> margin + boxH * 0.5f
            WatermarkAnchor.CENTER_LEFT, WatermarkAnchor.CENTER, WatermarkAnchor.CENTER_RIGHT -> h * 0.5f
            WatermarkAnchor.BOTTOM_LEFT, WatermarkAnchor.BOTTOM_CENTER, WatermarkAnchor.BOTTOM_RIGHT -> h - margin - boxH * 0.5f
        }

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

    // -------------------------------------------------------------------------
    // Stitch & Collage Composer
    // -------------------------------------------------------------------------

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
                val scaledHeights = bitmaps.map { bmp ->
                    ((bmp.height.toFloat() / bmp.width.toFloat()) * targetW).roundToInt().coerceAtLeast(1)
                }
                val totalH = (scaledHeights.sum() + spacing * (bitmaps.size + 1)).coerceAtMost(12_000)
                val outW = targetW + spacing * 2
                val out = Bitmap.createBitmap(outW, totalH.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                val canvas = Canvas(out)
                canvas.drawColor(options.backgroundArgb)
                var top = spacing.toFloat()
                bitmaps.forEachIndexed { idx, bmp ->
                    val cellH = scaledHeights[idx].toFloat()
                    drawCenterCropRounded(canvas, bmp, RectF(spacing.toFloat(), top, (spacing + targetW).toFloat(), top + cellH), radius)
                    top += cellH + spacing
                }
                out
            }

            StitchCollageLayout.HORIZONTAL_STITCH -> {
                val targetH = min(maxEdge, bitmaps.maxOf { it.height }.coerceAtLeast(1))
                val scaledWidths = bitmaps.map { bmp ->
                    ((bmp.width.toFloat() / bmp.height.toFloat()) * targetH).roundToInt().coerceAtLeast(1)
                }
                val totalW = (scaledWidths.sum() + spacing * (bitmaps.size + 1)).coerceAtMost(12_000)
                val outH = targetH + spacing * 2
                val out = Bitmap.createBitmap(totalW.coerceAtLeast(1), outH, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(out)
                canvas.drawColor(options.backgroundArgb)
                var left = spacing.toFloat()
                bitmaps.forEachIndexed { idx, bmp ->
                    val cellW = scaledWidths[idx].toFloat()
                    drawCenterCropRounded(canvas, bmp, RectF(left, spacing.toFloat(), left + cellW, (spacing + targetH).toFloat()), radius)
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
        canvas.save()
        if (cornerRadius > 0f) {
            val clipPath = Path().apply { addRoundRect(dest, cornerRadius, cornerRadius, Path.Direction.CW) }
            canvas.clipPath(clipPath)
        } else {
            canvas.clipRect(dest)
        }
        val scale = max(dest.width() / bitmap.width.toFloat(), dest.height() / bitmap.height.toFloat())
        val drawW = bitmap.width * scale
        val drawH = bitmap.height * scale
        val left = dest.left + (dest.width() - drawW) * 0.5f
        val top = dest.top + (dest.height() - drawH) * 0.5f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(bitmap, null, RectF(left, top, left + drawW, top + drawH), paint)
        canvas.restore()
    }

    // -------------------------------------------------------------------------
    // Target File Size Compression (Weight Resize Binary Search)
    // -------------------------------------------------------------------------

    data class EncodedImageBytes(
        val bytes: ByteArray,
        val finalQuality: Int,
        val finalWidth: Int,
        val finalHeight: Int
    )

    fun encodeBitmap(
        bitmap: Bitmap,
        format: OutputImageFormat,
        quality: Int
    ): ByteArray {
        val baos = ByteArrayOutputStream()
        val compressFormat = resolveCompressFormat(format)
        val effectiveQuality = if (format.supportsQuality) quality.coerceIn(1, 100) else 100
        bitmap.compress(compressFormat, effectiveQuality, baos)
        return baos.toByteArray()
    }

    fun compressToTargetSize(
        bitmap: Bitmap,
        format: OutputImageFormat,
        targetSizeKb: Int
    ): EncodedImageBytes {
        val targetBytes = (targetSizeKb.coerceAtLeast(8) * 1024L)
        val effectiveFormat = if (format.supportsQuality) format else OutputImageFormat.JPEG

        // 1. Binary search quality at original resolution
        var lo = 5
        var hi = 98
        var bestBytes: ByteArray? = null
        var bestQuality = 5
        while (lo <= hi) {
            val mid = (lo + hi) / 2
            val candidate = encodeBitmap(bitmap, effectiveFormat, mid)
            if (candidate.size.toLong() <= targetBytes) {
                bestBytes = candidate
                bestQuality = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        if (bestBytes != null) {
            return EncodedImageBytes(bestBytes, bestQuality, bitmap.width, bitmap.height)
        }

        // 2. If even quality=5 exceeds targetBytes, progressively scale down
        var working = bitmap
        var ownsWorking = false
        var scale = 0.82f
        repeat(6) {
            val nextW = (working.width * scale).roundToInt().coerceAtLeast(64)
            val nextH = (working.height * scale).roundToInt().coerceAtLeast(64)
            val resized = Bitmap.createScaledBitmap(working, nextW, nextH, true)
            if (ownsWorking && working !== resized) working.recycle()
            working = resized
            ownsWorking = true
            val candidate = encodeBitmap(working, effectiveFormat, 60)
            if (candidate.size.toLong() <= targetBytes) {
                val res = EncodedImageBytes(candidate, 60, working.width, working.height)
                working.recycle()
                return res
            }
            val lowCandidate = encodeBitmap(working, effectiveFormat, 15)
            if (lowCandidate.size.toLong() <= targetBytes) {
                val res = EncodedImageBytes(lowCandidate, 15, working.width, working.height)
                working.recycle()
                return res
            }
            scale *= 0.85f
        }
        val fallback = encodeBitmap(working, effectiveFormat, 10)
        val fw = working.width
        val fh = working.height
        if (ownsWorking) working.recycle()
        return EncodedImageBytes(fallback, 10, fw, fh)
    }

    @Suppress("DEPRECATION")
    private fun resolveCompressFormat(format: OutputImageFormat): Bitmap.CompressFormat {
        return when (format) {
            OutputImageFormat.JPEG -> Bitmap.CompressFormat.JPEG
            OutputImageFormat.PNG -> Bitmap.CompressFormat.PNG
            OutputImageFormat.WEBP_LOSSY -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    Bitmap.CompressFormat.WEBP_LOSSY
                } else {
                    Bitmap.CompressFormat.WEBP
                }
            }
            OutputImageFormat.WEBP_LOSSLESS -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    Bitmap.CompressFormat.WEBP_LOSSLESS
                } else {
                    Bitmap.CompressFormat.WEBP
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // Color Picker & Dominant Palette Extractor
    // -------------------------------------------------------------------------

    fun samplePixelColor(bitmap: Bitmap, normX: Float, normY: Float): PaletteColorSwatch {
        val x = (normX.coerceIn(0f, 1f) * (bitmap.width - 1)).roundToInt().coerceIn(0, bitmap.width - 1)
        val y = (normY.coerceIn(0f, 1f) * (bitmap.height - 1)).roundToInt().coerceIn(0, bitmap.height - 1)
        val argb = bitmap.getPixel(x, y)
        return argbToSwatch(argb, population = 1)
    }

    fun extractDominantPalette(bitmap: Bitmap, maxColors: Int = 8): List<PaletteColorSwatch> {
        val scaled = if (max(bitmap.width, bitmap.height) > 96) {
            val scale = 96f / max(bitmap.width, bitmap.height).toFloat()
            Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * scale).roundToInt().coerceAtLeast(1),
                (bitmap.height * scale).roundToInt().coerceAtLeast(1),
                true
            )
        } else {
            bitmap
        }

        val pixels = IntArray(scaled.width * scaled.height)
        scaled.getPixels(pixels, 0, scaled.width, 0, 0, scaled.width, scaled.height)
        if (scaled !== bitmap) scaled.recycle()

        // 4-bit per channel quantization (4096 buckets)
        val counts = HashMap<Int, Int>(256)
        val sumR = HashMap<Int, Long>(256)
        val sumG = HashMap<Int, Long>(256)
        val sumB = HashMap<Int, Long>(256)
        for (c in pixels) {
            if ((c ushr 24) < 128) continue
            val r = (c ushr 16) and 0xFF
            val g = (c ushr 8) and 0xFF
            val b = c and 0xFF
            val key = ((r ushr 4) shl 8) or ((g ushr 4) shl 4) or (b ushr 4)
            counts[key] = (counts[key] ?: 0) + 1
            sumR[key] = (sumR[key] ?: 0L) + r
            sumG[key] = (sumG[key] ?: 0L) + g
            sumB[key] = (sumB[key] ?: 0L) + b
        }

        val sortedBuckets = counts.entries.sortedByDescending { it.value }
        val result = mutableListOf<PaletteColorSwatch>()
        for ((key, count) in sortedBuckets) {
            val r = (sumR[key]!! / count).toInt().coerceIn(0, 255)
            val g = (sumG[key]!! / count).toInt().coerceIn(0, 255)
            val b = (sumB[key]!! / count).toInt().coerceIn(0, 255)
            val argb = Color.rgb(r, g, b)
            // Keep visually distinct swatches
            val tooClose = result.any { existing ->
                val dr = Color.red(existing.argb) - r
                val dg = Color.green(existing.argb) - g
                val db = Color.blue(existing.argb) - b
                sqrt((dr * dr + dg * dg + db * db).toDouble()) < 34.0
            }
            if (!tooClose) {
                result += argbToSwatch(argb, count)
                if (result.size >= maxColors) break
            }
        }
        return result
    }

    fun argbToSwatch(argb: Int, population: Int = 1): PaletteColorSwatch {
        val r = Color.red(argb)
        val g = Color.green(argb)
        val b = Color.blue(argb)
        val hex = String.format(Locale.US, "#%02X%02X%02X", r, g, b)
        val rf = r / 255f
        val gf = g / 255f
        val bf = b / 255f
        val maxC = max(rf, max(gf, bf))
        val minC = min(rf, min(gf, bf))
        val delta = maxC - minC
        val l = (maxC + minC) * 0.5f
        val s = if (delta == 0f) 0f else delta / (1f - abs(2f * l - 1f))
        val h = when {
            delta == 0f -> 0f
            maxC == rf -> 60f * (((gf - bf) / delta) % 6f)
            maxC == gf -> 60f * (((bf - rf) / delta) + 2f)
            else -> 60f * (((rf - gf) / delta) + 4f)
        }.let { if (it < 0f) it + 360f else it }
        return PaletteColorSwatch(
            argb = Color.rgb(r, g, b),
            hex = hex,
            rgbLabel = "RGB($r, $g, $b)",
            hslLabel = "HSL(${h.roundToInt()}°, ${(s * 100f).roundToInt()}%, ${(l * 100f).roundToInt()}%)",
            population = population
        )
    }

    // -------------------------------------------------------------------------
    // Base64 Encode / Decode
    // -------------------------------------------------------------------------

    fun encodeToBase64DataUri(
        bitmap: Bitmap,
        format: OutputImageFormat = OutputImageFormat.JPEG,
        quality: Int = 85
    ): String {
        val bytes = encodeBitmap(bitmap, format, quality)
        val encoded = Base64.encodeToString(bytes, Base64.NO_WRAP)
        return "data:${format.mimeType};base64,$encoded"
    }

    fun decodeFromBase64(rawInput: String): Bitmap? {
        val cleaned = rawInput.trim().substringAfter("base64,", rawInput.trim())
        if (cleaned.isBlank()) return null
        val bytes = runCatching { Base64.decode(cleaned, Base64.DEFAULT) }.getOrNull() ?: return null
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }

    // -------------------------------------------------------------------------
    // Multi-Page Image to PDF Export
    // -------------------------------------------------------------------------

    suspend fun exportImagesToPdf(
        context: Context,
        items: List<MediaItem>,
        pageSizing: PdfPageSizing,
        marginDp: Int = 24,
        onProgress: (BatchEditProgress) -> Unit = {}
    ): ToolboxSaveResult = withContext(Dispatchers.IO) {
        require(items.isNotEmpty()) { "Select at least one image to export to PDF." }
        val document = PdfDocument()
        try {
            items.forEachIndexed { index, item ->
                coroutineContext.ensureActive()
                onProgress(BatchEditProgress(index + 1, items.size, item.name))
                val bmp = decodeBitmap(context, item.uri, maxEdgePx = 2200) ?: return@forEachIndexed
                try {
                    val (pageW, pageH) = when (pageSizing) {
                        PdfPageSizing.FIT_IMAGE -> bmp.width.coerceAtLeast(1) to bmp.height.coerceAtLeast(1)
                        PdfPageSizing.A4 -> 595 to 842
                        PdfPageSizing.LETTER -> 612 to 792
                    }
                    val pageInfo = PdfDocument.PageInfo.Builder(pageW, pageH, index + 1).create()
                    val page = document.startPage(pageInfo)
                    val canvas = page.canvas
                    canvas.drawColor(Color.WHITE)
                    val margin = if (pageSizing == PdfPageSizing.FIT_IMAGE) 0f else marginDp.coerceIn(0, 96).toFloat()
                    val availW = (pageW - margin * 2f).coerceAtLeast(1f)
                    val availH = (pageH - margin * 2f).coerceAtLeast(1f)
                    val scale = min(availW / bmp.width.toFloat(), availH / bmp.height.toFloat())
                    val drawW = bmp.width * scale
                    val drawH = bmp.height * scale
                    val left = (pageW - drawW) * 0.5f
                    val top = (pageH - drawH) * 0.5f
                    canvas.drawBitmap(bmp, null, RectF(left, top, left + drawW, top + drawH), Paint(Paint.FILTER_BITMAP_FLAG))
                    document.finishPage(page)
                } finally {
                    bmp.recycle()
                }
            }

            val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val fileName = "ImageToolbox_$timestamp.pdf"
            val (savedUri, savedPath, byteCount) = writePdfToStorage(context, document, fileName)
            ToolboxSaveResult(
                savedUris = listOfNotNull(savedUri),
                savedPaths = listOfNotNull(savedPath),
                totalOutputBytes = byteCount,
                summary = "Exported ${items.size} ${if (items.size == 1) "image" else "images"} to $fileName"
            )
        } finally {
            document.close()
        }
    }

    private fun writePdfToStorage(
        context: Context,
        document: PdfDocument,
        fileName: String
    ): Triple<String?, String?, Long> {
        val baos = ByteArrayOutputStream()
        document.writeTo(baos)
        val pdfBytes = baos.toByteArray()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, "application/pdf")
                put(MediaStore.Downloads.RELATIVE_PATH, TOOLBOX_RELATIVE_DOCUMENTS_DIR)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Files.getContentUri("external"), values)
            if (uri != null) {
                resolver.openOutputStream(uri)?.use { it.write(pdfBytes) }
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                return Triple(uri.toString(), "$TOOLBOX_RELATIVE_DOCUMENTS_DIR/$fileName", pdfBytes.size.toLong())
            }
        }

        val dir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS),
            "EmreGallery"
        ).apply { mkdirs() }
        val outFile = File(dir, fileName)
        FileOutputStream(outFile).use { it.write(pdfBytes) }
        MediaScannerConnection.scanFile(context, arrayOf(outFile.absolutePath), arrayOf("application/pdf"), null)
        return Triple(Uri.fromFile(outFile).toString(), outFile.absolutePath, pdfBytes.size.toLong())
    }

    // -------------------------------------------------------------------------
    // MediaStore Image Persistence & Auto-Refresh
    // -------------------------------------------------------------------------

    suspend fun saveBitmapToGallery(
        context: Context,
        bitmap: Bitmap,
        baseName: String,
        format: OutputImageFormat = OutputImageFormat.JPEG,
        quality: Int = 92,
        sourceUriForExif: String? = null,
        preserveExif: Boolean = true,
        preEncodedBytes: ByteArray? = null,
        suffix: String = "edited"
    ): ToolboxSaveResult = withContext(Dispatchers.IO) {
        val bytes = preEncodedBytes ?: encodeBitmap(bitmap, format, quality)
        val cleanBase = baseName.substringBeforeLast('.').ifBlank { "image" }
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .take(48)
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val fileName = "${cleanBase}_${suffix}_${stamp}.${format.extension}"

        val exifValues = if (preserveExif && !sourceUriForExif.isNullOrBlank() && format == OutputImageFormat.JPEG) {
            readSafeExifTags(context, Uri.parse(sourceUriForExif))
        } else {
            emptyMap()
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, format.mimeType)
                put(MediaStore.Images.Media.RELATIVE_PATH, TOOLBOX_RELATIVE_PICTURES_DIR)
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val insertedUri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: error("Could not create MediaStore entry for $fileName")

            resolver.openOutputStream(insertedUri)?.use { out ->
                out.write(bytes)
            } ?: error("Could not open output stream for $fileName")

            if (exifValues.isNotEmpty()) {
                runCatching {
                    resolver.openFileDescriptor(insertedUri, "rw")?.use { pfd ->
                        val exif = ExifInterface(pfd.fileDescriptor)
                        exifValues.forEach { (tag, value) -> exif.setAttribute(tag, value) }
                        exif.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
                        exif.saveAttributes()
                    }
                }
            }

            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(insertedUri, values, null, null)

            ToolboxSaveResult(
                savedUris = listOf(insertedUri.toString()),
                savedPaths = listOf("$TOOLBOX_RELATIVE_PICTURES_DIR/$fileName"),
                totalOutputBytes = bytes.size.toLong(),
                summary = "Saved $fileName (${formatByteCount(bytes.size.toLong())})"
            )
        } else {
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                "EmreGallery/ImageToolbox"
            ).apply { mkdirs() }
            val outFile = File(dir, fileName)
            FileOutputStream(outFile).use { it.write(bytes) }
            if (exifValues.isNotEmpty()) {
                runCatching {
                    val exif = ExifInterface(outFile.absolutePath)
                    exifValues.forEach { (tag, value) -> exif.setAttribute(tag, value) }
                    exif.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
                    exif.saveAttributes()
                }
            }
            MediaScannerConnection.scanFile(context, arrayOf(outFile.absolutePath), arrayOf(format.mimeType), null)
            ToolboxSaveResult(
                savedUris = listOf(Uri.fromFile(outFile).toString()),
                savedPaths = listOf(outFile.absolutePath),
                totalOutputBytes = bytes.size.toLong(),
                summary = "Saved $fileName (${formatByteCount(bytes.size.toLong())})"
            )
        }
    }

    private fun readSafeExifTags(context: Context, uri: Uri): Map<String, String> {
        return runCatching {
            openUriStream(context, uri)?.use { stream ->
                val exif = ExifInterface(stream)
                buildMap {
                    PRESERVED_EXIF_TAGS.forEach { tag ->
                        val value = exif.getAttribute(tag)
                        if (!value.isNullOrBlank()) put(tag, value)
                    }
                }
            } ?: emptyMap()
        }.getOrDefault(emptyMap())
    }

    // -------------------------------------------------------------------------
    // Batch Runner (Resize/Convert, Target KB, Filters, Watermark, Rotate/Flip)
    // -------------------------------------------------------------------------

    suspend fun runBatchEdit(
        context: Context,
        items: List<MediaItem>,
        snapshot: StudioEditSnapshot,
        resizeOptions: ResizeConvertOptions,
        onProgress: (BatchEditProgress) -> Unit = {}
    ): ToolboxSaveResult = withContext(Dispatchers.IO) {
        val savedUris = mutableListOf<String>()
        val savedPaths = mutableListOf<String>()
        var totalBytes = 0L

        items.forEachIndexed { idx, item ->
            coroutineContext.ensureActive()
            onProgress(BatchEditProgress(idx + 1, items.size, item.name))
            val decoded = decodeBitmap(context, item.uri, maxEdgePx = 4096) ?: return@forEachIndexed
            var processed: Bitmap? = null
            var resized: Bitmap? = null
            try {
                processed = if (snapshot.hasChanges) {
                    renderStudioSnapshot(decoded, snapshot)
                } else {
                    decoded
                }
                val (targetW, targetH) = computeTargetDimensions(processed.width, processed.height, resizeOptions)
                resized = if (targetW != processed.width || targetH != processed.height) {
                    Bitmap.createScaledBitmap(processed, targetW, targetH, true)
                } else {
                    processed
                }
                val preEncoded = if (resizeOptions.mode == ResizeMode.TARGET_SIZE_KB) {
                    compressToTargetSize(resized, resizeOptions.format, resizeOptions.targetSizeKb).bytes
                } else {
                    null
                }
                val saveRes = saveBitmapToGallery(
                    context = context,
                    bitmap = resized,
                    baseName = item.name,
                    format = resizeOptions.format,
                    quality = resizeOptions.quality,
                    sourceUriForExif = item.uri,
                    preserveExif = resizeOptions.preserveExif,
                    preEncodedBytes = preEncoded,
                    suffix = if (items.size > 1) "batch" else "edited"
                )
                savedUris += saveRes.savedUris
                savedPaths += saveRes.savedPaths
                totalBytes += saveRes.totalOutputBytes
            } finally {
                if (resized != null && resized !== processed && resized !== decoded) resized.recycle()
                if (processed != null && processed !== decoded) processed.recycle()
                decoded.recycle()
            }
        }

        ToolboxSaveResult(
            savedUris = savedUris,
            savedPaths = savedPaths,
            totalOutputBytes = totalBytes,
            summary = "Saved ${savedUris.size} ${if (savedUris.size == 1) "image" else "images"} (${formatByteCount(totalBytes)})"
        )
    }

    fun formatByteCount(bytes: Long): String {
        val b = bytes.coerceAtLeast(0L)
        return when {
            b >= 1_048_576L -> String.format(Locale.US, "%.2f MB", b / 1_048_576.0)
            b >= 1024L -> String.format(Locale.US, "%.1f KB", b / 1024.0)
            else -> "$b B"
        }
    }
}
