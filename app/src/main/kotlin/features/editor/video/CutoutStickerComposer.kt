package com.amresalehin.emre.video

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

data class StickerBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    val width: Int get() = (right - left + 1).coerceAtLeast(0)
    val height: Int get() = (bottom - top + 1).coerceAtLeast(0)
}

data class StickerDrawRect(
    val left: Int,
    val top: Int,
    val width: Int,
    val height: Int
)

enum class StickerExportFormat(
    val label: String,
    val extension: String,
    val mimeType: String
) {
    PNG("PNG", "png", "image/png"),
    WEBP("WebP 512px", "webp", "image/webp")
}

data class CutoutStickerOptions(
    val trimToSubject: Boolean = true,
    val whiteOutline: Boolean = true,
    val outlineWidthPx: Int = 14,
    val squareCanvasPx: Int = 512,
    val format: StickerExportFormat = StickerExportFormat.PNG
)

/**
 * Composes photo and video AI subject cutouts (from [VideoOnnxCutoutEngine]) into
 * die-cut transparent stickers (PNG or 512×512 messaging-ready WebP) with optional
 * white sticker outline, tight alpha-bounds cropping, gallery export, and direct share.
 */
object CutoutStickerComposer {

    const val DEFAULT_ALPHA_THRESHOLD = 24
    private const val OUTLINE_SAMPLE_ANGLES = 16

