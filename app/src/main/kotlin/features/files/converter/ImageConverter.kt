package com.amresalehin.emregallery.files.converter

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.roundToInt
import com.amresalehin.emregallery.files.disktree.*
import com.amresalehin.emregallery.files.duplicates.*

/**
 * Image decoding, EXIF-aware transforms, compressed encoding (JPG/PNG/WebP/BMP/ICO),
 * and bitmap-to-PDF rendering.
 */
internal object ImageFileConverter {

    // -------------------------------------------------------------------------
    // 1. Image Pipeline
    // -------------------------------------------------------------------------

    internal fun decodeBitmap(file: File): Bitmap {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val decoded = runCatching {
                val source = ImageDecoder.createSource(file)
                ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    decoder.isMutableRequired = true
                }
            }.getOrNull()
            if (decoded != null) return decoded
        }

        val raw = BitmapFactory.decodeFile(file.absolutePath)
            ?: throw IllegalStateException("Could not decode image: ${file.name}")

        // Apply EXIF orientation on API < 28
        val orientation = runCatching {
            ExifInterface(file.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            else -> return raw
        }
        val rotated = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
        if (rotated !== raw) raw.recycle()
        return rotated
    }

    internal fun transformBitmap(input: Bitmap, options: ConversionOptions): Bitmap {
        var current = input

        // Resize by maxDimensionPx or scalePercent
        val targetW: Int
        val targetH: Int
        if (options.maxDimensionPx > 0 && max(current.width, current.height) > options.maxDimensionPx) {
            val ratio = options.maxDimensionPx.toFloat() / max(current.width, current.height).toFloat()
            targetW = (current.width * ratio).roundToInt().coerceAtLeast(1)
            targetH = (current.height * ratio).roundToInt().coerceAtLeast(1)
        } else if (options.scalePercent != 100 && options.scalePercent in 10..200) {
            val ratio = options.scalePercent / 100f
            targetW = (current.width * ratio).roundToInt().coerceAtLeast(1)
            targetH = (current.height * ratio).roundToInt().coerceAtLeast(1)
        } else {
            targetW = current.width
            targetH = current.height
        }

        if (targetW != current.width || targetH != current.height) {
            val scaled = Bitmap.createScaledBitmap(current, targetW, targetH, true)
            if (scaled !== current) current.recycle()
            current = scaled
        }

        // Rotate / Flip
        val normRot = ((options.rotateDegrees % 360) + 360) % 360
        if (normRot != 0 || options.flipHorizontal || options.flipVertical) {
            val matrix = Matrix()
            if (normRot != 0) matrix.postRotate(normRot.toFloat())
            val sx = if (options.flipHorizontal) -1f else 1f
            val sy = if (options.flipVertical) -1f else 1f
            if (sx != 1f || sy != 1f) matrix.postScale(sx, sy)
            val transformed = Bitmap.createBitmap(current, 0, 0, current.width, current.height, matrix, true)
            if (transformed !== current) current.recycle()
            current = transformed
        }

        // Grayscale
        if (options.grayscale) {
            val gray = Bitmap.createBitmap(current.width, current.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(gray)
            val paint = Paint().apply {
                colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
            }
            canvas.drawBitmap(current, 0f, 0f, paint)
            current.recycle()
            current = gray
        }

        return current
    }

    internal fun convertImageFile(source: File, outDir: File, options: ConversionOptions): List<File> {
        val raw = decodeBitmap(source)
        val bitmap = transformBitmap(raw, options)
        val base = FileConverterFormatRegistry.baseNameWithoutExt(source)
        try {
            return when (options.targetFormat) {
                ConvertFormat.JPG -> {
                    val out = FileConverterFormatRegistry.buildOutputFile(outDir, base, "jpg", options)
                    writeBitmapCompressed(bitmap, out, Bitmap.CompressFormat.JPEG, options.quality)
                    if (!options.stripMetadata) copyBasicExif(source, out)
                    listOf(out)
                }
                ConvertFormat.PNG -> {
                    val out = FileConverterFormatRegistry.buildOutputFile(outDir, base, "png", options)
                    writeBitmapCompressed(bitmap, out, Bitmap.CompressFormat.PNG, 100)
                    listOf(out)
                }
                ConvertFormat.WEBP -> {
                    val out = FileConverterFormatRegistry.buildOutputFile(outDir, base, "webp", options)
                    val fmt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        Bitmap.CompressFormat.WEBP_LOSSY
                    } else {
                        @Suppress("DEPRECATION")
                        Bitmap.CompressFormat.WEBP
                    }
                    writeBitmapCompressed(bitmap, out, fmt, options.quality)
                    listOf(out)
                }
                ConvertFormat.WEBP_LOSSLESS -> {
                    val out = FileConverterFormatRegistry.buildOutputFile(outDir, base, "webp", options)
                    val fmt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        Bitmap.CompressFormat.WEBP_LOSSLESS
                    } else {
                        @Suppress("DEPRECATION")
                        Bitmap.CompressFormat.WEBP
                    }
                    writeBitmapCompressed(bitmap, out, fmt, 100)
                    listOf(out)
                }
                ConvertFormat.BMP -> {
                    val out = FileConverterFormatRegistry.buildOutputFile(outDir, base, "bmp", options)
                    encodeBmp(bitmap, out)
                    listOf(out)
                }
                ConvertFormat.ICO -> {
                    val out = FileConverterFormatRegistry.buildOutputFile(outDir, base, "ico", options)
                    encodeIco(bitmap, out)
                    listOf(out)
                }
                ConvertFormat.PDF -> {
                    val out = FileConverterFormatRegistry.buildOutputFile(outDir, base, "pdf", options)
                    writeBitmapsToPdf(listOf(bitmap), out)
                    listOf(out)
                }
                else -> throw IllegalArgumentException("Cannot convert image to ${options.targetFormat.label}")
            }
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    internal fun writeBitmapCompressed(bitmap: Bitmap, outFile: File, format: Bitmap.CompressFormat, quality: Int) {
        val safeQuality = quality.coerceIn(10, 100)
        // For JPEG, flatten transparency onto white background so transparent PNGs don't turn black
        val toWrite = if (format == Bitmap.CompressFormat.JPEG && bitmap.hasAlpha()) {
            val flattened = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(flattened)
            canvas.drawColor(Color.WHITE)
            canvas.drawBitmap(bitmap, 0f, 0f, null)
            flattened
        } else {
            bitmap
        }
        try {
            BufferedOutputStream(FileOutputStream(outFile), 64 * 1024).use { bos ->
                if (!toWrite.compress(format, safeQuality, bos)) {
                    throw IllegalStateException("Bitmap compression failed")
                }
            }
        } finally {
            if (toWrite !== bitmap) toWrite.recycle()
        }
    }

    private fun copyBasicExif(source: File, destJpg: File) {
        runCatching {
            val srcExif = ExifInterface(source.absolutePath)
            val dstExif = ExifInterface(destJpg.absolutePath)
            val tags = listOf(
                ExifInterface.TAG_DATETIME_ORIGINAL,
                ExifInterface.TAG_DATETIME,
                ExifInterface.TAG_MAKE,
                ExifInterface.TAG_MODEL,
                ExifInterface.TAG_GPS_LATITUDE,
                ExifInterface.TAG_GPS_LATITUDE_REF,
                ExifInterface.TAG_GPS_LONGITUDE,
                ExifInterface.TAG_GPS_LONGITUDE_REF
            )
            var copiedAny = false
            for (tag in tags) {
                val value = srcExif.getAttribute(tag)
                if (!value.isNullOrBlank()) {
                    dstExif.setAttribute(tag, value)
                    copiedAny = true
                }
            }
            if (copiedAny) dstExif.saveAttributes()
        }
    }

    /**
     * Pure-Kotlin 24-bit uncompressed BMP encoder (fast row-buffered writer).
     */
    internal fun encodeBmp(bitmap: Bitmap, outFile: File) {
        val w = bitmap.width
        val h = bitmap.height
        val rowStride = (w * 3 + 3) and 3.inv()
        val pixelDataSize = rowStride * h
        val fileSize = 54 + pixelDataSize

        val header = ByteBuffer.allocate(54).order(ByteOrder.LITTLE_ENDIAN).apply {
            // BITMAPFILEHEADER (14 bytes)
            put('B'.code.toByte())
            put('M'.code.toByte())
            putInt(fileSize)
            putShort(0)
            putShort(0)
            putInt(54)
            // BITMAPINFOHEADER (40 bytes)
            putInt(40)
            putInt(w)
            putInt(h)
            putShort(1)
            putShort(24)
            putInt(0)
            putInt(pixelDataSize)
            putInt(2835) // 72 DPI
            putInt(2835)
            putInt(0)
            putInt(0)
        }

        val pixels = IntArray(w)
        val rowBytes = ByteArray(rowStride)
        BufferedOutputStream(FileOutputStream(outFile), 64 * 1024).use { out ->
            out.write(header.array())
            for (y in h - 1 downTo 0) {
                bitmap.getPixels(pixels, 0, w, 0, y, w, 1)
                var pos = 0
                for (x in 0 until w) {
                    val px = pixels[x]
                    rowBytes[pos++] = (px and 0xFF).toByte()          // B
                    rowBytes[pos++] = ((px shr 8) and 0xFF).toByte()  // G
                    rowBytes[pos++] = ((px shr 16) and 0xFF).toByte() // R
                }
                while (pos < rowStride) rowBytes[pos++] = 0
                out.write(rowBytes)
            }
        }
    }

    /**
     * Pure-Kotlin Windows `.ico` encoder using PNG-in-ICO payload (up to 256×256).
     */
    internal fun encodeIco(bitmap: Bitmap, outFile: File) {
        val maxDim = max(bitmap.width, bitmap.height)
        val iconBmp = if (maxDim > 256) {
            val ratio = 256f / maxDim.toFloat()
            Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * ratio).roundToInt().coerceIn(1, 256),
                (bitmap.height * ratio).roundToInt().coerceIn(1, 256),
                true
            )
        } else {
            bitmap
        }
        try {
            val pngBuf = ByteArrayOutputStream()
            iconBmp.compress(Bitmap.CompressFormat.PNG, 100, pngBuf)
            val pngBytes = pngBuf.toByteArray()

            val header = ByteBuffer.allocate(22).order(ByteOrder.LITTLE_ENDIAN).apply {
                // ICONDIR (6 bytes)
                putShort(0)
                putShort(1) // ICO type
                putShort(1) // 1 image
                // ICONDIRENTRY (16 bytes)
                put(if (iconBmp.width >= 256) 0.toByte() else iconBmp.width.toByte())
                put(if (iconBmp.height >= 256) 0.toByte() else iconBmp.height.toByte())
                put(0) // color palette
                put(0) // reserved
                putShort(1) // color planes
                putShort(32) // bpp
                putInt(pngBytes.size)
                putInt(22) // offset
            }
            BufferedOutputStream(FileOutputStream(outFile)).use { out ->
                out.write(header.array())
                out.write(pngBytes)
            }
        } finally {
            if (iconBmp !== bitmap) iconBmp.recycle()
        }
    }

    private fun writeBitmapsToPdf(bitmaps: List<Bitmap>, outFile: File) {
        val doc = PdfDocument()
        try {
            bitmaps.forEachIndexed { idx, bmp ->
                val pageInfo = PdfDocument.PageInfo.Builder(bmp.width, bmp.height, idx + 1).create()
                val page = doc.startPage(pageInfo)
                page.canvas.drawColor(Color.WHITE)
                page.canvas.drawBitmap(bmp, 0f, 0f, null)
                doc.finishPage(page)
            }
            BufferedOutputStream(FileOutputStream(outFile), 64 * 1024).use { bos ->
                doc.writeTo(bos)
            }
        } finally {
            doc.close()
        }
    }
}
