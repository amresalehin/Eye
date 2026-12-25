package com.amresalehin.emregallery.studio.metadata

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import com.amresalehin.emregallery.core.catalog.MediaItem
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream

/**
 * Creates a privacy-scrubbed temporary copy of an image for sharing without leaking
 * GPS coordinates, camera serial numbers, owner name, software, XMP/IPTC metadata,
 * or embedded thumbnails, while preserving image pixels, orientation, and ICC color
 * profile (and optionally copyright/date).
 */
object MetadataPrivacyScrubber {

    data class ScrubOptions(
        val stripGps: Boolean = true,
        val stripCameraIdentifiers: Boolean = true,
        val stripDates: Boolean = false,
        val preserveCopyright: Boolean = true
    )

    private val WRITABLE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp")

    private val XMP_APP1_HEADER = "http://ns.adobe.com/xap/1.0/\u0000".toByteArray(Charsets.ISO_8859_1)
    private val XMP_EXT_APP1_HEADER = "http://ns.adobe.com/xmp/extension/\u0000".toByteArray(Charsets.ISO_8859_1)

    private val GPS_TAGS = listOf(
        ExifInterface.TAG_GPS_LATITUDE,
        ExifInterface.TAG_GPS_LATITUDE_REF,
        ExifInterface.TAG_GPS_LONGITUDE,
        ExifInterface.TAG_GPS_LONGITUDE_REF,
        ExifInterface.TAG_GPS_ALTITUDE,
        ExifInterface.TAG_GPS_ALTITUDE_REF,
        ExifInterface.TAG_GPS_TIMESTAMP,
        ExifInterface.TAG_GPS_DATESTAMP,
        ExifInterface.TAG_GPS_PROCESSING_METHOD,
        ExifInterface.TAG_GPS_AREA_INFORMATION,
        ExifInterface.TAG_GPS_IMG_DIRECTION,
        ExifInterface.TAG_GPS_IMG_DIRECTION_REF,
        ExifInterface.TAG_GPS_SPEED,
        ExifInterface.TAG_GPS_SPEED_REF,
        ExifInterface.TAG_GPS_DEST_LATITUDE,
        ExifInterface.TAG_GPS_DEST_LONGITUDE
    )

    private val CAMERA_ID_TAGS = listOf(
        ExifInterface.TAG_MAKE,
        ExifInterface.TAG_MODEL,
        ExifInterface.TAG_LENS_MAKE,
        ExifInterface.TAG_LENS_MODEL,
        ExifInterface.TAG_LENS_SERIAL_NUMBER,
        ExifInterface.TAG_BODY_SERIAL_NUMBER,
        ExifInterface.TAG_CAMERA_OWNER_NAME,
        ExifInterface.TAG_SOFTWARE,
        ExifInterface.TAG_MAKER_NOTE,
        ExifInterface.TAG_USER_COMMENT,
        ExifInterface.TAG_ARTIST,
        ExifInterface.TAG_IMAGE_UNIQUE_ID
    )

    private val DATE_TAGS = listOf(
        ExifInterface.TAG_DATETIME,
        ExifInterface.TAG_DATETIME_ORIGINAL,
        ExifInterface.TAG_DATETIME_DIGITIZED,
        "OffsetTime",
        "OffsetTimeOriginal",
        "OffsetTimeDigitized",
        ExifInterface.TAG_SUBSEC_TIME,
        ExifInterface.TAG_SUBSEC_TIME_ORIGINAL,
        ExifInterface.TAG_SUBSEC_TIME_DIGITIZED
    )

    private val THUMBNAIL_TAGS = listOf(
        ExifInterface.TAG_JPEG_INTERCHANGE_FORMAT,
        ExifInterface.TAG_JPEG_INTERCHANGE_FORMAT_LENGTH,
        ExifInterface.TAG_THUMBNAIL_IMAGE_LENGTH,
        ExifInterface.TAG_THUMBNAIL_IMAGE_WIDTH,
        ExifInterface.TAG_THUMBNAIL_ORIENTATION
    )

