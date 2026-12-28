package com.amresalehin.emregallery.studio.batchorganizer

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Low-level local file & media mutation primitives: EXIF/date/GPS editing,
 * WebP/JPEG image optimization, collision resolution, and FileChannel copy/move.
 */
object BatchMediaMutator {

    internal fun applyExifEditToFile(file: File, cfg: BatchExifEditConfig): Boolean {
        if (file.extension.lowercase(Locale.ROOT) !in BatchOrganizerConstants.EXIF_WRITABLE_EXTENSIONS) return false
        val origMtime = file.lastModified()
        return runCatching {
            val exif = ExifInterface(file.absolutePath)
            var changed = false
            cfg.make?.let { exif.setAttribute(ExifInterface.TAG_MAKE, it); changed = true }
            cfg.model?.let { exif.setAttribute(ExifInterface.TAG_MODEL, it); changed = true }
            cfg.artist?.let { exif.setAttribute(ExifInterface.TAG_ARTIST, it); changed = true }
            cfg.copyright?.let { exif.setAttribute(ExifInterface.TAG_COPYRIGHT, it); changed = true }
            cfg.description?.let { exif.setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, it); changed = true }
            cfg.software?.let { exif.setAttribute(ExifInterface.TAG_SOFTWARE, it); changed = true }
            cfg.orientation?.let { exif.setAttribute(ExifInterface.TAG_ORIENTATION, it.toString()); changed = true }
            if (cfg.clearGps) {
                exif.setAttribute(ExifInterface.TAG_GPS_LATITUDE, null)
                exif.setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, null)
                exif.setAttribute(ExifInterface.TAG_GPS_LONGITUDE, null)
                exif.setAttribute(ExifInterface.TAG_GPS_LONGITUDE_REF, null)
                exif.setAttribute(ExifInterface.TAG_GPS_ALTITUDE, null)
                exif.setAttribute(ExifInterface.TAG_GPS_ALTITUDE_REF, null)
                changed = true
            } else if (cfg.latitude != null && cfg.longitude != null) {
                exif.setLatLong(cfg.latitude, cfg.longitude)
                cfg.altitude?.let { exif.setAltitude(it) }
                changed = true
            }
            if (!changed) return false
            exif.saveAttributes()
            if (cfg.preserveFileModifiedDate && origMtime > 0L) {
                file.setLastModified(origMtime)
            }
            true
        }.getOrDefault(false)
    }

    internal fun writeDateToFile(
        file: File,
        epochMillis: Long,
        writeExif: Boolean,
        writeMtime: Boolean
    ): Boolean {
        val origMtime = file.lastModified()
        var ok = false
        if (writeExif && file.extension.lowercase(Locale.ROOT) in BatchOrganizerConstants.EXIF_WRITABLE_EXTENSIONS) {
            val exifDate = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).format(Date(epochMillis))
            val wroteExif = runCatching {
                val exif = ExifInterface(file.absolutePath)
                exif.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, exifDate)
                exif.setAttribute(ExifInterface.TAG_DATETIME_DIGITIZED, exifDate)
                exif.setAttribute(ExifInterface.TAG_DATETIME, exifDate)
                exif.saveAttributes()
                true
            }.getOrDefault(false)
            if (wroteExif) ok = true
        }
        if (writeMtime) {
            if (file.setLastModified(epochMillis)) ok = true
        } else if (ok && origMtime > 0L) {
            file.setLastModified(origMtime)
        }
        return ok
    }

    internal fun writeGpsToFile(
        file: File,
        latitude: Double,
        longitude: Double,
        altitudeMeters: Double?
    ): Boolean {
        if (file.extension.lowercase(Locale.ROOT) !in BatchOrganizerConstants.EXIF_WRITABLE_EXTENSIONS) return false
        val origMtime = file.lastModified()
        return runCatching {
            val exif = ExifInterface(file.absolutePath)
            exif.setLatLong(latitude, longitude)
            if (altitudeMeters != null && !altitudeMeters.isNaN() && !altitudeMeters.isInfinite()) {
                exif.setAltitude(altitudeMeters)
            }
            exif.saveAttributes()
            if (origMtime > 0L) file.setLastModified(origMtime)
            true
        }.getOrDefault(false)
    }

    internal data class OptimizeOutcome(
        val succeeded: Boolean,
        val skipped: Boolean = false,
        val outputPath: String = "",
        val bytesSaved: Long = 0L
    )

    internal fun optimizeImageFile(file: File, cfg: BatchOptimizeConfig): OptimizeOutcome {
        if (file.extension.lowercase(Locale.ROOT) !in BatchOrganizerConstants.IMAGE_EXTENSIONS) {
            return OptimizeOutcome(succeeded = false, skipped = true)
        }
        val origBytes = file.length()
        val origMtime = file.lastModified()
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val srcW = bounds.outWidth
        val srcH = bounds.outHeight
        if (srcW <= 0 || srcH <= 0) return OptimizeOutcome(succeeded = false)

        val targetMaxW = if (cfg.scalePercent in 10..99) (srcW * cfg.scalePercent / 100).coerceAtLeast(64) else cfg.maxWidthPx.coerceAtLeast(128)
        val targetMaxH = if (cfg.scalePercent in 10..99) (srcH * cfg.scalePercent / 100).coerceAtLeast(64) else cfg.maxHeightPx.coerceAtLeast(128)

        var sample = 1
        while (srcW / (sample * 2) >= targetMaxW && srcH / (sample * 2) >= targetMaxH) {
            sample *= 2
        }
        val decoded = BitmapFactory.decodeFile(
            file.absolutePath,
            BitmapFactory.Options().apply { inSampleSize = sample }
        ) ?: return OptimizeOutcome(succeeded = false)

        val scale = minOf(
            targetMaxW.toFloat() / decoded.width.coerceAtLeast(1),
            targetMaxH.toFloat() / decoded.height.coerceAtLeast(1),
            1f
        )
        val scaled = if (scale < 0.999f) {
            val m = Matrix().apply { postScale(scale, scale) }
            Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, m, true).also {
                if (it !== decoded) decoded.recycle()
            }
        } else decoded

        val outDir = when {
            cfg.replaceOriginal -> file.parentFile ?: File("/")
            cfg.outputFolderPath.isNotBlank() -> File(cfg.outputFolderPath).apply { mkdirs() }
            else -> File(file.parentFile ?: File("/"), "Optimized").apply { mkdirs() }
        }
        val targetFile = File(outDir, "${file.nameWithoutExtension}.${cfg.format.extension}")
        val tempFile = File(outDir, ".${targetFile.name}.${System.nanoTime()}.tmp")

        val compressFormat = when (cfg.format) {
            OptimizeOutputFormat.WEBP_LOSSY -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Bitmap.CompressFormat.WEBP_LOSSY
            } else {
                @Suppress("DEPRECATION") Bitmap.CompressFormat.WEBP
            }
            OptimizeOutputFormat.WEBP_LOSSLESS -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Bitmap.CompressFormat.WEBP_LOSSLESS
            } else {
                @Suppress("DEPRECATION") Bitmap.CompressFormat.WEBP
            }
            OptimizeOutputFormat.JPEG -> Bitmap.CompressFormat.JPEG
        }

        val wrote = try {
            FileOutputStream(tempFile).use { fos ->
                scaled.compress(compressFormat, cfg.quality.coerceIn(10, 100), fos)
            }
        } finally {
            scaled.recycle()
        }

        if (!wrote || !tempFile.isFile) {
            tempFile.delete()
            return OptimizeOutcome(succeeded = false)
        }

        if (cfg.skipIfOutputLarger && tempFile.length() >= origBytes) {
            tempFile.delete()
            return OptimizeOutcome(succeeded = false, skipped = true)
        }

        if (cfg.preserveExif) {
            copyBasicExif(file, tempFile)
        }

        val finalTarget = if (cfg.replaceOriginal && targetFile.absolutePath != file.absolutePath) {
            if (tempFile.renameTo(targetFile)) {
                file.delete()
                targetFile
            } else {
                tempFile.delete()
                return OptimizeOutcome(succeeded = false)
            }
        } else {
            val dest = if (cfg.replaceOriginal) targetFile else resolveUniqueFile(targetFile)
            if (dest.exists()) dest.delete()
            if (tempFile.renameTo(dest)) dest else {
                tempFile.delete()
                return OptimizeOutcome(succeeded = false)
            }
        }

        if (origMtime > 0L) finalTarget.setLastModified(origMtime)
        val saved = (origBytes - finalTarget.length()).coerceAtLeast(0L)
        return OptimizeOutcome(succeeded = true, outputPath = finalTarget.absolutePath, bytesSaved = saved)
    }

    private fun copyBasicExif(src: File, dst: File) {
        runCatching {
            val srcExif = ExifInterface(src.absolutePath)
            val dstExif = ExifInterface(dst.absolutePath)
            val tags = listOf(
                ExifInterface.TAG_DATETIME_ORIGINAL,
                ExifInterface.TAG_DATETIME_DIGITIZED,
                ExifInterface.TAG_DATETIME,
                ExifInterface.TAG_MAKE,
                ExifInterface.TAG_MODEL,
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.TAG_ARTIST,
                ExifInterface.TAG_COPYRIGHT,
                ExifInterface.TAG_IMAGE_DESCRIPTION,
                ExifInterface.TAG_GPS_LATITUDE,
                ExifInterface.TAG_GPS_LATITUDE_REF,
                ExifInterface.TAG_GPS_LONGITUDE,
                ExifInterface.TAG_GPS_LONGITUDE_REF,
                ExifInterface.TAG_GPS_ALTITUDE,
                ExifInterface.TAG_GPS_ALTITUDE_REF
            )
            for (tag in tags) {
                srcExif.getAttribute(tag)?.let { dstExif.setAttribute(tag, it) }
            }
            dstExif.saveAttributes()
        }
    }

    internal fun resolveCollision(
        desired: File,
        source: File,
        policy: CollisionPolicy,
        claimed: MutableSet<String>
    ): File? {
        val desiredKey = desired.absolutePath.lowercase(Locale.ROOT)
        val isSameFile = desired.absolutePath == source.absolutePath
        val existsOther = !isSameFile && (desired.exists() || desiredKey in claimed)

        if (!existsOther) {
            claimed += desiredKey
            return desired
        }

        return when (policy) {
            CollisionPolicy.SKIP -> null
            CollisionPolicy.OVERWRITE -> {
                claimed += desiredKey
                desired
            }
            CollisionPolicy.APPEND_NUMBER -> {
                val parent = desired.parentFile ?: File("/")
                val stem = desired.nameWithoutExtension
                val ext = desired.extension
                var n = 1
                while (n < 10_000) {
                    val candidateName = if (ext.isNotEmpty()) "${stem}_$n.$ext" else "${stem}_$n"
                    val candidate = File(parent, candidateName)
                    val key = candidate.absolutePath.lowercase(Locale.ROOT)
                    if (!candidate.exists() && key !in claimed) {
                        claimed += key
                        return candidate
                    }
                    n++
                }
                null
            }
        }
    }

    internal fun resolveUniqueFile(desired: File): File {
        if (!desired.exists()) return desired
        val parent = desired.parentFile ?: File("/")
        val stem = desired.nameWithoutExtension
        val ext = desired.extension
        var n = 1
        while (n < 10_000) {
            val candidate = File(parent, if (ext.isNotEmpty()) "${stem}_$n.$ext" else "${stem}_$n")
            if (!candidate.exists()) return candidate
            n++
        }
        return desired
    }

    private fun fastChannelCopy(src: File, dst: File) {
        FileInputStream(src).use { fis ->
            FileOutputStream(dst).use { fos ->
                val inCh = fis.channel
                val outCh = fos.channel
                val size = inCh.size()
                var pos = 0L
                while (pos < size) {
                    val transferred = inCh.transferTo(pos, (size - pos).coerceAtMost(8L * 1024L * 1024L), outCh)
                    if (transferred <= 0L) break
                    pos += transferred
                }
            }
        }
    }

    internal fun safeRenameOrMove(src: File, dst: File, overwrite: Boolean): Boolean {
        if (src.absolutePath == dst.absolutePath) return true
        dst.parentFile?.let { if (!it.exists()) it.mkdirs() }
        if (dst.exists()) {
            if (!overwrite) return false
            dst.delete()
        }
        if (src.renameTo(dst)) return true
        // Cross-filesystem move (e.g., Internal -> SD card) using zero-copy FileChannel
        val mtime = src.lastModified()
        return runCatching {
            fastChannelCopy(src, dst)
            if (mtime > 0L) dst.setLastModified(mtime)
            src.delete()
        }.getOrDefault(false)
    }

    internal fun safeCopy(src: File, dst: File, overwrite: Boolean): Boolean {
        dst.parentFile?.let { if (!it.exists()) it.mkdirs() }
        if (dst.exists() && !overwrite) return false
        val mtime = src.lastModified()
        return runCatching {
            fastChannelCopy(src, dst)
            if (mtime > 0L) dst.setLastModified(mtime)
            true
        }.getOrDefault(false)
    }
}
