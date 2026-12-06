package com.amresalehin.emregallery.data

import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.format.ResolverStyle
import java.util.LinkedHashMap
import java.util.Locale

/**
 * Resolves one capture timestamp for gallery sorting.
 *
 * EXIF is read only while MediaRepository loads a page on Dispatchers.IO. Results are cached
 * against the MediaStore row's URI, size, and modification/addition timestamps, so scrolling
 * and thumbnail binding never open image files to inspect metadata.
 */
object MediaCaptureDateResolver {
    private const val CACHE_FILE_NAME = "media_capture_dates.bin"
    private const val CACHE_MAGIC = 0x454D4443 // EMDC
    private const val CACHE_VERSION = 2
    private const val MAX_CACHE_ENTRIES = 50_000
    private const val RESOLVE_CHUNK_SIZE = 24
    private const val RESOLVE_PARALLEL_CHUNKS = 4

    private val cacheLock = Any()
    private val persistenceLock = Any()
    private val cache = LinkedHashMap<String, CachedCaptureDate>(256, 0.75f, true)
    private var cacheLoaded = false

    private val exifDateTimeFormatter: DateTimeFormatter =
        DateTimeFormatterBuilder()
            .appendPattern("uuuu:MM:dd HH:mm:ss")
            .toFormatter(Locale.US)
            .withResolverStyle(ResolverStyle.STRICT)

    private val fileDatePattern = Regex(
        """(?<!\d)((?:19|20)\d{2})[-_.]?([01]\d)[-_.]?([0-3]\d)(?:[T _-]?([0-2]\d)[-_.:]?([0-5]\d)(?:[-_.:]?([0-5]\d))?)?(?!\d)"""
    )

    private val exifSupportedExtensions = setOf(
        "jpg", "jpeg", "tif", "tiff", "png", "webp", "heic", "heif",
        "dng", "cr2", "nef", "nrw", "arw", "orf", "rw2", "pef", "srw", "raf"
    )

    private data class CachedCaptureDate(
        val name: String,
        val dateTakenMillis: Long,
        val dateAddedSeconds: Long,
        val dateModifiedSeconds: Long,
        val sizeBytes: Long,
        val captureTimestampMillis: Long
    ) {
        fun matches(item: MediaItem): Boolean =
            name == item.name &&
                dateTakenMillis == item.dateTakenMillis &&
                dateAddedSeconds == item.dateAddedSeconds &&
                dateModifiedSeconds == item.dateModifiedSeconds &&
                sizeBytes == item.sizeBytes
    }

    /**
     * Resolves a whole MediaStore page with bounded parallelism. The returned list has the
     * same item order; only each item's dateTakenMillis is replaced with the resolved capture
     * timestamp. MediaRepository calculates its paging cursor before this method is called.
     */
    suspend fun resolveCaptureDates(context: Context, items: List<MediaItem>): List<MediaItem> =
        withContext(Dispatchers.IO) {
            if (items.isEmpty()) return@withContext items
            ensureCacheLoaded(context)

            val resolved = ArrayList<MediaItem>(items.size)
            items.chunked(RESOLVE_CHUNK_SIZE)
                .chunked(RESOLVE_PARALLEL_CHUNKS)
                .forEach { chunkBatch ->
                    val batch = coroutineScope {
                        chunkBatch.map { chunk ->
                            async(Dispatchers.IO) {
                                chunk.map { item ->
                                    runCatching { resolveOne(context, item) }.getOrDefault(item)
                                }
                            }
                        }.awaitAll()
                    }
                    resolved.addAll(batch.flatten())
                }

            persistCache(context)
            resolved
        }

