package com.amresalehin.emregallery.metadata

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import com.amresalehin.emregallery.data.MediaItem
import java.io.File
import java.io.FileOutputStream

/**
 * Creates a privacy-scrubbed temporary copy of an image for sharing without leaking
 * GPS coordinates, camera serial numbers, owner name, software, or embedded thumbnails,
 * while preserving image pixels, orientation, and ICC color profile (and optionally copyright/date).
 */
object MetadataPrivacyScrubber {

    data class ScrubOptions(
        val stripGps: Boolean = true,
        val stripCameraIdentifiers: Boolean = true,
        val stripDates: Boolean = false,
        val preserveCopyright: Boolean = true
    )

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

    /**
     * Copies [item] to `cacheDir/privacy_share/`, strips selected EXIF tags losslessly,
     * and returns a shareable FileProvider `Uri` (or null if the format isn't supported).
     */
    fun createScrubbedShareUri(
        context: Context,
        item: MediaItem,
        options: ScrubOptions = ScrubOptions()
    ): Uri? {
        if (item.isVideo) return null
        val ext = item.name.substringAfterLast('.', "jpg").lowercase()
        if (ext !in setOf("jpg", "jpeg", "png", "webp", "dng")) return null

        val shareDir = File(context.cacheDir, "privacy_share").apply { mkdirs() }
        // Sweep stale temp files older than 6 hours
        val cutoff = System.currentTimeMillis() - 6 * 3600_000L
        shareDir.listFiles()?.filter { it.lastModified() < cutoff }?.forEach { runCatching { it.delete() } }

        val safeName = item.name.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val outFile = File(shareDir, "${System.currentTimeMillis()}_$safeName")

        return runCatching {
            context.contentResolver.openInputStream(Uri.parse(item.uri))?.use { input ->
                FileOutputStream(outFile).use { output ->
                    input.copyTo(output)
                }
            } ?: return null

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
            if (!options.preserveCopyright) {
                exif.setAttribute(ExifInterface.TAG_COPYRIGHT, null)
            } else if (!preservedCopyright.isNullOrBlank()) {
                exif.setAttribute(ExifInterface.TAG_COPYRIGHT, preservedCopyright)
            }
            if (!preservedOrientation.isNullOrBlank()) {
                exif.setAttribute(ExifInterface.TAG_ORIENTATION, preservedOrientation)
            }
            exif.saveAttributes()

            FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                outFile
            )
        }.getOrNull()
    }
}
