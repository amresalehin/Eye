package com.amresalehin.emregallery.studio.imagetoolbox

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
import android.graphics.pdf.PdfRenderer
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import androidx.exifinterface.media.ExifInterface
import com.amresalehin.emregallery.core.catalog.MediaItem
import com.amresalehin.emregallery.studio.imagetoolbox.develop.EmreDevelopEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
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
 * Pure Android-native image processing & MediaStore persistence engine for Emre's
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

        val effectiveMaxEdge = if (maxEdgePx > 0) maxEdgePx else 8192
        var sampleSize = 1
        val longest = max(rawW, rawH)
        while ((longest / (sampleSize * 2)) >= effectiveMaxEdge) {
            sampleSize *= 2
        }

        var decoded: Bitmap? = null
        var attemptSample = sampleSize
        for (attempt in 0 until 3) {
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = attemptSample
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inMutable = false
            }
            try {
                decoded = openUriStream(context, uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, decodeOpts)
                }
                if (decoded != null) break
            } catch (_: OutOfMemoryError) {
                attemptSample *= 2
            }
        }
        val safeDecoded = decoded ?: return@withContext null

        val orientation = readExifOrientation(context, uri)
        val oriented = applyExifOrientation(safeDecoded, orientation)
        if (oriented !== safeDecoded) safeDecoded.recycle()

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
                val rawFactor = options.scalePercent.coerceIn(5, 400) / 100f
                val factor = if (options.preventUpscale) min(rawFactor, 1f) else rawFactor
                (safeW * factor).roundToInt().coerceAtLeast(1) to
                    (safeH * factor).roundToInt().coerceAtLeast(1)
            }
            ResizeMode.DIMENSIONS -> {
                val reqW = options.widthPx.coerceIn(1, 16384)
                val reqH = options.heightPx.coerceIn(1, 16384)
                if (!options.lockAspectRatio) {
                    val finalW = if (options.preventUpscale) min(reqW, safeW) else reqW
                    val finalH = if (options.preventUpscale) min(reqH, safeH) else reqH
                    finalW.coerceAtLeast(1) to finalH.coerceAtLeast(1)
                } else {
                    val rawScale = min(reqW.toFloat() / safeW.toFloat(), reqH.toFloat() / safeH.toFloat())
                    val scale = if (options.preventUpscale) min(rawScale, 1f) else rawScale
                    (safeW * scale).roundToInt().coerceAtLeast(1) to
                        (safeH * scale).roundToInt().coerceAtLeast(1)
                }
            }
        }
    }

    private fun ensureSoftware(bitmap: Bitmap): Bitmap {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && bitmap.config == Bitmap.Config.HARDWARE) {
            bitmap.copy(Bitmap.Config.ARGB_8888, false)
        } else {
            bitmap
        }
    }

    // -------------------------------------------------------------------------
    // Full Studio Pipeline
    // -------------------------------------------------------------------------

    fun renderStudioSnapshot(
        source: Bitmap,
        snapshot: StudioEditSnapshot,
        watermarkBitmap: Bitmap? = null,
        draftPreview: Boolean = false
    ): Bitmap {
        var current = source
        var ownsCurrent = false

        if (!snapshot.transform.isIdentity) {
            val next = applyTransform(current, snapshot.transform)
            if (ownsCurrent && next !== current) current.recycle()
            current = next
            ownsCurrent = true
        }

        if (!snapshot.develop.isIdentity) {
            val next = EmreDevelopEngine.render(current, snapshot.develop, draft = draftPreview)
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
            val next = applyWatermark(current, snapshot.watermark, watermarkBitmap)
            if (ownsCurrent && next !== current) current.recycle()
            current = next
            ownsCurrent = true
        }

        return if (ownsCurrent) current else current.copy(Bitmap.Config.ARGB_8888, false)
    }

    // -------------------------------------------------------------------------
    // Crop, Rotate, Straighten & Flip
    // -------------------------------------------------------------------------

    fun autoTrimSolidBorders(source: Bitmap, tolerance: Int = 18): Bitmap {
        val soft = ensureSoftware(source)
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
        val soft = ensureSoftware(source)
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

        // 3. Exposure (EV stop multiplier), Warmth & Tint (linear channel scaling)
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

        // 4. Contrast & Brightness (applied cleanly around midpoint 128 after exposure)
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
        val softSource = ensureSoftware(source)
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

    private fun finishAdjustmentsInPlace(
        output: Bitmap,
        adjustments: ImageAdjustments
    ): Bitmap {
        val w = output.width
        val h = output.height

        if (abs(adjustments.highlights) >= 0.005f || abs(adjustments.shadows) >= 0.005f || adjustments.fade >= 0.005f) {
            applyToneCurveInPlace(output, adjustments.highlights, adjustments.shadows, adjustments.fade)
        }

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
        val softSource = ensureSoftware(source)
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

            if (stroke.tool == MarkupToolType.PIXELATE_BRUSH) {
                val radius = (strokePx * 1.8f).roundToInt().coerceAtLeast(8)
                val block = (radius / 2).coerceIn(6, 28)
                val step = (radius * 0.5f).coerceAtLeast(4f)
                val pts = stroke.points
                if (pts.size == 1) {
                    val cx = (pts[0].x * w).roundToInt()
                    val cy = (pts[0].y * h).roundToInt()
                    pixelateRegion(output, cx - radius, cy - radius, cx + radius, cy + radius, block)
                } else {
                    for (i in 0 until pts.lastIndex) {
                        val x0 = pts[i].x * w
                        val y0 = pts[i].y * h
                        val x1 = pts[i + 1].x * w
                        val y1 = pts[i + 1].y * h
                        val dist = hypot((x1 - x0).toDouble(), (y1 - y0).toDouble()).toFloat()
                        val steps = max(1, (dist / step).roundToInt())
                        for (s in 0..steps) {
                            val t = s.toFloat() / steps.toFloat()
                            val cx = (x0 + (x1 - x0) * t).roundToInt()
                            val cy = (y0 + (y1 - y0) * t).roundToInt()
                            pixelateRegion(output, cx - radius, cy - radius, cx + radius, cy + radius, block)
                        }
                    }
                }
                continue
            }

            if (stroke.tool == MarkupToolType.BLUR_BRUSH) {
                val radius = (strokePx * 1.8f).roundToInt().coerceAtLeast(8)
                val blurRad = (radius / 3).coerceIn(3, 14)
                val step = (radius * 0.5f).coerceAtLeast(4f)
                val pts = stroke.points
                if (pts.size == 1) {
                    val cx = (pts[0].x * w).roundToInt()
                    val cy = (pts[0].y * h).roundToInt()
                    blurRegion(output, cx - radius, cy - radius, cx + radius, cy + radius, blurRad)
                } else {
                    for (i in 0 until pts.lastIndex) {
                        val x0 = pts[i].x * w
                        val y0 = pts[i].y * h
                        val x1 = pts[i + 1].x * w
                        val y1 = pts[i + 1].y * h
                        val dist = hypot((x1 - x0).toDouble(), (y1 - y0).toDouble()).toFloat()
                        val steps = max(1, (dist / step).roundToInt())
                        for (s in 0..steps) {
                            val t = s.toFloat() / steps.toFloat()
                            val cx = (x0 + (x1 - x0) * t).roundToInt()
                            val cy = (y0 + (y1 - y0) * t).roundToInt()
                            blurRegion(output, cx - radius, cy - radius, cx + radius, cy + radius, blurRad)
                        }
                    }
                }
                continue
            }

            if (stroke.tool == MarkupToolType.ERASER) {
                if (originalPixels == null) {
                    originalPixels = IntArray(softSource.width * softSource.height).also {
                        softSource.getPixels(it, 0, softSource.width, 0, 0, softSource.width, softSource.height)
                    }
                }
                val radius = (strokePx * 1.6f).roundToInt().coerceAtLeast(6)
                val step = (radius * 0.4f).coerceAtLeast(3f)
                val pts = stroke.points
                val orig = originalPixels!!
                if (pts.size == 1) {
                    eraseCircleFromSource(output, orig, (pts[0].x * w).roundToInt(), (pts[0].y * h).roundToInt(), radius)
                } else {
                    for (i in 0 until pts.lastIndex) {
                        val x0 = pts[i].x * w
                        val y0 = pts[i].y * h
                        val x1 = pts[i + 1].x * w
                        val y1 = pts[i + 1].y * h
                        val dist = hypot((x1 - x0).toDouble(), (y1 - y0).toDouble()).toFloat()
                        val steps = max(1, (dist / step).roundToInt())
                        for (s in 0..steps) {
                            val t = s.toFloat() / steps.toFloat()
                            eraseCircleFromSource(
                                output,
                                orig,
                                (x0 + (x1 - x0) * t).roundToInt(),
                                (y0 + (y1 - y0) * t).roundToInt(),
                                radius
                            )
                        }
                    }
                }
                continue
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
            applyFastBoxBlurInPlace(sub, radius.coerceIn(1, 16))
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

    // -------------------------------------------------------------------------
    // Watermark
    // -------------------------------------------------------------------------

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
            val softLogo = ensureSoftware(watermarkBitmap)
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
                    val cx = when (options.anchor) {
                        WatermarkAnchor.TOP_LEFT, WatermarkAnchor.CENTER_LEFT, WatermarkAnchor.BOTTOM_LEFT -> margin + logoW * 0.5f
                        WatermarkAnchor.TOP_CENTER, WatermarkAnchor.CENTER, WatermarkAnchor.BOTTOM_CENTER -> w * 0.5f
                        WatermarkAnchor.TOP_RIGHT, WatermarkAnchor.CENTER_RIGHT, WatermarkAnchor.BOTTOM_RIGHT -> w - margin - logoW * 0.5f
                    }
                    val cy = when (options.anchor) {
                        WatermarkAnchor.TOP_LEFT, WatermarkAnchor.TOP_CENTER, WatermarkAnchor.TOP_RIGHT -> margin + logoH * 0.5f
                        WatermarkAnchor.CENTER_LEFT, WatermarkAnchor.CENTER, WatermarkAnchor.CENTER_RIGHT -> h * 0.5f
                        WatermarkAnchor.BOTTOM_LEFT, WatermarkAnchor.BOTTOM_CENTER, WatermarkAnchor.BOTTOM_RIGHT -> h - margin - logoH * 0.5f
                    }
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
            val shadowAlpha = ((if (options.darkInk) 0x55 else 0x88) * options.opacity.coerceIn(0.05f, 1f)).roundToInt().coerceIn(0, 255)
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
                val rawHeights = bitmaps.map { bmp ->
                    ((bmp.height.toFloat() / bmp.width.toFloat()) * targetW).roundToInt().coerceAtLeast(1)
                }
                val spacingTotal = spacing * (bitmaps.size + 1)
                val rawContentH = rawHeights.sum()
                val fitScale = if (rawContentH + spacingTotal > 12_000) {
                    ((12_000 - spacingTotal).coerceAtLeast(bitmaps.size)).toFloat() / rawContentH.coerceAtLeast(1).toFloat()
                } else {
                    1f
                }
                val effectiveW = (targetW * fitScale).roundToInt().coerceAtLeast(1)
                val scaledHeights = rawHeights.map { (it * fitScale).roundToInt().coerceAtLeast(1) }
                val totalH = (scaledHeights.sum() + spacingTotal).coerceIn(1, 12_000)
                val outW = effectiveW + spacing * 2
                val out = Bitmap.createBitmap(outW, totalH, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(out)
                canvas.drawColor(options.backgroundArgb)
                var top = spacing.toFloat()
                bitmaps.forEachIndexed { idx, bmp ->
                    val cellH = scaledHeights[idx].toFloat()
                    drawCenterCropRounded(canvas, bmp, RectF(spacing.toFloat(), top, (spacing + effectiveW).toFloat(), top + cellH), radius)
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
                val fitScale = if (rawContentW + spacingTotal > 12_000) {
                    ((12_000 - spacingTotal).coerceAtLeast(bitmaps.size)).toFloat() / rawContentW.coerceAtLeast(1).toFloat()
                } else {
                    1f
                }
                val effectiveH = (targetH * fitScale).roundToInt().coerceAtLeast(1)
                val scaledWidths = rawWidths.map { (it * fitScale).roundToInt().coerceAtLeast(1) }
                val totalW = (scaledWidths.sum() + spacingTotal).coerceIn(1, 12_000)
                val outH = effectiveH + spacing * 2
                val out = Bitmap.createBitmap(totalW, outH, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(out)
                canvas.drawColor(options.backgroundArgb)
                var left = spacing.toFloat()
                bitmaps.forEachIndexed { idx, bmp ->
                    val cellW = scaledWidths[idx].toFloat()
                    drawCenterCropRounded(canvas, bmp, RectF(left, spacing.toFloat(), left + cellW, (spacing + effectiveH).toFloat()), radius)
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
        val soft = ensureSoftware(bitmap)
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

    // -------------------------------------------------------------------------
    // Target File Size Compression (Weight Resize Binary Search)
    // -------------------------------------------------------------------------

    data class EncodedImageBytes(
        val bytes: ByteArray,
        val finalQuality: Int,
        val finalWidth: Int,
        val finalHeight: Int,
        val format: OutputImageFormat = OutputImageFormat.JPEG,
        val targetMet: Boolean = true
    )

    fun encodeBitmap(
        bitmap: Bitmap,
        format: OutputImageFormat,
        quality: Int,
        alphaBackgroundArgb: Int = Color.WHITE
    ): ByteArray {
        val baos = ByteArrayOutputStream()
        val compressFormat = resolveCompressFormat(format)
        val effectiveQuality = if (format.supportsQuality) quality.coerceIn(1, 100) else 100
        val soft = ensureSoftware(bitmap)
        var flattened: Bitmap? = null
        try {
            val toCompress = if (format == OutputImageFormat.JPEG && (soft.hasAlpha() || soft.config == Bitmap.Config.ARGB_8888)) {
                val w = soft.width
                val h = soft.height
                val pixels = IntArray(w * h)
                soft.getPixels(pixels, 0, w, 0, 0, w, h)
                val bgR = (alphaBackgroundArgb ushr 16) and 0xFF
                val bgG = (alphaBackgroundArgb ushr 8) and 0xFF
                val bgB = alphaBackgroundArgb and 0xFF
                for (i in pixels.indices) {
                    val c = pixels[i]
                    val a = (c ushr 24) and 0xFF
                    if (a == 255) continue
                    if (a == 0) {
                        pixels[i] = (0xFF shl 24) or (bgR shl 16) or (bgG shl 8) or bgB
                    } else {
                        val inv = 255 - a
                        val r = (((c ushr 16) and 0xFF) * a + bgR * inv + 127) / 255
                        val g = (((c ushr 8) and 0xFF) * a + bgG * inv + 127) / 255
                        val b = ((c and 0xFF) * a + bgB * inv + 127) / 255
                        pixels[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                    }
                }
                Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { flat ->
                    flat.setPixels(pixels, 0, w, 0, 0, w, h)
                    flat.setHasAlpha(false)
                    flattened = flat
                }
            } else {
                soft
            }
            toCompress.compress(compressFormat, effectiveQuality, baos)
            return baos.toByteArray()
        } finally {
            flattened?.recycle()
            if (soft !== bitmap) soft.recycle()
        }
    }

    fun compressToTargetSize(
        bitmap: Bitmap,
        format: OutputImageFormat,
        targetSizeKb: Int,
        alphaBackgroundArgb: Int = Color.WHITE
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
            val candidate = encodeBitmap(bitmap, effectiveFormat, mid, alphaBackgroundArgb)
            if (candidate.size.toLong() <= targetBytes) {
                bestBytes = candidate
                bestQuality = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        if (bestBytes != null) {
            return EncodedImageBytes(
                bytes = bestBytes,
                finalQuality = bestQuality,
                finalWidth = bitmap.width,
                finalHeight = bitmap.height,
                format = effectiveFormat,
                targetMet = true
            )
        }

        // 2. If even quality=5 exceeds targetBytes, progressively scale down by a steady 0.80x per step
        var working = bitmap
        var ownsWorking = false
        val stepFactor = 0.80f
        repeat(8) {
            val nextW = (working.width * stepFactor).roundToInt().coerceAtLeast(64)
            val nextH = (working.height * stepFactor).roundToInt().coerceAtLeast(64)
            if (nextW == working.width && nextH == working.height) return@repeat
            val resized = Bitmap.createScaledBitmap(working, nextW, nextH, true)
            if (ownsWorking && working !== resized) working.recycle()
            working = resized
            ownsWorking = true

            var stepLo = 15
            var stepHi = 82
            var stepBest: ByteArray? = null
            var stepQuality = 15
            while (stepLo <= stepHi) {
                val mid = (stepLo + stepHi) / 2
                val candidate = encodeBitmap(working, effectiveFormat, mid, alphaBackgroundArgb)
                if (candidate.size.toLong() <= targetBytes) {
                    stepBest = candidate
                    stepQuality = mid
                    stepLo = mid + 1
                } else {
                    stepHi = mid - 1
                }
            }
            if (stepBest != null) {
                val res = EncodedImageBytes(
                    bytes = stepBest,
                    finalQuality = stepQuality,
                    finalWidth = working.width,
                    finalHeight = working.height,
                    format = effectiveFormat,
                    targetMet = true
                )
                working.recycle()
                return res
            }
        }
        val fallback = encodeBitmap(working, effectiveFormat, 10, alphaBackgroundArgb)
        val fw = working.width
        val fh = working.height
        if (ownsWorking) working.recycle()
        return EncodedImageBytes(
            bytes = fallback,
            finalQuality = 10,
            finalWidth = fw,
            finalHeight = fh,
            format = effectiveFormat,
            targetMet = fallback.size.toLong() <= targetBytes
        )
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
        val soft = ensureSoftware(bitmap)
        try {
            val x = (normX.coerceIn(0f, 1f) * (soft.width - 1)).roundToInt().coerceIn(0, soft.width - 1)
            val y = (normY.coerceIn(0f, 1f) * (soft.height - 1)).roundToInt().coerceIn(0, soft.height - 1)
            val argb = soft.getPixel(x, y)
            return argbToSwatch(argb, population = 1)
        } finally {
            if (soft !== bitmap) soft.recycle()
        }
    }

    fun extractDominantPalette(bitmap: Bitmap, maxColors: Int = 8): List<PaletteColorSwatch> {
        val soft = ensureSoftware(bitmap)
        val scaled = if (max(soft.width, soft.height) > 96) {
            val scale = 96f / max(soft.width, soft.height).toFloat()
            Bitmap.createScaledBitmap(
                soft,
                (soft.width * scale).roundToInt().coerceAtLeast(1),
                (soft.height * scale).roundToInt().coerceAtLeast(1),
                true
            )
        } else {
            soft
        }

        val pixels = IntArray(scaled.width * scaled.height)
        scaled.getPixels(pixels, 0, scaled.width, 0, 0, scaled.width, scaled.height)
        if (scaled !== soft) scaled.recycle()
        if (soft !== bitmap) soft.recycle()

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

    fun decodeFromBase64(rawInput: String, maxEdgePx: Int = 4096): Bitmap? {
        val cleaned = rawInput.trim().substringAfter("base64,", rawInput.trim())
        if (cleaned.isBlank()) return null
        val bytes = runCatching { Base64.decode(cleaned, Base64.DEFAULT) }.getOrNull() ?: return null
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, boundsOpts)
        val rawW = boundsOpts.outWidth
        val rawH = boundsOpts.outHeight
        if (rawW <= 0 || rawH <= 0) return null
        val effectiveMax = if (maxEdgePx > 0) maxEdgePx else 4096
        var sample = 1
        val longest = max(rawW, rawH)
        while ((longest / (sample * 2)) >= effectiveMax) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) }.getOrNull()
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
        var exportedCount = 0
        var failedCount = 0
        try {
            items.forEachIndexed { index, item ->
                coroutineContext.ensureActive()
                onProgress(BatchEditProgress(index + 1, items.size, item.name))
                val bmp = decodeBitmap(context, item.uri, maxEdgePx = 2200)
                if (bmp == null) {
                    failedCount++
                    return@forEachIndexed
                }
                try {
                    exportedCount++
                    val (pageW, pageH) = when (pageSizing) {
                        PdfPageSizing.FIT_IMAGE -> bmp.width.coerceAtLeast(1) to bmp.height.coerceAtLeast(1)
                        PdfPageSizing.A4 -> 595 to 842
                        PdfPageSizing.LETTER -> 612 to 792
                    }
                    val pageInfo = PdfDocument.PageInfo.Builder(pageW, pageH, exportedCount).create()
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

            if (exportedCount == 0) {
                throw IOException("Could not decode any of the selected images for PDF export.")
            }

            val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
            val fileName = "ImageToolbox_$timestamp.pdf"
            val (savedUri, savedPath, byteCount) = writePdfToStorage(context, document, fileName)
            val failedSuffix = if (failedCount > 0) " ($failedCount skipped)" else ""
            ToolboxSaveResult(
                savedUris = listOfNotNull(savedUri),
                savedPaths = listOfNotNull(savedPath),
                totalOutputBytes = byteCount,
                summary = "Exported $exportedCount ${if (exportedCount == 1) "image" else "images"} to $fileName$failedSuffix",
                savedMimeType = "application/pdf",
                failedCount = failedCount
            )
        } finally {
            document.close()
        }
    }

    private class CountingOutputStream(private val delegate: OutputStream) : OutputStream() {
        var bytesWritten: Long = 0L
            private set

        override fun write(b: Int) {
            delegate.write(b)
            bytesWritten++
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            delegate.write(b, off, len)
            bytesWritten += len
        }

        override fun flush() = delegate.flush()
        override fun close() = delegate.close()
    }

    private fun writePdfToStorage(
        context: Context,
        document: PdfDocument,
        fileName: String
    ): Triple<String?, String?, Long> {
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
                try {
                    val outStream = resolver.openOutputStream(uri)
                        ?: throw IOException("Could not open output stream for $fileName")
                    val bytesWritten = CountingOutputStream(outStream).use { counting ->
                        document.writeTo(counting)
                        counting.flush()
                        counting.bytesWritten
                    }
                    values.clear()
                    values.put(MediaStore.Downloads.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                    return Triple(uri.toString(), "$TOOLBOX_RELATIVE_DOCUMENTS_DIR/$fileName", bytesWritten)
                } catch (t: Throwable) {
                    runCatching { resolver.delete(uri, null, null) }
                    throw t
                }
            }
        }

        val dir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS),
            "EmreGallery"
        ).apply { mkdirs() }
        val outFile = File(dir, fileName)
        val bytesWritten = CountingOutputStream(FileOutputStream(outFile)).use { counting ->
            document.writeTo(counting)
            counting.flush()
            counting.bytesWritten
        }
        MediaScannerConnection.scanFile(context, arrayOf(outFile.absolutePath), arrayOf("application/pdf"), null)
        return Triple(Uri.fromFile(outFile).toString(), outFile.absolutePath, bytesWritten)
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
        suffix: String = "edited",
        alphaBackgroundArgb: Int = Color.WHITE
    ): ToolboxSaveResult = withContext(Dispatchers.IO) {
        val bytes = preEncodedBytes ?: encodeBitmap(bitmap, format, quality, alphaBackgroundArgb)
        val cleanBase = baseName.substringBeforeLast('.').ifBlank { "image" }
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .take(48)
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        val baseFileName = "${cleanBase}_${suffix}_${stamp}"
        val fileName = "$baseFileName.${format.extension}"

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
                ?: throw IOException("Could not create MediaStore entry for $fileName")

            try {
                resolver.openOutputStream(insertedUri)?.use { out ->
                    out.write(bytes)
                } ?: throw IOException("Could not open output stream for $fileName")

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
            } catch (t: Throwable) {
                runCatching { resolver.delete(insertedUri, null, null) }
                throw t
            }

            ToolboxSaveResult(
                savedUris = listOf(insertedUri.toString()),
                savedPaths = listOf("$TOOLBOX_RELATIVE_PICTURES_DIR/$fileName"),
                totalOutputBytes = bytes.size.toLong(),
                summary = "Saved $fileName (${formatByteCount(bytes.size.toLong())})",
                savedMimeType = format.mimeType,
                savedWidth = bitmap.width,
                savedHeight = bitmap.height
            )
        } else {
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                "EmreGallery/ImageToolbox"
            ).apply { mkdirs() }
            var outFile = File(dir, fileName)
            var dedup = 1
            while (outFile.exists()) {
                outFile = File(dir, "${baseFileName}_${dedup}.${format.extension}")
                dedup++
            }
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
                summary = "Saved ${outFile.name} (${formatByteCount(bytes.size.toLong())})",
                savedMimeType = format.mimeType,
                savedWidth = bitmap.width,
                savedHeight = bitmap.height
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
        var failedCount = 0
        var lastMimeType = resizeOptions.format.mimeType
        var lastWidth = 0
        var lastHeight = 0
        val watermarkLogo = snapshot.watermark.imageUri?.takeIf { it.isNotBlank() }?.let {
            decodeBitmap(context, it, maxEdgePx = 1024)
        }
        try {
        items.forEachIndexed { idx, item ->
            coroutineContext.ensureActive()
            onProgress(BatchEditProgress(idx + 1, items.size, item.name))
            val decoded = decodeBitmap(context, item.uri, maxEdgePx = 4096)
            if (decoded == null) {
                failedCount++
                return@forEachIndexed
            }
            var processed: Bitmap? = null
            var resized: Bitmap? = null
            try {
                processed = if (snapshot.hasChanges) {
                    renderStudioSnapshot(decoded, snapshot, watermarkLogo)
                } else {
                    decoded
                }
                val (targetW, targetH) = computeTargetDimensions(processed.width, processed.height, resizeOptions)
                resized = if (targetW != processed.width || targetH != processed.height) {
                    Bitmap.createScaledBitmap(processed, targetW, targetH, true)
                } else {
                    processed
                }
                val encodedResult = if (resizeOptions.mode == ResizeMode.TARGET_SIZE_KB) {
                    compressToTargetSize(
                        bitmap = resized,
                        format = resizeOptions.format,
                        targetSizeKb = resizeOptions.targetSizeKb,
                        alphaBackgroundArgb = resizeOptions.alphaBackgroundArgb
                    )
                } else {
                    null
                }
                val preferredFormat = if (
                    snapshot.transform.cropShape != CropShape.RECTANGLE &&
                    resizeOptions.mode == ResizeMode.KEEP_SIZE &&
                    resizeOptions.format == OutputImageFormat.JPEG
                ) {
                    OutputImageFormat.PNG
                } else {
                    resizeOptions.format
                }
                val effectiveFormat = encodedResult?.format ?: preferredFormat
                val saveRes = saveBitmapToGallery(
                    context = context,
                    bitmap = resized,
                    baseName = item.name,
                    format = effectiveFormat,
                    quality = resizeOptions.quality,
                    sourceUriForExif = item.uri,
                    preserveExif = resizeOptions.preserveExif,
                    preEncodedBytes = encodedResult?.bytes,
                    suffix = if (items.size > 1) "batch" else "edited",
                    alphaBackgroundArgb = resizeOptions.alphaBackgroundArgb
                )
                savedUris += saveRes.savedUris
                savedPaths += saveRes.savedPaths
                totalBytes += saveRes.totalOutputBytes
                lastMimeType = effectiveFormat.mimeType
                lastWidth = encodedResult?.finalWidth ?: resized.width
                lastHeight = encodedResult?.finalHeight ?: resized.height
            } finally {
                if (resized != null && resized !== processed && resized !== decoded) resized.recycle()
                if (processed != null && processed !== decoded) processed.recycle()
                decoded.recycle()
            }
        }
        } finally {
            watermarkLogo?.recycle()
        }

        if (savedUris.isEmpty()) {
            throw IOException("Could not decode any of the selected images.")
        }
        val failedNote = if (failedCount > 0) " ($failedCount failed)" else ""
        ToolboxSaveResult(
            savedUris = savedUris,
            savedPaths = savedPaths,
            totalOutputBytes = totalBytes,
            summary = "Saved ${savedUris.size} ${if (savedUris.size == 1) "image" else "images"} (${formatByteCount(totalBytes)})$failedNote",
            savedMimeType = lastMimeType,
            savedWidth = lastWidth,
            savedHeight = lastHeight,
            failedCount = failedCount
        )
    }

    // -------------------------------------------------------------------------
    // Grid Splitter / Image Slicer
    // -------------------------------------------------------------------------

    fun splitImageGrid(source: Bitmap, options: GridSplitOptions): List<Bitmap> {
        val soft = ensureSoftware(source)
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

    suspend fun exportSplitGridToGallery(
        context: Context,
        item: MediaItem,
        options: GridSplitOptions,
        format: OutputImageFormat = OutputImageFormat.PNG,
        quality: Int = 92,
        onProgress: (BatchEditProgress) -> Unit = {}
    ): ToolboxSaveResult = withContext(Dispatchers.IO) {
        val decoded = decodeBitmap(context, item.uri, maxEdgePx = 4096)
            ?: throw IOException("Could not decode image for grid splitting.")
        val tiles = try {
            splitImageGrid(decoded, options)
        } finally {
            decoded.recycle()
        }
        val savedUris = mutableListOf<String>()
        val savedPaths = mutableListOf<String>()
        var totalBytes = 0L
        val cols = options.cols.coerceIn(1, 6)
        try {
            tiles.forEachIndexed { idx, tile ->
                coroutineContext.ensureActive()
                val row = idx / cols + 1
                val col = idx % cols + 1
                onProgress(BatchEditProgress(idx + 1, tiles.size, "Tile ${row}x${col}"))
                val res = saveBitmapToGallery(
                    context = context,
                    bitmap = tile,
                    baseName = item.name,
                    format = format,
                    quality = quality,
                    preserveExif = false,
                    suffix = "tile_r${row}c${col}"
                )
                savedUris += res.savedUris
                savedPaths += res.savedPaths
                totalBytes += res.totalOutputBytes
            }
        } finally {
            tiles.forEach { if (!it.isRecycled) it.recycle() }
        }
        ToolboxSaveResult(
            savedUris = savedUris,
            savedPaths = savedPaths,
            totalOutputBytes = totalBytes,
            summary = "Split into ${savedUris.size} tiles (${formatByteCount(totalBytes)})",
            savedMimeType = format.mimeType
        )
    }

    // -------------------------------------------------------------------------
    // PDF to Images Extractor (Android PdfRenderer)
    // -------------------------------------------------------------------------

    suspend fun renderPdfPreviewPage(
        context: Context,
        pdfUri: Uri,
        pageIndex: Int = 0,
        maxEdgePx: Int = 1080
    ): Pair<Bitmap?, Int> = withContext(Dispatchers.IO) {
        val pfd = context.contentResolver.openFileDescriptor(pdfUri, "r") ?: return@withContext (null to 0)
        pfd.use { fd ->
            PdfRenderer(fd).use { renderer ->
                val count = renderer.pageCount
                if (count <= 0) return@withContext (null to 0)
                val safeIdx = pageIndex.coerceIn(0, count - 1)
                renderer.openPage(safeIdx).use { page ->
                    val scale = min(1.5f, maxEdgePx.toFloat() / max(page.width, page.height).coerceAtLeast(1).toFloat())
                    val outW = (page.width * scale).roundToInt().coerceAtLeast(1)
                    val outH = (page.height * scale).roundToInt().coerceAtLeast(1)
                    val bmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
                    val canvas = Canvas(bmp)
                    canvas.drawColor(Color.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bmp to count
                }
            }
        }
    }

    suspend fun extractPdfPagesToGallery(
        context: Context,
        pdfUri: Uri,
        baseName: String = "pdf_page",
        options: PdfExtractOptions = PdfExtractOptions(),
        onProgress: (BatchEditProgress) -> Unit = {}
    ): ToolboxSaveResult = withContext(Dispatchers.IO) {
        val pfd = context.contentResolver.openFileDescriptor(pdfUri, "r")
            ?: throw IOException("Could not open selected PDF file.")
        val savedUris = mutableListOf<String>()
        val savedPaths = mutableListOf<String>()
        var totalBytes = 0L
        var lastW = 0
        var lastH = 0
        pfd.use { fd ->
            PdfRenderer(fd).use { renderer ->
                val count = renderer.pageCount
                if (count <= 0) throw IOException("Selected PDF has no pages.")
                for (i in 0 until count) {
                    coroutineContext.ensureActive()
                    onProgress(BatchEditProgress(i + 1, count, "Page ${i + 1}"))
                    renderer.openPage(i).use { page ->
                        val rawScale = options.scaleFactor.coerceIn(0.5f, 3f)
                        val maxScale = 3000f / max(page.width, page.height).coerceAtLeast(1).toFloat()
                        val effectiveScale = min(rawScale, maxScale)
                        val outW = (page.width * effectiveScale).roundToInt().coerceAtLeast(1)
                        val outH = (page.height * effectiveScale).roundToInt().coerceAtLeast(1)
                        val bmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
                        try {
                            Canvas(bmp).drawColor(Color.WHITE)
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                            val res = saveBitmapToGallery(
                                context = context,
                                bitmap = bmp,
                                baseName = baseName,
                                format = options.format,
                                quality = options.quality,
                                preserveExif = false,
                                suffix = "p${i + 1}"
                            )
                            savedUris += res.savedUris
                            savedPaths += res.savedPaths
                            totalBytes += res.totalOutputBytes
                            lastW = outW
                            lastH = outH
                        } finally {
                            bmp.recycle()
                        }
                    }
                }
            }
        }
        ToolboxSaveResult(
            savedUris = savedUris,
            savedPaths = savedPaths,
            totalOutputBytes = totalBytes,
            summary = "Extracted ${savedUris.size} ${if (savedUris.size == 1) "page" else "pages"} (${formatByteCount(totalBytes)})",
            savedMimeType = options.format.mimeType,
            savedWidth = lastW,
            savedHeight = lastH
        )
    }

    // -------------------------------------------------------------------------
    // Batch ZIP Archive Export
    // -------------------------------------------------------------------------

    suspend fun exportImagesToZip(
        context: Context,
        items: List<MediaItem>,
        snapshot: StudioEditSnapshot = StudioEditSnapshot(),
        resizeOptions: ResizeConvertOptions = ResizeConvertOptions(),
        onProgress: (BatchEditProgress) -> Unit = {}
    ): ToolboxSaveResult = withContext(Dispatchers.IO) {
        require(items.isNotEmpty()) { "Select at least one image to export as ZIP." }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        val fileName = "ImageToolbox_$stamp.zip"
        var exportedCount = 0
        var failedCount = 0
        val usedNames = HashSet<String>()
        val watermarkLogo = snapshot.watermark.imageUri?.takeIf { it.isNotBlank() }?.let {
            decodeBitmap(context, it, maxEdgePx = 1024)
        }

        fun writeEntries(zipOut: ZipOutputStream) {
            items.forEachIndexed { idx, item ->
                onProgress(BatchEditProgress(idx + 1, items.size, item.name))
                val decoded = runCatching {
                    val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    val itemUri = Uri.parse(item.uri)
                    openUriStream(context, itemUri)?.use { BitmapFactory.decodeStream(it, null, boundsOpts) }
                    val longest = max(boundsOpts.outWidth, boundsOpts.outHeight)
                    var sample = 1
                    while (longest > 0 && (longest / (sample * 2)) >= 4096) sample *= 2
                    val opts = BitmapFactory.Options().apply {
                        inSampleSize = sample
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                    }
                    openUriStream(context, itemUri)?.use { BitmapFactory.decodeStream(it, null, opts) }
                }.getOrNull()
                if (decoded == null) {
                    failedCount++
                    return@forEachIndexed
                }
                var processed: Bitmap? = null
                var resized: Bitmap? = null
                try {
                    processed = if (snapshot.hasChanges) renderStudioSnapshot(decoded, snapshot, watermarkLogo) else decoded
                    val (tw, th) = computeTargetDimensions(processed.width, processed.height, resizeOptions)
                    resized = if (tw != processed.width || th != processed.height) {
                        Bitmap.createScaledBitmap(processed, tw, th, true)
                    } else {
                        processed
                    }
                    val bytes = encodeBitmap(resized, resizeOptions.format, resizeOptions.quality, resizeOptions.alphaBackgroundArgb)
                    val clean = item.name.substringBeforeLast('.').ifBlank { "image_${idx + 1}" }
                        .replace(Regex("[^A-Za-z0-9._-]"), "_")
                        .take(48)
                    var entryName = "$clean.${resizeOptions.format.extension}"
                    var dup = 1
                    while (!usedNames.add(entryName)) {
                        entryName = "${clean}_${dup}.${resizeOptions.format.extension}"
                        dup++
                    }
                    zipOut.putNextEntry(ZipEntry(entryName))
                    zipOut.write(bytes)
                    zipOut.closeEntry()
                    exportedCount++
                } finally {
                    if (resized != null && resized !== processed && resized !== decoded) resized.recycle()
                    if (processed != null && processed !== decoded) processed.recycle()
                    decoded.recycle()
                }
            }
        }

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, "application/zip")
                    put(MediaStore.Downloads.RELATIVE_PATH, TOOLBOX_RELATIVE_DOCUMENTS_DIR)
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Files.getContentUri("external"), values)
                    ?: throw IOException("Could not create MediaStore entry for $fileName")
                try {
                    val outStream = resolver.openOutputStream(uri)
                        ?: throw IOException("Could not open output stream for $fileName")
                    val bytesWritten = CountingOutputStream(outStream).use { counting ->
                        ZipOutputStream(counting).use { zos -> writeEntries(zos) }
                        counting.bytesWritten
                    }
                    if (exportedCount == 0) {
                        throw IOException("Could not decode any selected images for ZIP export.")
                    }
                    values.clear()
                    values.put(MediaStore.Downloads.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                    val failedNote = if (failedCount > 0) " ($failedCount skipped)" else ""
                    return@withContext ToolboxSaveResult(
                        savedUris = listOf(uri.toString()),
                        savedPaths = listOf("$TOOLBOX_RELATIVE_DOCUMENTS_DIR/$fileName"),
                        totalOutputBytes = bytesWritten,
                        summary = "Archived $exportedCount ${if (exportedCount == 1) "image" else "images"} into $fileName (${formatByteCount(bytesWritten)})$failedNote",
                        savedMimeType = "application/zip",
                        failedCount = failedCount
                    )
                } catch (t: Throwable) {
                    runCatching { resolver.delete(uri, null, null) }
                    throw t
                }
            }

            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS),
                "EmreGallery"
            ).apply { mkdirs() }
            val outFile = File(dir, fileName)
            val bytesWritten = CountingOutputStream(FileOutputStream(outFile)).use { counting ->
                ZipOutputStream(counting).use { zos -> writeEntries(zos) }
                counting.bytesWritten
            }
            if (exportedCount == 0) {
                runCatching { outFile.delete() }
                throw IOException("Could not decode any selected images for ZIP export.")
            }
            MediaScannerConnection.scanFile(context, arrayOf(outFile.absolutePath), arrayOf("application/zip"), null)
            val failedNote = if (failedCount > 0) " ($failedCount skipped)" else ""
            ToolboxSaveResult(
                savedUris = listOf(Uri.fromFile(outFile).toString()),
                savedPaths = listOf(outFile.absolutePath),
                totalOutputBytes = bytesWritten,
                summary = "Archived $exportedCount ${if (exportedCount == 1) "image" else "images"} into $fileName (${formatByteCount(bytesWritten)})$failedNote",
                savedMimeType = "application/zip",
                failedCount = failedCount
            )
        } finally {
            watermarkLogo?.recycle()
        }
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