    private fun resolveOne(context: Context, item: MediaItem): MediaItem {
        val canCache = item.dateModifiedSeconds > 0L
        if (canCache) {
            val cached = synchronized(cacheLock) { cache[item.uri] }
            if (cached != null && cached.matches(item)) {
                return item.copy(dateTakenMillis = cached.captureTimestampMillis)
            }
        }

        val exifOriginal = if (canReadExif(item)) {
            readExifCaptureTimestamp(context, item)
        } else {
            null
        }
        val fileNameTimestamp = parseFileNameCaptureTimestamp(item.name)
        val captureTimestamp = chooseCaptureTimestampMillis(
            exifOriginalMillis = exifOriginal?.first,
            exifDigitizedMillis = exifOriginal?.second,
            fileNameMillis = fileNameTimestamp,
            mediaStoreDateTakenMillis = item.dateTakenMillis,
            dateModifiedSeconds = item.dateModifiedSeconds,
            dateAddedSeconds = item.dateAddedSeconds
        )

        if (canCache && captureTimestamp > 0L) {
            synchronized(cacheLock) {
                cache[item.uri] = CachedCaptureDate(
                    name = item.name,
                    dateTakenMillis = item.dateTakenMillis,
                    dateAddedSeconds = item.dateAddedSeconds,
                    dateModifiedSeconds = item.dateModifiedSeconds,
                    sizeBytes = item.sizeBytes,
                    captureTimestampMillis = captureTimestamp
                )
                trimCacheLocked()
            }
        }

        return if (captureTimestamp > 0L && captureTimestamp != item.dateTakenMillis) {
            item.copy(dateTakenMillis = captureTimestamp)
        } else {
            item
        }
    }

    private fun canReadExif(item: MediaItem): Boolean {
        if (item.isVideo) return false
        val extension = item.name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return item.mimeType?.startsWith("image/", ignoreCase = true) == true ||
            extension in exifSupportedExtensions
    }

    /**
     * Returns DateTimeOriginal first, then DateTimeDigitized, then generic DateTime.
     * OffsetTimeOriginal / OffsetTimeDigitized / OffsetTime are applied when present.
     */
    private fun readExifCaptureTimestamp(context: Context, item: MediaItem): Pair<Long?, Long?>? =
        runCatching {
            context.contentResolver.openInputStream(Uri.parse(item.uri))?.use { input ->
                // Read the attributes before closing the stream; some ExifInterface versions
                // defer access to the supplied stream's backing data.
                val exif = ExifInterface(input)
                val original = parseExifDateTimeMillis(
                    dateTime = exif.getAttribute("DateTimeOriginal"),
                    offsetTime = exif.getAttribute("OffsetTimeOriginal"),
                    subSecond = exif.getAttribute("SubSecTimeOriginal")
                )
                val digitized = parseExifDateTimeMillis(
                    dateTime = exif.getAttribute("DateTimeDigitized"),
                    offsetTime = exif.getAttribute("OffsetTimeDigitized"),
                    subSecond = exif.getAttribute("SubSecTimeDigitized")
                )
                val generic = parseExifDateTimeMillis(
                    dateTime = exif.getAttribute("DateTime"),
                    offsetTime = exif.getAttribute("OffsetTime"),
                    subSecond = exif.getAttribute("SubSecTime")
                )

                when {
                    original != null -> original to digitized
                    digitized != null -> null to digitized
                    generic != null -> generic to null
                    else -> null
                }
            }
        }.getOrNull()

    private fun ensureCacheLoaded(context: Context) {
        synchronized(cacheLock) {
            if (cacheLoaded) return
            val file = cacheFile(context)
            if (file.isFile && file.length() > 0L) {
                runCatching {
                    DataInputStream(BufferedInputStream(AtomicFile(file).openRead())).use { input ->
                        require(input.readInt() == CACHE_MAGIC)
                        require(input.readInt() == CACHE_VERSION)
                        val count = input.readInt()
                        require(count in 0..MAX_CACHE_ENTRIES)
                        repeat(count) {
                            val uri = input.readUTF()
                            cache[uri] = CachedCaptureDate(
                                name = input.readUTF(),
                                dateTakenMillis = input.readLong(),
                                dateAddedSeconds = input.readLong(),
                                dateModifiedSeconds = input.readLong(),
                                sizeBytes = input.readLong(),
                                captureTimestampMillis = input.readLong()
                            )
                        }
                    }
                }.onFailure {
                    cache.clear()
                }
            }
            cacheLoaded = true
        }
    }

