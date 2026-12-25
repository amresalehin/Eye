package com.amresalehin.emregallery.studio.datefixer

import android.content.ContentProviderOperation
import android.content.ContentValues
import android.content.Context
import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.os.Build
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import com.amresalehin.emregallery.studio.metadata.RealExifToolBridge
import com.drew.imaging.ImageMetadataReader
import com.drew.metadata.exif.ExifIFD0Directory
import com.drew.metadata.exif.ExifSubIFDDirectory
import com.drew.metadata.exif.GpsDirectory
import com.drew.metadata.mp4.Mp4Directory
import com.drew.metadata.mov.QuickTimeDirectory
import com.drew.metadata.xmp.XmpDirectory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

/**
 * High-speed metadata read/write engine for images, videos, and PDFs:
 * - Parallel fast-path using `ExifInterface`, `ImageMetadataReader`, `MediaMetadataRetriever`,
 *   and head+tail PDF `/CreationDate` scanning (32 KB max I/O).
 * - Single-invocation **batched** Phil Harvey `Image::ExifTool` (`RealExifToolBridge`) fallback
 *   in 250-file chunks for RAW, HEIC, AVIF, MOV, MKV, and non-standard containers.
 * - Thread-local `SimpleDateFormat` caching for zero-allocation hot loops.
 * - Batched `ContentResolver.applyBatch` + single `MediaScannerConnection.scanFile` call.
 */
object DateFixerMetadataEngine {

    private const val MIN_VALID_EPOCH_MS = 631_152_000_000L   // 1990-01-01
    private const val MAX_VALID_EPOCH_MS = 4_102_444_800_000L // 2100-01-01
    private const val EXIFTOOL_BATCH_CHUNK = 250
    private const val MEDIASTORE_BATCH_CHUNK = 100

    private val IMAGE_EXIF_WRITE_EXTS = setOf("jpg", "jpeg", "png", "webp", "dng", "heic", "heif")
    private val FAST_EXIF_READ_EXTS = setOf("jpg", "jpeg", "png", "webp", "dng", "heic", "heif", "tif", "tiff")
    private val VIDEO_EXTS = setOf("mp4", "mov", "m4v", "3gp", "mkv", "avi", "webm", "mts", "m2ts")

    private val sdfCache = object : ThreadLocal<MutableMap<String, SimpleDateFormat>>() {
        override fun initialValue(): MutableMap<String, SimpleDateFormat> = HashMap(16)
    }

    private fun cachedSdf(pattern: String, timeZone: TimeZone): SimpleDateFormat {
        val key = "$pattern|${timeZone.id}"
        val map = sdfCache.get()!!
        return map.getOrPut(key) {
            SimpleDateFormat(pattern, Locale.US).apply {
                isLenient = false
                this.timeZone = timeZone
            }
        }
    }

    data class ExtractedMetadataDate(
        val epochMillis: Long,
        val sourceKind: DateSourceKind,
        val tagName: String,
        val rawExifDateTimeOriginal: String? = null,
        val offsetTime: String? = null,
        val gpsUtcEpochMillis: Long? = null
    )

    data class UtcConversionResult(
        val utcEpochMillis: Long,
        val sourceKind: DateSourceKind,
        val detail: String,
        val resolvedOffset: String? = null
    )

    data class MediaStoreSyncItem(
        val filePath: String,
        val epochMillis: Long,
        val dateAddedSecondsOverride: Long? = null
    )

    /**
     * Lightning-fast parallel batch metadata reader:
     * 1) Runs parallel native fast-path (`ExifInterface` / `ImageMetadataReader` / `MediaMetadataRetriever` / PDF)
     * 2) Sends only unresolved files to Phil Harvey `Image::ExifTool` in 250-file batched invocations.
     */
    suspend fun readCaptureDatesBatch(
        context: Context,
        files: List<File>,
        useExifTool: Boolean = true,
        onProgress: ((Int, Int) -> Unit)? = null
    ): Map<String, ExtractedMetadataDate> = withContext(Dispatchers.IO) {
        if (files.isEmpty()) return@withContext emptyMap()
        val results = ConcurrentHashMap<String, ExtractedMetadataDate>(files.size)
        val unresolved = ConcurrentHashMap.newKeySet<File>()
        val parallelism = Runtime.getRuntime().availableProcessors().coerceIn(4, 8)
        val sem = Semaphore(parallelism)
        val doneCount = AtomicInteger(0)
        val total = files.size
        val reportStep = (total / 50).coerceAtLeast(1)

        coroutineScope {
            files.map { file ->
                async {
                    sem.withPermit {
                        val fast = readCaptureDateFast(file)
                        if (fast != null) {
                            results[file.absolutePath] = fast
                        } else if (useExifTool) {
                            unresolved.add(file)
                        }
                        val d = doneCount.incrementAndGet()
                        if (d % reportStep == 0 || d == total) {
                            onProgress?.invoke(d, total)
                        }
                    }
                }
            }.awaitAll()
        }

        if (useExifTool && unresolved.isNotEmpty() && RealExifToolBridge.isAvailable(context)) {
            val pending = unresolved.toList()
            for (chunk in pending.chunked(EXIFTOOL_BATCH_CHUNK)) {
                val batchMap = readViaExifToolBatch(context, chunk)
                results.putAll(batchMap)
            }
        }
        onProgress?.invoke(total, total)
        results
    }