    /**
     * Copies [item] to `cacheDir/privacy_share/`, strips selected EXIF, XMP, IPTC,
     * comment, and thumbnail metadata losslessly, and returns a shareable FileProvider `Uri`
     * (or null if the format isn't supported).
     */
    fun createScrubbedShareUri(
        context: Context,
        item: MediaItem,
        options: ScrubOptions = ScrubOptions()
    ): Uri? {
        if (item.isVideo) return null
        val ext = item.name.substringAfterLast('.', "jpg").lowercase()
        if (ext !in WRITABLE_EXTENSIONS) return null

        val shareDir = File(context.cacheDir, "privacy_share").apply { mkdirs() }
        // Sweep stale temp files older than 6 hours
        val cutoff = System.currentTimeMillis() - 6 * 3600_000L
        shareDir.listFiles()?.filter { it.lastModified() < cutoff }?.forEach { runCatching { it.delete() } }

        val safeName = item.name.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val outFile = File(shareDir, "${System.currentTimeMillis()}_$safeName")

        return runCatching {
            val stream = context.contentResolver.openInputStream(Uri.parse(item.uri))
                ?: throw IllegalStateException("Cannot open input stream for ${item.name}")
            stream.use { input ->
                FileOutputStream(outFile).use { output ->
                    input.copyTo(output)
                }
            }

            val exif = ExifInterface(outFile.absolutePath)
            val preservedOrientation = exif.getAttribute(ExifInterface.TAG_ORIENTATION)
            val preservedCopyright = if (options.preserveCopyright) exif.getAttribute(ExifInterface.TAG_COPYRIGHT) else null

            if (options.stripGps) {
                GPS_TAGS.forEach { exif.setAttribute(it, null) }
            }
            if (options.stripCameraIdentifiers) {
                CAMERA_ID_TAGS.forEach { exif.setAttribute(it, null) }
            }
            if (options.stripDates) {
                DATE_TAGS.forEach { exif.setAttribute(it, null) }
            }
            THUMBNAIL_TAGS.forEach { exif.setAttribute(it, null) }
            exif.setAttribute(ExifInterface.TAG_XMP, null)

            if (!options.preserveCopyright) {
                exif.setAttribute(ExifInterface.TAG_COPYRIGHT, null)
            } else if (!preservedCopyright.isNullOrBlank()) {
                exif.setAttribute(ExifInterface.TAG_COPYRIGHT, preservedCopyright)
            }
            if (!preservedOrientation.isNullOrBlank()) {
                exif.setAttribute(ExifInterface.TAG_ORIENTATION, preservedOrientation)
            }
            exif.saveAttributes()

            when (ext) {
                "jpg", "jpeg" -> stripJpegNonExifMetadata(outFile)
                "png" -> stripPngTextMetadata(outFile, options.preserveCopyright)
                "webp" -> stripWebpXmpChunk(outFile)
            }

            FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                outFile
            )
        }.onFailure {
            runCatching { outFile.delete() }
        }.getOrNull()
    }

    /**
     * Strips JPEG APP1 XMP/XMP-extension segments, APP13 (IPTC/Photoshop) segments,
     * and COM comment segments while preserving SOI, APP0/JFIF, scrubbed APP1 EXIF,
     * APP2/ICC, quantization/Huffman tables, SOF, SOS image data, and EOI.
     */
    internal fun stripJpegNonExifMetadataBytes(bytes: ByteArray): ByteArray? {
        if (bytes.size < 4 ||
            (bytes[0].toInt() and 0xFF) != 0xFF ||
            (bytes[1].toInt() and 0xFF) != 0xD8
        ) {
            return null
        }

        val out = ByteArrayOutputStream(bytes.size)
        out.write(bytes, 0, 2) // SOI
        var offset = 2
        var modified = false

        while (offset < bytes.size) {
            if ((bytes[offset].toInt() and 0xFF) != 0xFF) {
                out.write(bytes, offset, bytes.size - offset)
                break
            }
            val markerStart = offset
            while (offset < bytes.size && (bytes[offset].toInt() and 0xFF) == 0xFF) {
                offset++
            }
            if (offset >= bytes.size) {
                out.write(bytes, markerStart, bytes.size - markerStart)
                break
            }
            val marker = bytes[offset].toInt() and 0xFF
            offset++

            // SOS (0xDA) or EOI (0xD9): copy remainder of stream verbatim
            if (marker == 0xDA || marker == 0xD9) {
                out.write(bytes, markerStart, bytes.size - markerStart)
                break
            }
            // Standalone markers without length field (TEM / RST0..RST7)
            if (marker == 0x01 || marker in 0xD0..0xD7) {
                out.write(bytes, markerStart, offset - markerStart)
                continue
            }
            if (offset + 2 > bytes.size) {
                out.write(bytes, markerStart, bytes.size - markerStart)
                break
            }
            val segLen = ((bytes[offset].toInt() and 0xFF) shl 8) or (bytes[offset + 1].toInt() and 0xFF)
            if (segLen < 2 || segLen > bytes.size - offset) {
                out.write(bytes, markerStart, bytes.size - markerStart)
                break
            }
            val payloadStart = offset + 2
            val segEnd = offset + segLen
            val shouldStrip = when (marker) {
                0xED -> true // APP13 (IPTC / Photoshop 8BIM)
                0xFE -> true // COM (Comment)
                0xE1 -> matchesPrefix(bytes, payloadStart, segEnd, XMP_APP1_HEADER) ||
                    matchesPrefix(bytes, payloadStart, segEnd, XMP_EXT_APP1_HEADER)
                else -> false
            }
            if (shouldStrip) {
                modified = true
            } else {
                out.write(bytes, markerStart, segEnd - markerStart)
            }
            offset = segEnd
        }

        return if (modified) out.toByteArray() else null
    }

    private fun stripJpegNonExifMetadata(file: File) {
        val original = file.readBytes()
        val stripped = stripJpegNonExifMetadataBytes(original) ?: return
        file.writeBytes(stripped)
    }

    /**
     * Strips PNG `iTXt`, `tEXt`, and `zTXt` metadata chunks (such as `XML:com.adobe.xmp`,
     * `Raw profile type exif/iptc/xmp`, comments, software, creation time) while preserving
     * critical chunks and color/pixel chunks (`iCCP`, `sRGB`, `gAMA`, `pHYs`, etc.).
     */
    internal fun stripPngTextMetadataBytes(bytes: ByteArray, preserveCopyright: Boolean = true): ByteArray? {
        if (bytes.size < 8 ||
            bytes[0] != 0x89.toByte() ||
            bytes[1] != 'P'.code.toByte() ||
            bytes[2] != 'N'.code.toByte() ||
            bytes[3] != 'G'.code.toByte()
        ) {
            return null
        }

        val out = ByteArrayOutputStream(bytes.size)
        out.write(bytes, 0, 8)
        var offset = 8
        var modified = false

        while (offset + 12 <= bytes.size) {
            val chunkLen = ((bytes[offset].toInt() and 0xFF) shl 24) or
                ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
                ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
                (bytes[offset + 3].toInt() and 0xFF)
            if (chunkLen < 0 || chunkLen > bytes.size - offset - 12) {
                return null
            }
            val type = String(bytes, offset + 4, 4, Charsets.ISO_8859_1)
            val totalChunkBytes = 12 + chunkLen
            val dataStart = offset + 8

            val shouldStrip = if (type == "iTXt" || type == "tEXt" || type == "zTXt") {
                val keyword = extractPngTextKeyword(bytes, dataStart, chunkLen)
                !(preserveCopyright && keyword.equals("Copyright", ignoreCase = true))
            } else {
                false
            }

            if (shouldStrip) {
                modified = true
            } else {
                out.write(bytes, offset, totalChunkBytes)
            }

            offset += totalChunkBytes
            if (type == "IEND") break
        }

        return if (modified) out.toByteArray() else null
    }

    private fun stripPngTextMetadata(file: File, preserveCopyright: Boolean) {
        val original = file.readBytes()
        val stripped = stripPngTextMetadataBytes(original, preserveCopyright) ?: return
        file.writeBytes(stripped)
    }

    private fun extractPngTextKeyword(bytes: ByteArray, dataStart: Int, chunkLen: Int): String {
        val maxScan = minOf(chunkLen, 80)
        var end = dataStart
        val limit = dataStart + maxScan
        while (end < limit && bytes[end] != 0.toByte()) {
            end++
        }
        return String(bytes, dataStart, end - dataStart, Charsets.ISO_8859_1)
    }

    /**
     * Strips the `XMP ` RIFF chunk from a WebP container, updating the RIFF file size header
     * and clearing the VP8X XMP feature flag bit if present.
     */
    internal fun stripWebpXmpChunkBytes(bytes: ByteArray): ByteArray? {
        if (bytes.size < 12 ||
            bytes[0] != 'R'.code.toByte() ||
            bytes[1] != 'I'.code.toByte() ||
            bytes[2] != 'F'.code.toByte() ||
            bytes[3] != 'F'.code.toByte() ||
            bytes[8] != 'W'.code.toByte() ||
            bytes[9] != 'E'.code.toByte() ||
            bytes[10] != 'B'.code.toByte() ||
            bytes[11] != 'P'.code.toByte()
        ) {
            return null
        }

        val out = ByteArrayOutputStream(bytes.size)
        out.write(bytes, 0, 12)
        var offset = 12
        var modified = false

        while (offset + 8 <= bytes.size) {
            val fourCc = String(bytes, offset, 4, Charsets.ISO_8859_1)
            val chunkSize = (bytes[offset + 4].toInt() and 0xFF) or
                ((bytes[offset + 5].toInt() and 0xFF) shl 8) or
                ((bytes[offset + 6].toInt() and 0xFF) shl 16) or
                ((bytes[offset + 7].toInt() and 0xFF) shl 24)
            val dataStart = offset + 8
            if (chunkSize < 0 || chunkSize > bytes.size - dataStart) {
                return null
            }
            val pad = chunkSize and 1
            val paddedDataLen = if (pad == 1 && chunkSize <= bytes.size - dataStart - 1) chunkSize + 1 else chunkSize
            val totalChunkBytes = 8 + paddedDataLen

            if (fourCc == "XMP ") {
                modified = true
            } else {
                out.write(bytes, offset, totalChunkBytes)
            }
            offset += totalChunkBytes
        }

        if (!modified) return null
        val result = out.toByteArray()
        if (result.size < 12) return null

        val riffSize = result.size - 8
        result[4] = (riffSize and 0xFF).toByte()
        result[5] = ((riffSize ushr 8) and 0xFF).toByte()
        result[6] = ((riffSize ushr 16) and 0xFF).toByte()
        result[7] = ((riffSize ushr 24) and 0xFF).toByte()

        // If a VP8X extended header chunk is present at offset 12, clear its XMP flag (bit 2, 0x04)
        if (result.size >= 21 &&
            result[12] == 'V'.code.toByte() &&
            result[13] == 'P'.code.toByte() &&
            result[14] == '8'.code.toByte() &&
            result[15] == 'X'.code.toByte()
        ) {
            result[20] = (result[20].toInt() and 0x04.inv()).toByte()
        }

        return result
    }

    private fun stripWebpXmpChunk(file: File) {
        val original = file.readBytes()
        val stripped = stripWebpXmpChunkBytes(original) ?: return
        file.writeBytes(stripped)
    }

    private fun matchesPrefix(bytes: ByteArray, start: Int, end: Int, prefix: ByteArray): Boolean {
        if (end - start < prefix.size) return false
        for (i in prefix.indices) {
            if (bytes[start + i] != prefix[i]) return false
        }
        return true
    }
}