    private fun persistCache(context: Context) = synchronized(persistenceLock) {
        val entries = synchronized(cacheLock) { cache.entries.map { it.key to it.value } }
        val file = cacheFile(context)
        val parent = file.parentFile ?: return@synchronized
        if (!parent.exists() && !parent.mkdirs()) return@synchronized

        val atomicFile = AtomicFile(file)
        runCatching {
            val stream = atomicFile.startWrite()
            try {
                val output = DataOutputStream(BufferedOutputStream(stream))
                output.writeInt(CACHE_MAGIC)
                output.writeInt(CACHE_VERSION)
                output.writeInt(entries.size)
                entries.forEach { (uri, value) ->
                    output.writeUTF(uri)
                    output.writeUTF(value.name)
                    output.writeLong(value.dateTakenMillis)
                    output.writeLong(value.dateAddedSeconds)
                    output.writeLong(value.dateModifiedSeconds)
                    output.writeLong(value.sizeBytes)
                    output.writeLong(value.captureTimestampMillis)
                }
                output.flush()
                atomicFile.finishWrite(stream)
            } catch (error: Throwable) {
                atomicFile.failWrite(stream)
                throw error
            }
        }
    }

    private fun trimCacheLocked() {
        while (cache.size > MAX_CACHE_ENTRIES) {
            val oldestUri = cache.entries.iterator().run {
                if (hasNext()) next().key else return
            }
            cache.remove(oldestUri)
        }
    }

    private fun cacheFile(context: Context): File =
        File(context.noBackupFilesDir, CACHE_FILE_NAME)

    internal fun chooseCaptureTimestampMillis(
        exifOriginalMillis: Long?,
        exifDigitizedMillis: Long?,
        fileNameMillis: Long?,
        mediaStoreDateTakenMillis: Long,
        dateModifiedSeconds: Long,
        dateAddedSeconds: Long
    ): Long {
        return sequenceOf(
            exifOriginalMillis,
            exifDigitizedMillis,
            fileNameMillis,
            mediaStoreDateTakenMillis,
            dateModifiedSeconds.takeIf { it > 0L }?.times(1_000L),
            dateAddedSeconds.takeIf { it > 0L }?.times(1_000L)
        ).filterNotNull().firstOrNull { it > 0L } ?: 0L
    }

    internal fun parseExifDateTimeMillis(
        dateTime: String?,
        offsetTime: String? = null,
        subSecond: String? = null
    ): Long? {
        val raw = dateTime?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val localDateTime = runCatching {
            LocalDateTime.parse(raw.take(19), exifDateTimeFormatter)
        }.getOrNull() ?: return null
        if (localDateTime.year !in 1970..2100) return null

        val fractionMillis = subSecond.orEmpty()
            .filter(Char::isDigit)
            .take(3)
            .padEnd(3, '0')
            .toIntOrNull() ?: 0
        val withSubseconds = localDateTime.withNano(fractionMillis * 1_000_000)
        val offset = offsetTime?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { runCatching { ZoneOffset.of(it) }.getOrNull() }

        return runCatching {
            if (offset != null) {
                withSubseconds.toInstant(offset).toEpochMilli()
            } else {
                withSubseconds.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            }
        }.getOrNull()?.takeIf { it > 0L }
    }

    internal fun parseFileNameCaptureTimestamp(name: String): Long? {
        val match = fileDatePattern.find(name) ?: return null
        val year = match.groupValues[1].toIntOrNull() ?: return null
        val month = match.groupValues[2].toIntOrNull() ?: return null
        val day = match.groupValues[3].toIntOrNull() ?: return null
        if (year !in 1970..2100) return null

        val hour = match.groupValues[4].takeIf { it.isNotEmpty() }?.toIntOrNull() ?: 0
        val minute = match.groupValues[5].takeIf { it.isNotEmpty() }?.toIntOrNull() ?: 0
        val second = match.groupValues[6].takeIf { it.isNotEmpty() }?.toIntOrNull() ?: 0
        val localDateTime = runCatching {
            LocalDateTime.of(year, month, day, hour, minute, second)
        }.getOrNull() ?: return null

        return runCatching {
            localDateTime.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        }.getOrNull()?.takeIf { it > 0L }
    }
}