    suspend fun readCaptureDate(
        context: Context,
        file: File,
        useExifTool: Boolean = true
    ): ExtractedMetadataDate? {
        if (!file.isFile || !file.canRead()) return null
        readCaptureDateFast(file)?.let { return it }
        if (useExifTool && RealExifToolBridge.isAvailable(context)) {
            return readViaExifToolBatch(context, listOf(file))[file.absolutePath]
        }
        return null
    }

    private fun readCaptureDateFast(file: File): ExtractedMetadataDate? {
        if (!file.isFile || !file.canRead()) return null
        val ext = file.extension.lowercase(Locale.ROOT)
        if (ext == "pdf") {
            return readPdfCreationDate(file)
        }
        if (ext in FAST_EXIF_READ_EXTS) {
            readViaExifInterface(file)?.let { return it }
        }
        if (ext in VIDEO_EXTS) {
            readViaMediaMetadataRetriever(file)?.let { return it }
        }
        readViaMetadataExtractor(file)?.let { return it }
        return null
    }

    /**
     * Converts local EXIF date to UTC using EXIF OffsetTime, GPS UTC timestamp, or fallback timezone.
     */
    fun computeUtcDateFromExtracted(
        meta: ExtractedMetadataDate?,
        config: UtcConversionConfig
    ): UtcConversionResult? {
        if (meta == null) return null
        val rawLocal = meta.rawExifDateTimeOriginal
        val offset = meta.offsetTime?.trim()?.takeIf { isValidOffsetString(it) }
        val gpsUtc = meta.gpsUtcEpochMillis

        fun fromExifOffset(): UtcConversionResult? {
            if (rawLocal.isNullOrBlank() || offset == null) return null
            val utcMs = parseExifWithExplicitOffset(rawLocal, offset) ?: return null
            return UtcConversionResult(
                utcEpochMillis = utcMs,
                sourceKind = DateSourceKind.UTC_EXIF_OFFSET,
                detail = "EXIF $rawLocal ($offset) -> UTC",
                resolvedOffset = offset
            )
        }

        fun fromGps(): UtcConversionResult? {
            if (gpsUtc == null) return null
            val derivedOffset = if (!rawLocal.isNullOrBlank()) {
                deriveOffsetFromLocalAndUtc(rawLocal, gpsUtc)
            } else null
            return UtcConversionResult(
                utcEpochMillis = gpsUtc,
                sourceKind = DateSourceKind.UTC_GPS,
                detail = "GPS UTC" + (derivedOffset?.let { " (offset $it)" } ?: ""),
                resolvedOffset = derivedOffset
            )
        }

        fun fromManualTz(): UtcConversionResult? {
            if (rawLocal.isNullOrBlank()) return null
            val tz = config.fallbackTimeZoneId.takeIf { it.isNotBlank() }?.let { TimeZone.getTimeZone(it) }
                ?: TimeZone.getDefault()
            val utcMs = parseExifInTimeZone(rawLocal, tz) ?: return null
            val offsetStr = formatOffsetForEpoch(tz, utcMs)
            return UtcConversionResult(
                utcEpochMillis = utcMs,
                sourceKind = DateSourceKind.UTC_TIMEZONE,
                detail = "${tz.id} ($offsetStr) -> UTC",
                resolvedOffset = offsetStr
            )
        }

        return when (config.strategy) {
            UtcConversionStrategy.EXIF_OFFSET_ONLY -> fromExifOffset()
            UtcConversionStrategy.GPS_TIMESTAMP_ONLY -> fromGps()
            UtcConversionStrategy.MANUAL_TIMEZONE -> fromManualTz()
            UtcConversionStrategy.AUTO -> fromExifOffset() ?: fromGps() ?: fromManualTz()
        }
    }

