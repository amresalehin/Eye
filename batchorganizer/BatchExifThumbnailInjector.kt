package com.amresalehin.emregallery.studio.batchorganizer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import com.amresalehin.emregallery.studio.metadata.RealExifToolBridge
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Detects and embeds missing EXIF IFD1 thumbnails in JPEG images.
 * Uses Emre's bundled `RealExifToolBridge` (`-ThumbnailImage<=...`) when available,
 * with a pure-Kotlin JPEG APP1/IFD1 fallback that preserves existing EXIF metadata
 * when no IFD1 thumbnail is present.
 */
object BatchExifThumbnailInjector {

    enum class Outcome {
        ADDED,
        ALREADY_PRESENT,
        UNSUPPORTED_FORMAT,
        FAILED
    }

    fun isJpegFile(file: File): Boolean {
        val ext = file.extension.lowercase()
        return ext == "jpg" || ext == "jpeg"
    }

    fun hasExifThumbnail(file: File): Boolean {
        if (!file.isFile || !isJpegFile(file)) return false
        return runCatching { ExifInterface(file.absolutePath).hasThumbnail() }.getOrDefault(false)
    }

    suspend fun addMissingThumbnail(
        context: Context,
        file: File,
        config: BatchThumbnailConfig = BatchThumbnailConfig()
    ): Outcome {
        if (!file.isFile || !isJpegFile(file)) return Outcome.UNSUPPORTED_FORMAT
        if (config.onlyWhenMissing && hasExifThumbnail(file)) return Outcome.ALREADY_PRESENT

        val originalMtime = file.lastModified()
        val thumbBytes = generateOrientedThumbnailBytes(
            file = file,
            maxDimensionPx = config.maxDimensionPx.coerceIn(96, 512),
            quality = config.jpegQuality.coerceIn(50, 95)
        ) ?: return Outcome.FAILED

        // 1. Prefer bundled ExifTool when available (preserves full MakerNotes, XMP, ICC, etc.)
        if (RealExifToolBridge.isAvailable(context)) {
            val tempThumb = File(context.cacheDir, "emre_thumb_${System.nanoTime()}.jpg")
            try {
                tempThumb.writeBytes(thumbBytes)
                val result = RealExifToolBridge.runRawArgs(
                    context = context,
                    args = listOf(
                        "-overwrite_original",
                        "-ThumbnailImage<=${tempThumb.absolutePath}",
                        file.absolutePath
                    )
                )
                if (result.isSuccess) {
                    if (originalMtime > 0L) file.setLastModified(originalMtime)
                    return Outcome.ADDED
                }
            } catch (_: Throwable) {
                // Fall through to pure-Kotlin JPEG APP1/IFD1 injector
            } finally {
                tempThumb.delete()
            }
        }

        // 2. Pure-Kotlin JPEG APP1/IFD1 fallback (safe atomic write)
        val jpegBytes = runCatching { file.readBytes() }.getOrNull() ?: return Outcome.FAILED
        val patched = injectThumbnailIntoJpegBytes(jpegBytes, thumbBytes) ?: return Outcome.FAILED
        val tempOut = File(file.parentFile ?: context.cacheDir, ".${file.name}.thumb.tmp")
        return try {
            tempOut.writeBytes(patched)
            if (tempOut.renameTo(file)) {
                if (originalMtime > 0L) file.setLastModified(originalMtime)
                Outcome.ADDED
            } else {
                file.writeBytes(patched)
                tempOut.delete()
                if (originalMtime > 0L) file.setLastModified(originalMtime)
                Outcome.ADDED
            }
        } catch (_: Throwable) {
            tempOut.delete()
            Outcome.FAILED
        }
    }

    private fun generateOrientedThumbnailBytes(
        file: File,
        maxDimensionPx: Int,
        quality: Int
    ): ByteArray? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val srcW = bounds.outWidth
        val srcH = bounds.outHeight
        if (srcW <= 0 || srcH <= 0) return null

        var sample = 1
        while (srcW / (sample * 2) >= maxDimensionPx && srcH / (sample * 2) >= maxDimensionPx) {
            sample *= 2
        }
        val decoded = BitmapFactory.decodeFile(
            file.absolutePath,
            BitmapFactory.Options().apply { inSampleSize = sample }
        ) ?: return null