    /**
     * Pure JVM-testable alpha bounding-box finder for trimming transparent margins around a subject.
     */
    fun computeAlphaBounds(
        alphas: IntArray,
        width: Int,
        height: Int,
        alphaThreshold: Int = DEFAULT_ALPHA_THRESHOLD
    ): StickerBounds? {
        if (width <= 0 || height <= 0 || alphas.size < width * height) return null
        var minX = width
        var minY = height
        var maxX = -1
        var maxY = -1
        for (y in 0 until height) {
            val rowOffset = y * width
            for (x in 0 until width) {
                if (alphas[rowOffset + x] >= alphaThreshold) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        return if (maxX >= minX && maxY >= minY) {
            StickerBounds(left = minX, top = minY, right = maxX, bottom = maxY)
        } else {
            null
        }
    }

    /**
     * Pure JVM-testable aspect-fit centered layout inside a square sticker canvas (e.g. 512×512).
     */
    fun computeSquareStickerLayout(
        contentWidth: Int,
        contentHeight: Int,
        canvasSizePx: Int = 512,
        paddingFraction: Float = 0.08f
    ): StickerDrawRect {
        val safeCanvas = canvasSizePx.coerceAtLeast(32)
        val safeW = contentWidth.coerceAtLeast(1)
        val safeH = contentHeight.coerceAtLeast(1)
        val pad = (safeCanvas * paddingFraction.coerceIn(0f, 0.4f)).roundToInt()
        val avail = (safeCanvas - pad * 2).coerceAtLeast(1)
        val scale = min(avail.toFloat() / safeW.toFloat(), avail.toFloat() / safeH.toFloat())
        val drawW = max(1, (safeW * scale).roundToInt())
        val drawH = max(1, (safeH * scale).roundToInt())
        val left = (safeCanvas - drawW) / 2
        val top = (safeCanvas - drawH) / 2
        return StickerDrawRect(left = left, top = top, width = drawW, height = drawH)
    }

    fun suggestedStickerFileName(
        baseName: String,
        format: StickerExportFormat,
        timestampSuffix: String = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
    ): String {
        val cleanBase = baseName
            .substringBeforeLast('.', baseName)
            .replace(Regex("[^a-zA-Z0-9_-]+"), "_")
            .trim('_')
            .take(32)
            .ifBlank { "EmreSticker" }
        return "${cleanBase}_sticker_${timestampSuffix}.${format.extension}"
    }

    /**
     * Composes a transparent cutout bitmap into a finished sticker bitmap with optional
     * tight subject crop, white die-cut border, and 512×512 square framing (for WebP).
     */
    fun composeSticker(
        cutout: Bitmap,
        options: CutoutStickerOptions = CutoutStickerOptions()
    ): Bitmap {
        val src = if (cutout.config == Bitmap.Config.ARGB_8888) {
            cutout
        } else {
            cutout.copy(Bitmap.Config.ARGB_8888, false)
        }
        val w = src.width
        val h = src.height
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)
        val alphas = IntArray(w * h) { (pixels[it] ushr 24) and 0xFF }

        val bounds = if (options.trimToSubject) {
            computeAlphaBounds(alphas, w, h) ?: StickerBounds(0, 0, w - 1, h - 1)
        } else {
            StickerBounds(0, 0, w - 1, h - 1)
        }

        val cropped = Bitmap.createBitmap(src, bounds.left, bounds.top, bounds.width, bounds.height)
        if (src !== cutout) src.recycle()

        val forceSquare = options.format == StickerExportFormat.WEBP
        val outlinePx = if (options.whiteOutline) options.outlineWidthPx.coerceIn(2, 40) else 0

        val outBitmap: Bitmap
        val destRect: Rect
        if (forceSquare) {
            val canvasSize = options.squareCanvasPx.coerceIn(128, 1024)
            outBitmap = Bitmap.createBitmap(canvasSize, canvasSize, Bitmap.Config.ARGB_8888)
            val layout = computeSquareStickerLayout(
                contentWidth = cropped.width,
                contentHeight = cropped.height,
                canvasSizePx = canvasSize,
                paddingFraction = if (outlinePx > 0) 0.10f else 0.06f
            )
            destRect = Rect(layout.left, layout.top, layout.left + layout.width, layout.top + layout.height)
        } else {
            val pad = outlinePx + 12
            val outW = cropped.width + pad * 2
            val outH = cropped.height + pad * 2
            outBitmap = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
            destRect = Rect(pad, pad, pad + cropped.width, pad + cropped.height)
        }

        val canvas = Canvas(outBitmap)
        canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)

        val effectiveOutline = if (forceSquare && outlinePx > 0) {
            max(4, (outlinePx * (outBitmap.width / 512f)).roundToInt())
        } else {
            outlinePx
        }

        if (effectiveOutline > 0) {
            val whitePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                colorFilter = PorterDuffColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN)
            }
            val shifted = Rect()
            for (i in 0 until OUTLINE_SAMPLE_ANGLES) {
                val angle = (2.0 * PI * i) / OUTLINE_SAMPLE_ANGLES
                val dx = (cos(angle) * effectiveOutline).roundToInt()
                val dy = (sin(angle) * effectiveOutline).roundToInt()
                shifted.set(
                    destRect.left + dx,
                    destRect.top + dy,
                    destRect.right + dx,
                    destRect.bottom + dy
                )
                canvas.drawBitmap(cropped, null, shifted, whitePaint)
            }
        }

        val subjectPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(cropped, null, destRect, subjectPaint)
        cropped.recycle()
        return outBitmap
    }

    /**
     * Decodes a gallery photo URI (downsampled safely with EXIF orientation applied) and runs
     * Emre's on-device [VideoOnnxCutoutEngine] to produce a transparent subject cutout.
     */
    suspend fun generatePhotoCutoutBitmap(
        context: Context,
        photoUri: Uri,
        maxEdgePx: Int = 1600,
        onStatus: (String) -> Unit = {}
    ): Bitmap {
        val raw = withContext(Dispatchers.IO) { decodeOrientedPhoto(context, photoUri, maxEdgePx) }
        return try {
            VideoOnnxCutoutEngine.removeBackground(context, raw, onStatus)
        } finally {
            if (!raw.isRecycled) raw.recycle()
        }
    }

    /**
     * Saves a composed transparent sticker (PNG or WebP) into `Pictures/Emre/Stickers`.
     */
    suspend fun saveStickerToGallery(
        context: Context,
        sticker: Bitmap,
        format: StickerExportFormat,
        baseName: String = "EmreSticker"
    ): VideoSaveResult = withContext(Dispatchers.IO) {
        val displayName = suggestedStickerFileName(baseName, format)
        val compressFormat = resolveCompressFormat(format)
        val quality = if (format == StickerExportFormat.PNG) 100 else 95

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Images.Media.MIME_TYPE, format.mimeType)
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Emre/Stickers")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val insertedUri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: error("Could not create sticker entry in MediaStore.")
            try {
                resolver.openOutputStream(insertedUri)?.use { out ->
                    check(sticker.compress(compressFormat, quality, out)) {
                        "Failed to encode sticker image."
                    }
                } ?: error("Could not open output stream for sticker.")
                val finalizeValues = ContentValues().apply {
                    put(MediaStore.Images.Media.IS_PENDING, 0)
                }
                resolver.update(insertedUri, finalizeValues, null, null)
                val sizeBytes = runCatching {
                    resolver.openAssetFileDescriptor(insertedUri, "r")?.use { it.length } ?: 0L
                }.getOrDefault(0L)
                VideoSaveResult(uri = insertedUri, displayName = displayName, sizeBytes = sizeBytes)
            } catch (t: Throwable) {
                runCatching { resolver.delete(insertedUri, null, null) }
                throw t
            }
        } else {
            @Suppress("DEPRECATION")
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                "Emre/Stickers"
            ).apply { mkdirs() }
            val outFile = File(dir, displayName)
            FileOutputStream(outFile).use { out ->
                check(sticker.compress(compressFormat, quality, out)) {
                    "Failed to encode sticker image."
                }
            }
            VideoSaveResult(uri = Uri.fromFile(outFile), displayName = displayName, sizeBytes = outFile.length())
        }
    }

    /**
     * Writes the sticker into app cache and launches Android's share sheet for direct sticker sharing.
     */
    suspend fun shareSticker(
        context: Context,
        sticker: Bitmap,
        format: StickerExportFormat,
        baseName: String = "EmreSticker"
    ): Boolean {
        val shareUri = withContext(Dispatchers.IO) {
            val cacheSubdir = File(context.cacheDir, "shared_stickers").apply { mkdirs() }
            // Keep cache tidy
            cacheSubdir.listFiles()?.filter { it.lastModified() < System.currentTimeMillis() - 3_600_000L }
                ?.forEach { runCatching { it.delete() } }

            val file = File(cacheSubdir, suggestedStickerFileName(baseName, format))
            val compressFormat = resolveCompressFormat(format)
            val quality = if (format == StickerExportFormat.PNG) 100 else 95
            FileOutputStream(file).use { out ->
                if (!sticker.compress(compressFormat, quality, out)) return@withContext null
            }
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        } ?: return false

        val intent = Intent(Intent.ACTION_SEND).apply {
            type = format.mimeType
            putExtra(Intent.EXTRA_STREAM, shareUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return runCatching {
            context.startActivity(Intent.createChooser(intent, "Share sticker"))
            true
        }.getOrDefault(false)
    }

    private fun resolveCompressFormat(format: StickerExportFormat): Bitmap.CompressFormat =
        when (format) {
            StickerExportFormat.PNG -> Bitmap.CompressFormat.PNG
            StickerExportFormat.WEBP -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Bitmap.CompressFormat.WEBP_LOSSLESS
            } else {
                @Suppress("DEPRECATION")
                Bitmap.CompressFormat.WEBP
            }
        }

    private fun decodeOrientedPhoto(context: Context, uri: Uri, maxEdgePx: Int): Bitmap {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, boundsOpts)
        } ?: error("Unable to open photo stream.")

        val rawW = boundsOpts.outWidth.coerceAtLeast(1)
        val rawH = boundsOpts.outHeight.coerceAtLeast(1)
        var sampleSize = 1
        while (max(rawW / sampleSize, rawH / sampleSize) > maxEdgePx * 2) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, decodeOpts)
        } ?: error("Unable to decode photo.")

        val orientation = runCatching {
            context.contentResolver.openInputStream(uri)?.use {
                ExifInterface(it).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val matrix = Matrix().apply {
            when (orientation) {
                ExifInterface.ORIENTATION_ROTATE_90 -> postRotate(90f)
                ExifInterface.ORIENTATION_ROTATE_180 -> postRotate(180f)
                ExifInterface.ORIENTATION_ROTATE_270 -> postRotate(270f)
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> postScale(-1f, 1f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> postScale(1f, -1f)
            }
        }
        val longest = max(decoded.width, decoded.height)
        if (longest > maxEdgePx) {
            val scale = maxEdgePx.toFloat() / longest.toFloat()
            matrix.postScale(scale, scale)
        }
        if (matrix.isIdentity) return decoded
        val transformed = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        if (transformed !== decoded) decoded.recycle()
        return transformed
    }
}