    suspend fun computeUtcDate(
        context: Context,
        file: File,
        config: UtcConversionConfig
    ): UtcConversionResult? {
        val meta = readCaptureDate(context, file, useExifTool = config.useExifTool)
        return computeUtcDateFromExtracted(meta, config)
    }

    fun parseExifWithExplicitOffset(exifLocal: String, offset: String): Long? {
        val cleaned = exifLocal.trim().take(19)
        val offsetMillis = parseOffsetMillis(offset) ?: return null
        val sdf = cachedSdf("yyyy:MM:dd HH:mm:ss", TimeZone.getTimeZone("UTC"))
        val localAsUtc = runCatching { sdf.parse(cleaned)?.time }.getOrNull() ?: return null
        val utc = localAsUtc - offsetMillis
        return utc.takeIf { it in MIN_VALID_EPOCH_MS..MAX_VALID_EPOCH_MS }
    }

    fun parseExifInTimeZone(exifLocal: String, timeZone: TimeZone): Long? {
        val cleaned = exifLocal.trim().take(19)
        val sdf = cachedSdf("yyyy:MM:dd HH:mm:ss", timeZone)
        return runCatching { sdf.parse(cleaned)?.time }
            .getOrNull()
            ?.takeIf { it in MIN_VALID_EPOCH_MS..MAX_VALID_EPOCH_MS }
    }

    /**
     * Writes capture date (plus optional EXIF offset, GPS date/time, and GPS coordinates) to [file]
     * and sets file modification time.
     *
     * Fast path: uses `ExifInterface` directly on standard image formats (microseconds, parallel-safe)
     * and reserves `RealExifToolBridge` for videos/RAW or when `ExifInterface` cannot write.
     * Pass `deferMediaStoreSync = true` inside batch loops, then call [syncMediaStoreBatch] once.
     */
    suspend fun writeMetadataAndTimestamp(
        context: Context,
        file: File,
        epochMillis: Long,
        writeMetadata: Boolean,
        useExifTool: Boolean = true,
        writeExifOffsetAndGpsTime: Boolean = true,
        explicitOffset: String? = null,
        gpsLat: Double? = null,
        gpsLon: Double? = null,
        timeZone: TimeZone = TimeZone.getDefault(),
        deferMediaStoreSync: Boolean = false
    ): Boolean {
        var metadataWritten = false
        if (writeMetadata && file.isFile && file.canWrite()) {
            val exifDateStr = formatExifDate(epochMillis, timeZone)
            val utcExifDateStr = formatExifDate(epochMillis, TimeZone.getTimeZone("UTC"))
            val offsetStr = explicitOffset?.takeIf { isValidOffsetString(it) }
                ?: formatOffsetForEpoch(timeZone, epochMillis)
            val gpsDateStamp = formatGpsDateStampUtc(epochMillis)
            val gpsTimeStamp = formatGpsTimeStampUtc(epochMillis)
            val ext = file.extension.lowercase(Locale.ROOT)

            // 1. Fast in-process ExifInterface write for JPEG/PNG/WebP/DNG/HEIC (parallel-safe, no Perl startup)
            if (ext in IMAGE_EXIF_WRITE_EXTS) {
                metadataWritten = runCatching {
                    val exif = ExifInterface(file.absolutePath)
                    exif.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, exifDateStr)
                    exif.setAttribute(ExifInterface.TAG_DATETIME_DIGITIZED, exifDateStr)
                    exif.setAttribute(ExifInterface.TAG_DATETIME, exifDateStr)
                    if (writeExifOffsetAndGpsTime) {
                        exif.setAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL, offsetStr)
                        exif.setAttribute(ExifInterface.TAG_OFFSET_TIME_DIGITIZED, offsetStr)
                        exif.setAttribute(ExifInterface.TAG_OFFSET_TIME, offsetStr)
                        exif.setAttribute(ExifInterface.TAG_GPS_DATESTAMP, gpsDateStamp)
                        exif.setAttribute(ExifInterface.TAG_GPS_TIMESTAMP, gpsTimeStamp)
                    }
                    if (gpsLat != null && gpsLon != null && (gpsLat != 0.0 || gpsLon != 0.0)) {
                        exif.setLatLong(gpsLat, gpsLon)
                    }
                    exif.saveAttributes()
                    true
                }.getOrDefault(false)
            }

