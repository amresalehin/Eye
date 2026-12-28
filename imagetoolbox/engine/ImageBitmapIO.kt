package com.amresalehin.emregallery.studio.imagetoolbox.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import com.amresalehin.emregallery.studio.imagetoolbox.ResizeConvertOptions
import com.amresalehin.emregallery.studio.imagetoolbox.ResizeMode
import java.io.File
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Safe EXIF-aware bitmap decoding, software-config conversion, and resize math
 * shared across Image Toolbox processors.
 */
internal object ImageBitmapIO {

    suspend fun decodeBitmap(
        context: Context,
        uriString: String,
        maxEdgePx: Int = 1440
    ): Bitmap? = withContext(Dispatchers.IO) {
        decodeBitmapSync(context, uriString, maxEdgePx)
    }

    fun decodeBitmapSync(
        context: Context,
        uriString: String,
        maxEdgePx: Int = 1440
    ): Bitmap? {
        val uri = Uri.parse(uriString)
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        openUriStream(context, uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, boundsOpts)
        }
        val rawW = boundsOpts.outWidth
        val rawH = boundsOpts.outHeight
        if (rawW <= 0 || rawH <= 0) return null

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
        val safeDecoded = decoded ?: return null

        val orientation = readExifOrientation(context, uri)
        val oriented = applyExifOrientation(safeDecoded, orientation)
        if (oriented !== safeDecoded) safeDecoded.recycle()

        return if (maxEdgePx > 0 && max(oriented.width, oriented.height) > maxEdgePx) {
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

    fun openUriStream(context: Context, uri: Uri): InputStream? {
        return runCatching {
            if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
                File(uri.path!!).inputStream()
            } else {
                context.contentResolver.openInputStream(uri)
            }
        }.getOrNull()
    }

    fun ensureSoftware(bitmap: Bitmap): Bitmap {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && bitmap.config == Bitmap.Config.HARDWARE) {
            bitmap.copy(Bitmap.Config.ARGB_8888, false)
        } else {
            bitmap
        }
    }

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
}