        val orientation = runCatching {
            ExifInterface(file.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val scale = minOf(
            maxDimensionPx.toFloat() / decoded.width.coerceAtLeast(1),
            maxDimensionPx.toFloat() / decoded.height.coerceAtLeast(1),
            1f
        )
        val matrix = Matrix().apply {
            postScale(scale, scale)
            when (orientation) {
                ExifInterface.ORIENTATION_ROTATE_90 -> postRotate(90f)
                ExifInterface.ORIENTATION_ROTATE_180 -> postRotate(180f)
                ExifInterface.ORIENTATION_ROTATE_270 -> postRotate(270f)
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> postScale(-1f, 1f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> postScale(1f, -1f)
            }
        }
        val thumb = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        if (thumb !== decoded) decoded.recycle()
        return try {
            ByteArrayOutputStream().use { out ->
                thumb.compress(Bitmap.CompressFormat.JPEG, quality, out)
                out.toByteArray()
            }
        } finally {
            thumb.recycle()
        }
    }

    /**
     * Pure-Kotlin JPEG APP1 EXIF IFD1 injector.
     * - If the JPEG already has an EXIF APP1 segment without an IFD1 thumbnail and total APP1 size <= 65533,
     *   appends IFD1 + thumbnail bytes to the existing TIFF payload and updates IFD0's next-IFD pointer.
     * - If the JPEG has no EXIF APP1 segment at all, inserts a minimal valid EXIF APP1 segment containing
     *   IFD0 + IFD1 + the JPEG thumbnail right after the SOI marker (0xFFD8).
     */
    internal fun injectThumbnailIntoJpegBytes(jpeg: ByteArray, thumbJpeg: ByteArray): ByteArray? {
        if (jpeg.size < 4 || jpeg[0] != 0xFF.toByte() || jpeg[1] != 0xD8.toByte()) return null
        if (thumbJpeg.size < 4 || thumbJpeg.size > 58_000) return null

        var pos = 2
        while (pos + 4 <= jpeg.size && jpeg[pos] == 0xFF.toByte()) {
            val marker = jpeg[pos + 1].toInt() and 0xFF
            if (marker == 0xDA || marker == 0xD9) break
            val segLen = ((jpeg[pos + 2].toInt() and 0xFF) shl 8) or (jpeg[pos + 3].toInt() and 0xFF)
            if (segLen < 2 || pos + 2 + segLen > jpeg.size) break

            if (marker == 0xE1 && segLen >= 16 && isExifHeader(jpeg, pos + 4)) {
                val tiffStart = pos + 10
                val tiffLen = segLen - 8
                val patchedTiff = appendIfd1ToTiff(jpeg.copyOfRange(tiffStart, tiffStart + tiffLen), thumbJpeg)
                    ?: return null
                val newSegLen = 8 + patchedTiff.size
                if (newSegLen > 65_533) return null
                val out = ByteArrayOutputStream(jpeg.size + thumbJpeg.size + 64)
                out.write(jpeg, 0, pos)
                out.write(0xFF)
                out.write(0xE1)
                out.write((newSegLen shr 8) and 0xFF)
                out.write(newSegLen and 0xFF)
                out.write(byteArrayOf('E'.code.toByte(), 'x'.code.toByte(), 'i'.code.toByte(), 'f'.code.toByte(), 0, 0))
                out.write(patchedTiff)
                out.write(jpeg, pos + 2 + segLen, jpeg.size - (pos + 2 + segLen))
                return out.toByteArray()
            }
            pos += 2 + segLen
        }

        val minimalTiff = buildMinimalTiffWithThumbnail(thumbJpeg)
        val segLen = 8 + minimalTiff.size
        if (segLen > 65_533) return null
        val out = ByteArrayOutputStream(jpeg.size + segLen + 4)
        out.write(jpeg, 0, 2)
        out.write(0xFF)
        out.write(0xE1)
        out.write((segLen shr 8) and 0xFF)
        out.write(segLen and 0xFF)
        out.write(byteArrayOf('E'.code.toByte(), 'x'.code.toByte(), 'i'.code.toByte(), 'f'.code.toByte(), 0, 0))
        out.write(minimalTiff)
        out.write(jpeg, 2, jpeg.size - 2)
        return out.toByteArray()
    }

    private fun isExifHeader(data: ByteArray, offset: Int): Boolean {
        return offset + 6 <= data.size &&
            data[offset] == 'E'.code.toByte() &&
            data[offset + 1] == 'x'.code.toByte() &&
            data[offset + 2] == 'i'.code.toByte() &&
            data[offset + 3] == 'f'.code.toByte() &&
            data[offset + 4] == 0.toByte() &&
            data[offset + 5] == 0.toByte()
    }

    private fun appendIfd1ToTiff(tiff: ByteArray, thumbJpeg: ByteArray): ByteArray? {
        if (tiff.size < 14) return null
        val order = when {
            tiff[0] == 'I'.code.toByte() && tiff[1] == 'I'.code.toByte() -> ByteOrder.LITTLE_ENDIAN
            tiff[0] == 'M'.code.toByte() && tiff[1] == 'M'.code.toByte() -> ByteOrder.BIG_ENDIAN
            else -> return null
        }
        val buf = ByteBuffer.wrap(tiff).order(order)
        val magic = buf.getShort(2).toInt() and 0xFFFF
        if (magic != 42) return null
        val ifd0Offset = buf.getInt(4)
        if (ifd0Offset < 8 || ifd0Offset + 2 > tiff.size) return null
        val entryCount = buf.getShort(ifd0Offset).toInt() and 0xFFFF
        val nextIfdPos = ifd0Offset + 2 + (entryCount * 12)
        if (nextIfdPos + 4 > tiff.size) return null

        val pad = if (tiff.size % 2 == 0) 0 else 1
        val ifd1Offset = tiff.size + pad
        val thumbOffset = ifd1Offset + 42

        val patched = ByteArray(thumbOffset + thumbJpeg.size)
        System.arraycopy(tiff, 0, patched, 0, tiff.size)
        val outBuf = ByteBuffer.wrap(patched).order(order)
        outBuf.putInt(nextIfdPos, ifd1Offset)

        outBuf.putShort(ifd1Offset, 3.toShort())
        var entryPos = ifd1Offset + 2
        writeIfdEntry(outBuf, entryPos, 0x0103, 3, 1, 6, order)
        entryPos += 12
        writeIfdEntry(outBuf, entryPos, 0x0201, 4, 1, thumbOffset, order)
        entryPos += 12
        writeIfdEntry(outBuf, entryPos, 0x0202, 4, 1, thumbJpeg.size, order)
        entryPos += 12
        outBuf.putInt(entryPos, 0)

        System.arraycopy(thumbJpeg, 0, patched, thumbOffset, thumbJpeg.size)
        return patched
    }

    private fun buildMinimalTiffWithThumbnail(thumbJpeg: ByteArray): ByteArray {
        val order = ByteOrder.BIG_ENDIAN
        val ifd0Offset = 8
        val ifd1Offset = 26
        val thumbOffset = 68
        val out = ByteArray(thumbOffset + thumbJpeg.size)
        val buf = ByteBuffer.wrap(out).order(order)
        out[0] = 'M'.code.toByte()
        out[1] = 'M'.code.toByte()
        buf.putShort(2, 42.toShort())
        buf.putInt(4, ifd0Offset)

        buf.putShort(ifd0Offset, 1.toShort())
        writeIfdEntry(buf, ifd0Offset + 2, 0x0112, 3, 1, 1, order)
        buf.putInt(ifd0Offset + 14, ifd1Offset)

        buf.putShort(ifd1Offset, 3.toShort())
        writeIfdEntry(buf, ifd1Offset + 2, 0x0103, 3, 1, 6, order)
        writeIfdEntry(buf, ifd1Offset + 14, 0x0201, 4, 1, thumbOffset, order)
        writeIfdEntry(buf, ifd1Offset + 26, 0x0202, 4, 1, thumbJpeg.size, order)
        buf.putInt(ifd1Offset + 38, 0)

        System.arraycopy(thumbJpeg, 0, out, thumbOffset, thumbJpeg.size)
        return out
    }

    private fun writeIfdEntry(
        buf: ByteBuffer,
        offset: Int,
        tag: Int,
        type: Int,
        count: Int,
        value: Int,
        order: ByteOrder
    ) {
        buf.putShort(offset, tag.toShort())
        buf.putShort(offset + 2, type.toShort())
        buf.putInt(offset + 4, count)
        if (type == 3 && count == 1 && order == ByteOrder.BIG_ENDIAN) {
            buf.putShort(offset + 8, value.toShort())
            buf.putShort(offset + 10, 0.toShort())
        } else {
            buf.putInt(offset + 8, value)
        }
    }
}