            // 2. ExifTool fallback for videos (QuickTime/MP4/MOV/MKV), RAW, or if ExifInterface failed
            if (!metadataWritten && useExifTool && RealExifToolBridge.isAvailable(context)) {
                val args = mutableListOf(
                    "-overwrite_original",
                    "-DateTimeOriginal=$exifDateStr",
                    "-CreateDate=$exifDateStr",
                    "-ModifyDate=$exifDateStr"
                )
                if (writeExifOffsetAndGpsTime) {
                    args += "-OffsetTimeOriginal=$offsetStr"
                    args += "-OffsetTimeDigitized=$offsetStr"
                    args += "-OffsetTime=$offsetStr"
                    args += "-GPSDateStamp=$gpsDateStamp"
                    args += "-GPSTimeStamp=$gpsTimeStamp"
                }
                if (ext in VIDEO_EXTS) {
                    args += "-QuickTime:CreateDate=$utcExifDateStr"
                    args += "-QuickTime:ModifyDate=$utcExifDateStr"
                    args += "-QuickTime:MediaCreateDate=$utcExifDateStr"
                    args += "-QuickTime:TrackCreateDate=$utcExifDateStr"
                    args += "-XMP:DateCreated=$exifDateStr$offsetStr"
                }
                if (gpsLat != null && gpsLon != null && (gpsLat != 0.0 || gpsLon != 0.0)) {
                    args += "-GPSLatitude=${abs(gpsLat)}"
                    args += "-GPSLatitudeRef=${if (gpsLat >= 0) "N" else "S"}"
                    args += "-GPSLongitude=${abs(gpsLon)}"
                    args += "-GPSLongitudeRef=${if (gpsLon >= 0) "E" else "W"}"
                }
                args += file.absolutePath
                val res = RealExifToolBridge.runRawArgs(context, args)
                metadataWritten = res.isSuccess
            }
        }

        // Always set file modification time AFTER metadata write
        file.setLastModified(epochMillis)
        if (!deferMediaStoreSync) {
            syncMediaStoreTimestamps(context, file, epochMillis)
        }
        return metadataWritten
    }

    fun readRawExifDateTimeOriginal(file: File): String? {
        val ext = file.extension.lowercase(Locale.ROOT)
        if (ext !in IMAGE_EXIF_WRITE_EXTS) return null
        return runCatching {
            ExifInterface(file.absolutePath).getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
        }.getOrNull()
    }

    fun restoreTimestampAndExif(
        context: Context,
        file: File,
        previousLastModifiedMillis: Long,
        previousExifDateTimeOriginal: String?,
        metadataWasModified: Boolean,
        deferMediaStoreSync: Boolean = false
    ): Boolean {
        if (!file.isFile) return false
        if (metadataWasModified && file.extension.lowercase(Locale.ROOT) in IMAGE_EXIF_WRITE_EXTS) {
            runCatching {
                val exif = ExifInterface(file.absolutePath)
                exif.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, previousExifDateTimeOriginal)
                exif.setAttribute(ExifInterface.TAG_DATETIME_DIGITIZED, previousExifDateTimeOriginal)
                exif.setAttribute(ExifInterface.TAG_DATETIME, previousExifDateTimeOriginal)
                exif.saveAttributes()
            }
        }
        val ok = file.setLastModified(previousLastModifiedMillis)
        if (!deferMediaStoreSync) {
            syncMediaStoreTimestamps(context, file, previousLastModifiedMillis)
        }
        return ok
    }

    /**
     * Batched MediaStore update + single MediaScannerConnection.scanFile() call for entire run.
     */
    @Suppress("DEPRECATION")
    fun syncMediaStoreBatch(context: Context, items: List<MediaStoreSyncItem>) {
        if (items.isEmpty()) return
        runCatching {
            val resolver = context.contentResolver
            val filesUri = MediaStore.Files.getContentUri("external")
            for (chunk in items.chunked(MEDIASTORE_BATCH_CHUNK)) {
                val ops = ArrayList<ContentProviderOperation>(chunk.size)
                for (item in chunk) {
                    val builder = ContentProviderOperation.newUpdate(filesUri)
                        .withSelection("${MediaStore.MediaColumns.DATA} = ?", arrayOf(item.filePath))
                        .withValue(MediaStore.MediaColumns.DATE_MODIFIED, item.epochMillis / 1000L)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        builder.withValue(MediaStore.MediaColumns.DATE_TAKEN, item.epochMillis)
                    }
                    if (item.dateAddedSecondsOverride != null) {
                        builder.withValue(MediaStore.MediaColumns.DATE_ADDED, item.dateAddedSecondsOverride)
                    }
                    ops.add(builder.build())
                }
                runCatching { resolver.applyBatch(MediaStore.AUTHORITY, ops) }
            }
            val paths = Array(items.size) { items[it].filePath }
            MediaScannerConnection.scanFile(context, paths, null, null)
        }
    }

    @Suppress("DEPRECATION")
    fun syncMediaStoreTimestamps(
        context: Context,
        file: File,
        epochMillis: Long,
        dateAddedSecondsOverride: Long? = null
    ) {
        runCatching {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DATE_MODIFIED, epochMillis / 1000L)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.MediaColumns.DATE_TAKEN, epochMillis)
                }
                if (dateAddedSecondsOverride != null) {
                    put(MediaStore.MediaColumns.DATE_ADDED, dateAddedSecondsOverride)
                }
            }
            val filesUri = MediaStore.Files.getContentUri("external")
            resolver.update(
                filesUri,
                values,
                "${MediaStore.MediaColumns.DATA} = ?",
                arrayOf(file.absolutePath)
            )
            MediaScannerConnection.scanFile(context, arrayOf(file.absolutePath), null, null)
        }
    }

    private suspend fun readViaExifToolBatch(
        context: Context,
        files: List<File>
    ): Map<String, ExtractedMetadataDate> {
        if (files.isEmpty()) return emptyMap()
        val args = ArrayList<String>(files.size + 16).apply {
            add("-j")
            add("-G1")
            add("-s")
            add("-DateTimeOriginal")
            add("-CreateDate")
            add("-ModifyDate")
            add("-MediaCreateDate")
            add("-CreationDate")
            add("-XMP:DateCreated")
            add("-PDF:CreateDate")
            add("-OffsetTimeOriginal")
            add("-OffsetTimeDigitized")
            add("-OffsetTime")
            add("-GPSDateStamp")
            add("-GPSTimeStamp")
            files.forEach { add(it.absolutePath) }
        }
        val res = RealExifToolBridge.runRawArgs(context, args)
        if (!res.isSuccess || res.stdout.isBlank()) return emptyMap()

        val out = HashMap<String, ExtractedMetadataDate>(files.size)
        runCatching {
            val arr = JSONArray(res.stdout.trim())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val sourceFile = obj.optString("SourceFile").takeIf { it.isNotBlank() } ?: continue
                parseExifToolJsonObject(obj)?.let { out[sourceFile] = it }
            }
        }
        return out
    }

    private fun parseExifToolJsonObject(obj: JSONObject): ExtractedMetadataDate? {
        fun findVal(vararg suffixes: String): Pair<String, String>? {
            for (suffix in suffixes) {
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    if (k.equals(suffix, ignoreCase = true) || k.endsWith(":$suffix", ignoreCase = true)) {
                        val v = obj.optString(k).trim()
                        if (v.isNotEmpty() && !v.startsWith("0000:00:00")) {
                            return k to v
                        }
                    }
                }
            }
            return null
        }

        val offset = findVal("OffsetTimeOriginal", "OffsetTimeDigitized", "OffsetTime")?.second
        val gpsDate = findVal("GPSDateStamp")?.second
        val gpsTime = findVal("GPSTimeStamp")?.second
        val gpsUtc = parseGpsUtc(gpsDate, gpsTime)

        val candidate = findVal(
            "DateTimeOriginal",
            "CreationDate",
            "MediaCreateDate",
            "CreateDate",
            "DateCreated",
            "ModifyDate"
        ) ?: return null

        val epoch = parseFlexibleMetadataDate(candidate.second, offset) ?: return null
        val source = when {
            candidate.first.startsWith("QuickTime", true) -> DateSourceKind.QUICKTIME
            candidate.first.startsWith("XMP", true) -> DateSourceKind.XMP
            candidate.first.startsWith("PDF", true) -> DateSourceKind.PDF
            else -> DateSourceKind.EXIFTOOL
        }
        return ExtractedMetadataDate(
            epochMillis = epoch,
            sourceKind = source,
            tagName = candidate.first,
            rawExifDateTimeOriginal = candidate.second.take(19),
            offsetTime = offset,
            gpsUtcEpochMillis = gpsUtc
        )
    }

    private fun readViaExifInterface(file: File): ExtractedMetadataDate? {
        return runCatching {
            val exif = ExifInterface(file.absolutePath)
            val offset = exif.getAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL)
                ?: exif.getAttribute(ExifInterface.TAG_OFFSET_TIME_DIGITIZED)
                ?: exif.getAttribute(ExifInterface.TAG_OFFSET_TIME)
            val gpsDate = exif.getAttribute(ExifInterface.TAG_GPS_DATESTAMP)
            val gpsTime = exif.getAttribute(ExifInterface.TAG_GPS_TIMESTAMP)
            val gpsUtc = parseGpsUtc(gpsDate, gpsTime)

            val candidates = arrayOf(
                ExifInterface.TAG_DATETIME_ORIGINAL to exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL),
                ExifInterface.TAG_DATETIME_DIGITIZED to exif.getAttribute(ExifInterface.TAG_DATETIME_DIGITIZED),
                ExifInterface.TAG_DATETIME to exif.getAttribute(ExifInterface.TAG_DATETIME)
            )
            for ((tag, value) in candidates) {
                if (value.isNullOrBlank() || value.startsWith("0000:00:00")) continue
                val epoch = parseFlexibleMetadataDate(value, offset) ?: continue
                return ExtractedMetadataDate(
                    epochMillis = epoch,
                    sourceKind = DateSourceKind.EXIF,
                    tagName = tag,
                    rawExifDateTimeOriginal = value.trim().take(19),
                    offsetTime = offset,
                    gpsUtcEpochMillis = gpsUtc
                )
            }
            null
        }.getOrNull()
    }

    private fun readViaMetadataExtractor(file: File): ExtractedMetadataDate? {
        return runCatching {
            val metadata = ImageMetadataReader.readMetadata(file)

            val gpsDir = metadata.getFirstDirectoryOfType(GpsDirectory::class.java)
            val gpsUtc = gpsDir?.gpsDate?.time?.takeIf { it in MIN_VALID_EPOCH_MS..MAX_VALID_EPOCH_MS }

            val subIfd = metadata.getFirstDirectoryOfType(ExifSubIFDDirectory::class.java)
            // EXIF 2.31 OffsetTime tags: 0x9011 (OffsetTimeOriginal), 0x9012 (OffsetTimeDigitized), 0x9010 (OffsetTime)
            val offset = subIfd?.getString(0x9011)
                ?: subIfd?.getString(0x9012)
                ?: subIfd?.getString(0x9010)
            val rawOrig = subIfd?.getString(ExifSubIFDDirectory.TAG_DATETIME_ORIGINAL)
                ?: subIfd?.getString(ExifSubIFDDirectory.TAG_DATETIME_DIGITIZED)
            if (!rawOrig.isNullOrBlank() && !rawOrig.startsWith("0000:00:00")) {
                parseFlexibleMetadataDate(rawOrig, offset)?.let { ms ->
                    return ExtractedMetadataDate(
                        epochMillis = ms,
                        sourceKind = DateSourceKind.EXIF,
                        tagName = "ExifSubIFD:DateTimeOriginal",
                        rawExifDateTimeOriginal = rawOrig.trim().take(19),
                        offsetTime = offset,
                        gpsUtcEpochMillis = gpsUtc
                    )
                }
            }

            val ifd0 = metadata.getFirstDirectoryOfType(ExifIFD0Directory::class.java)
            val rawIfd0 = ifd0?.getString(ExifIFD0Directory.TAG_DATETIME)
            if (!rawIfd0.isNullOrBlank() && !rawIfd0.startsWith("0000:00:00")) {
                parseFlexibleMetadataDate(rawIfd0, offset)?.let { ms ->
                    return ExtractedMetadataDate(
                        epochMillis = ms,
                        sourceKind = DateSourceKind.EXIF,
                        tagName = "ExifIFD0:DateTime",
                        rawExifDateTimeOriginal = rawIfd0.trim().take(19),
                        offsetTime = offset,
                        gpsUtcEpochMillis = gpsUtc
                    )
                }
            }

            val qtDir = metadata.getFirstDirectoryOfType(QuickTimeDirectory::class.java)
            qtDir?.getDate(QuickTimeDirectory.TAG_CREATION_TIME)?.time
                ?.takeIf { it in MIN_VALID_EPOCH_MS..MAX_VALID_EPOCH_MS }
                ?.let { ms ->
                    return ExtractedMetadataDate(
                        epochMillis = ms,
                        sourceKind = DateSourceKind.QUICKTIME,
                        tagName = "QuickTime:CreationTime",
                        gpsUtcEpochMillis = gpsUtc
                    )
                }

            val mp4Dir = metadata.getFirstDirectoryOfType(Mp4Directory::class.java)
            mp4Dir?.getDate(Mp4Directory.TAG_CREATION_TIME)?.time
                ?.takeIf { it in MIN_VALID_EPOCH_MS..MAX_VALID_EPOCH_MS }
                ?.let { ms ->
                    return ExtractedMetadataDate(
                        epochMillis = ms,
                        sourceKind = DateSourceKind.QUICKTIME,
                        tagName = "MP4:CreationTime",
                        gpsUtcEpochMillis = gpsUtc
                    )
                }

            val xmpDir = metadata.getFirstDirectoryOfType(XmpDirectory::class.java)
            val xmpProps = xmpDir?.xmpProperties.orEmpty()
            val xmpDate = xmpProps["photoshop:DateCreated"]
                ?: xmpProps["xmp:CreateDate"]
                ?: xmpProps["exif:DateTimeOriginal"]
            if (!xmpDate.isNullOrBlank()) {
                parseFlexibleMetadataDate(xmpDate, null)?.let { ms ->
                    return ExtractedMetadataDate(
                        epochMillis = ms,
                        sourceKind = DateSourceKind.XMP,
                        tagName = "XMP:DateCreated",
                        rawExifDateTimeOriginal = formatExifDate(ms, TimeZone.getDefault()),
                        gpsUtcEpochMillis = gpsUtc
                    )
                }
            }
            null
        }.getOrNull()
    }

    private fun readViaMediaMetadataRetriever(file: File): ExtractedMetadataDate? {
        val mmr = MediaMetadataRetriever()
        return try {
            mmr.setDataSource(file.absolutePath)
            val raw = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE)?.trim()
                ?: return null
            val ms = parseFlexibleMetadataDate(raw, null) ?: return null
            ExtractedMetadataDate(
                epochMillis = ms,
                sourceKind = DateSourceKind.QUICKTIME,
                tagName = "MediaMetadataRetriever:DATE"
            )
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { mmr.release() }
        }
    }

    private val PDF_DATE_REGEX = Regex(
        """/(?:CreationDate|ModDate)\s*\(\s*D:(\d{4})(\d{2})(\d{2})(\d{2})?(\d{2})?(\d{2})?([+\-Z]\d{2}'?\d{2}'?)?"""
    )

    /**
     * Reads `/CreationDate` or `/ModDate` from PDF head (16 KB) and tail (16 KB) with minimal I/O.
     */
    fun readPdfCreationDate(file: File): ExtractedMetadataDate? {
        return runCatching {
            val len = file.length()
            if (len <= 0L) return null
            val chunk = 16_384
            val text = if (len <= chunk * 2L) {
                String(file.readBytes(), Charsets.ISO_8859_1)
            } else {
                RandomAccessFile(file, "r").use { raf ->
                    val head = ByteArray(chunk)
                    raf.readFully(head)
                    val tail = ByteArray(chunk)
                    raf.seek(len - chunk)
                    raf.readFully(tail)
                    String(head, Charsets.ISO_8859_1) + "\n" + String(tail, Charsets.ISO_8859_1)
                }
            }
            val m = PDF_DATE_REGEX.find(text) ?: return null
            val y = m.groupValues[1].toInt()
            val mo = m.groupValues[2].toInt()
            val d = m.groupValues[3].toInt()
            val h = m.groupValues[4].toIntOrNull() ?: 0
            val mi = m.groupValues[5].toIntOrNull() ?: 0
            val s = m.groupValues[6].toIntOrNull() ?: 0
            val tzRaw = m.groupValues[7].replace("'", "")
            val tz = when {
                tzRaw.isEmpty() -> TimeZone.getDefault()
                tzRaw.startsWith("Z") -> TimeZone.getTimeZone("UTC")
                else -> TimeZone.getTimeZone("GMT$tzRaw")
            }
            val cal = Calendar.getInstance(tz, Locale.US).apply {
                isLenient = false
                clear()
                set(y, mo - 1, d, h, mi, s)
            }
            val ms = cal.timeInMillis
            if (ms in MIN_VALID_EPOCH_MS..MAX_VALID_EPOCH_MS) {
                ExtractedMetadataDate(ms, DateSourceKind.PDF, "PDF:CreationDate")
            } else null
        }.getOrNull()
    }

    private val UTC_TZ: TimeZone = TimeZone.getTimeZone("UTC")

    fun parseFlexibleMetadataDate(raw: String, explicitOffset: String? = null): Long? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.startsWith("0000")) return null

        if (!explicitOffset.isNullOrBlank() && trimmed.length >= 19 && trimmed[4] == ':') {
            parseExifWithExplicitOffset(trimmed.take(19), explicitOffset)?.let { return it }
        }

        // Fast path for standard 19-char EXIF format without offset
        if (trimmed.length == 19 && trimmed[4] == ':' && trimmed[7] == ':' && trimmed[10] == ' ') {
            val ms = runCatching { cachedSdf("yyyy:MM:dd HH:mm:ss", TimeZone.getDefault()).parse(trimmed)?.time }.getOrNull()
            if (ms != null && ms in MIN_VALID_EPOCH_MS..MAX_VALID_EPOCH_MS) return ms
        }

        val defaultTz = TimeZone.getDefault()
        val patterns = arrayOf(
            "yyyy:MM:dd HH:mm:ssXXX" to UTC_TZ,
            "yyyy:MM:dd HH:mm:ssZ" to UTC_TZ,
            "yyyy-MM-dd'T'HH:mm:ss.SSSXXX" to UTC_TZ,
            "yyyy-MM-dd'T'HH:mm:ssXXX" to UTC_TZ,
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'" to UTC_TZ,
            "yyyy-MM-dd'T'HH:mm:ss'Z'" to UTC_TZ,
            "yyyyMMdd'T'HHmmss.SSS'Z'" to UTC_TZ,
            "yyyyMMdd'T'HHmmss'Z'" to UTC_TZ,
            "yyyy:MM:dd HH:mm:ss" to defaultTz,
            "yyyy-MM-dd HH:mm:ss" to defaultTz,
            "yyyy-MM-dd'T'HH:mm:ss" to defaultTz,
            "yyyy:MM:dd" to defaultTz
        )
        for ((pattern, tz) in patterns) {
            val parsed = runCatching { cachedSdf(pattern, tz).parse(trimmed)?.time }.getOrNull()
            if (parsed != null && parsed in MIN_VALID_EPOCH_MS..MAX_VALID_EPOCH_MS) {
                return parsed
            }
        }
        return null
    }

    fun parseGpsUtc(gpsDateStamp: String?, gpsTimeStamp: String?): Long? {
        if (gpsDateStamp.isNullOrBlank() || gpsTimeStamp.isNullOrBlank()) return null
        val d = gpsDateStamp.trim().replace('-', ':')
        val t = gpsTimeStamp.trim().substringBefore('.').substringBefore('Z')
        val combined = "$d $t"
        return runCatching {
            cachedSdf("yyyy:MM:dd HH:mm:ss", UTC_TZ).parse(combined)?.time
                ?.takeIf { it in MIN_VALID_EPOCH_MS..MAX_VALID_EPOCH_MS }
        }.getOrNull()
    }

    fun formatExifDate(epochMillis: Long, timeZone: TimeZone = TimeZone.getDefault()): String {
        return cachedSdf("yyyy:MM:dd HH:mm:ss", timeZone).format(Date(epochMillis))
    }

    fun formatGpsDateStampUtc(epochMillis: Long): String {
        return cachedSdf("yyyy:MM:dd", UTC_TZ).format(Date(epochMillis))
    }

    fun formatGpsTimeStampUtc(epochMillis: Long): String {
        return cachedSdf("HH:mm:ss", UTC_TZ).format(Date(epochMillis))
    }

    fun formatOffsetForEpoch(timeZone: TimeZone, epochMillis: Long): String {
        val offsetMs = timeZone.getOffset(epochMillis)
        val sign = if (offsetMs >= 0) "+" else "-"
        val totalMinutes = abs(offsetMs) / 60_000
        val hours = totalMinutes / 60
        val mins = totalMinutes % 60
        return String.format(Locale.US, "%s%02d:%02d", sign, hours, mins)
    }

    private val OFFSET_REGEX = Regex("""^([+\-])(\d{2}):?(\d{2})$""")

    fun isValidOffsetString(offset: String): Boolean {
        val s = offset.trim()
        return s == "Z" || OFFSET_REGEX.matches(s)
    }

    fun parseOffsetMillis(offset: String): Long? {
        val s = offset.trim()
        if (s == "Z") return 0L
        val m = OFFSET_REGEX.matchEntire(s) ?: return null
        val sign = if (m.groupValues[1] == "+") 1L else -1L
        val hours = m.groupValues[2].toLong()
        val minutes = m.groupValues[3].toLong()
        if (hours > 14 || minutes > 59) return null
        return sign * ((hours * 60L + minutes) * 60_000L)
    }

    private fun deriveOffsetFromLocalAndUtc(rawLocal: String, gpsUtcMillis: Long): String? {
        val localAsUtc = runCatching {
            cachedSdf("yyyy:MM:dd HH:mm:ss", UTC_TZ).parse(rawLocal.trim().take(19))?.time
        }.getOrNull() ?: return null
        val diffMinutes = ((localAsUtc - gpsUtcMillis) / 60_000L).toInt()
        if (abs(diffMinutes) > 14 * 60) return null
        val rounded = Math.round(diffMinutes / 15.0).toInt() * 15
        val sign = if (rounded >= 0) "+" else "-"
        val absMin = abs(rounded)
        return String.format(Locale.US, "%s%02d:%02d", sign, absMin / 60, absMin % 60)
    }
}
