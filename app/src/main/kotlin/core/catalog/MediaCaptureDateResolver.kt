package com.amresalehin.emregallery.core.catalog

import android.content.ContentUris
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.AtomicFile
import android.util.Xml
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.StringReader
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.format.ResolverStyle
import java.util.LinkedHashMap
import java.util.Locale

internal data class TakeoutCaptureTimestamp(
    val timestampMillis: Long,
    val isPhotoTakenTime: Boolean
)

internal fun isUsableMediaStoreCaptureDate(timestampMillis: Long): Boolean =
    timestampMillis in 1L..4_102_444_800_000L

internal fun hasUsableMediaStoreCaptureDate(item: MediaItem): Boolean =
    isUsableMediaStoreCaptureDate(item.mediaStoreDateTakenMillis ?: item.dateTakenMillis)

internal fun captureDateCacheFingerprintMatches(
    cachedName: String,
    cachedDateTakenMillis: Long,
    cachedCaptureTimestampMillis: Long,
    cachedDateAddedSeconds: Long,
    cachedDateModifiedSeconds: Long,
    cachedSizeBytes: Long,
    item: MediaItem
): Boolean {
    val rawDateTakenMillis = item.mediaStoreDateTakenMillis
    val dateTakenMatches = if (rawDateTakenMillis != null) {
        cachedDateTakenMillis == rawDateTakenMillis
    } else {
        // Legacy snapshots did not preserve raw DATE_TAKEN. Accept their resolved timestamp
        // until the next MediaStore page refreshes the snapshot with the raw source value.
        cachedDateTakenMillis == item.dateTakenMillis ||
            cachedCaptureTimestampMillis == item.dateTakenMillis
    }
    return cachedName == item.name &&
        dateTakenMatches &&
        cachedDateAddedSeconds == item.dateAddedSeconds &&
        cachedDateModifiedSeconds == item.dateModifiedSeconds &&
        cachedSizeBytes == item.sizeBytes
}

/**
 * Resolves capture dates using Android's indexed MediaStore timestamp as the fast path.
 * EXIF/XMP and Google Photos Takeout metadata are read only when the indexed date is missing,
 * except Takeout sidecars, which remain authoritative inside Google Photos export folders.
 *
 * MediaRepository resolves each page on Dispatchers.IO before publishing it to the gallery.
 * A bounded persistent cache avoids reopening unchanged media during later loads and refreshes.
 */
object MediaCaptureDateResolver {
    private const val CACHE_FILE_NAME = "media_capture_dates.bin"
    private const val CACHE_MAGIC = 0x454D4443 // EMDC
    private const val CACHE_VERSION = 4
    private const val MAX_CACHE_ENTRIES = 50_000
    // Avoid rewriting the entire persistent map after every 400-item gallery page.
    private const val CACHE_PERSIST_ENTRY_INTERVAL = 1_600
    private const val RESOLVE_CHUNK_SIZE = 24
    private const val RESOLVE_PARALLEL_CHUNKS = 4
    private const val MAX_SIDECAR_BYTES = 512 * 1024
    private const val SIDECAR_QUERY_NAME_CHUNK_SIZE = 400

    private val cacheLock = Any()
    private val persistenceLock = Any()
    // Prevent overlapping startup/refresh passes from parsing the same uncached files twice.
    private val resolutionMutex = Mutex()
    private val cache = LinkedHashMap<String, CachedCaptureDate>(256, 0.75f, true)
    private var cacheLoaded = false
    // Protected by cacheLock. Persist only after cache entries actually change.
    private var cacheDirty = false
    private var cacheDirtyEntryCount = 0

    private val exifDateTimeFormatter: DateTimeFormatter =
        DateTimeFormatterBuilder()
            .appendPattern("uuuu:MM:dd HH:mm:ss")
            .toFormatter(Locale.US)
            .withResolverStyle(ResolverStyle.STRICT)

    private val fileDatePattern = Regex(
        "(?<!\\d)((?:18|19|20|21)\\d{2})[-_.]?([01]\\d)[-_.]?([0-3]\\d)(?:[T _-]?([0-2]\\d)[-_.:]?([0-5]\\d)(?:[-_.:]?([0-5]\\d))?)?(?!\\d)"
    )

    private val exifSupportedExtensions = setOf(
        "jpg", "jpeg", "tif", "tiff", "png", "webp", "heic", "heif", "avif",
        "dng", "cr2", "nef", "nrw", "arw", "orf", "rw2", "pef", "srw", "raf"
    )

    private data class CachedCaptureDate(
        val name: String,
        val dateTakenMillis: Long,
        val dateAddedSeconds: Long,
        val dateModifiedSeconds: Long,
        val sizeBytes: Long,
        val captureTimestampMillis: Long,
        /** 0 = Takeout override, 1 = MediaStore, 2 = embedded metadata, 3 = filename, 4 = modified, 5 = added, 6 = none. */
        val sourceRank: Int
    ) {
        fun matches(item: MediaItem): Boolean =
            captureDateCacheFingerprintMatches(
                cachedName = name,
                cachedDateTakenMillis = dateTakenMillis,
                cachedCaptureTimestampMillis = captureTimestampMillis,
                cachedDateAddedSeconds = dateAddedSeconds,
                cachedDateModifiedSeconds = dateModifiedSeconds,
                cachedSizeBytes = sizeBytes,
                item = item
            )
    }

    suspend fun resolveCaptureDates(context: Context, items: List<MediaItem>): List<MediaItem> {
        resolutionMutex.lock()
        try {
            return withContext(Dispatchers.IO) {
            if (items.isEmpty()) return@withContext items
            ensureCacheLoaded(context)

            // Resolve cache hits before any sidecar query or media-file open. The snapshot stores
            // the final capture timestamp in dateTakenMillis, so cache matching accepts either
            // the original MediaStore value or that already-resolved value.
            val resolved = arrayOfNulls<MediaItem>(items.size)
            val matchingCacheEntries = arrayOfNulls<CachedCaptureDate>(items.size)
            val unresolved = ArrayList<Pair<Int, MediaItem>>()
            items.forEachIndexed { index, media ->
                val cached = synchronized(cacheLock) { cache[media.uri] }
                val matches = cached != null && cached.matches(media)
                val isGooglePhotosExport = media.relativePath.contains("Google Photos", ignoreCase = true)
                if (matches && !isGooglePhotosExport) {
                    resolved[index] = media.copy(dateTakenMillis = cached!!.captureTimestampMillis)
                } else {
                    if (matches) matchingCacheEntries[index] = cached
                    unresolved += index to media
                }
            }

            // MediaStore DATE_TAKEN is already Android's indexed capture timestamp for the
            // normal camera-library case. Only files with no usable indexed date need the
            // slower EXIF/XMP/video-metadata fallback. Google Photos folders are also checked
            // for photoTakenTime, which is the one Takeout field allowed to override that date.
            val metadataFallbackItems = unresolved.map { it.second }.filter { media ->
                !hasUsableMediaStoreCaptureDate(media) ||
                    media.relativePath.contains("Google Photos", ignoreCase = true)
            }
            val takeoutDates = loadTakeoutSidecarDates(context, metadataFallbackItems)
            unresolved.chunked(RESOLVE_CHUNK_SIZE)
                .chunked(RESOLVE_PARALLEL_CHUNKS)
                .forEach { chunkBatch ->
                    val batch = coroutineScope {
                        chunkBatch.map { chunk ->
                            async(Dispatchers.IO) {
                                chunk.map { (index, media) ->
                                    val takeoutDate = takeoutDates[media.uri]
                                    val cached = matchingCacheEntries[index]
                                    index to runCatching {
                                        if (cached != null && takeoutDate?.isPhotoTakenTime != true) {
                                            // A new/updated photoTakenTime sidecar can replace a
                                            // cache hit; creationTime alone cannot invalidate it.
                                            media.copy(dateTakenMillis = cached.captureTimestampMillis)
                                        } else {
                                            resolveOne(context, media, takeoutDate)
                                        }
                                    }.getOrDefault(media)
                                }
                            }
                        }.awaitAll()
                    }
                    batch.flatten().forEach { (index, media) -> resolved[index] = media }
                }

                persistCache(context)
                resolved.mapIndexed { index, media -> media ?: items[index] }
            }
        } finally {
            resolutionMutex.unlock()
        }
    }

    /** Persist any recent cache misses after a completed gallery refresh or page scan. */
    suspend fun flushCache(context: Context) {
        resolutionMutex.lock()
        try {
            withContext(Dispatchers.IO) {
                ensureCacheLoaded(context)
                persistCache(context, force = true)
            }
        } finally {
            resolutionMutex.unlock()
        }
    }

    private fun resolveOne(
        context: Context,
        item: MediaItem,
        takeoutDate: TakeoutCaptureTimestamp?
    ): MediaItem {
        val rawDateTakenMillis = item.mediaStoreDateTakenMillis ?: item.dateTakenMillis
        val mediaStoreCaptureMillis = rawDateTakenMillis.takeIf(::isUsableMediaStoreCaptureDate)
        val takeoutCaptureMillis = takeoutDate?.timestampMillis
            ?.takeIf(::isUsableMediaStoreCaptureDate)
        val takeoutIsAuthoritative = takeoutCaptureMillis != null &&
            takeoutDate?.isPhotoTakenTime == true &&
            item.relativePath.contains("Google Photos", ignoreCase = true)

        // Do not open media files just to rediscover a timestamp already indexed by Android.
        // For a Takeout export, its photoTakenTime sidecar overrides the provider date when found.
        val embeddedMillis = if (mediaStoreCaptureMillis == null && !takeoutIsAuthoritative) {
            readEmbeddedCaptureTimestamp(context, item)
        } else {
            null
        }
        val effectiveTakeoutMillis = takeoutCaptureMillis.takeIf {
            takeoutIsAuthoritative || mediaStoreCaptureMillis == null
        }
        val effectiveMediaStoreMillis = mediaStoreCaptureMillis.takeIf {
            effectiveTakeoutMillis == null
        } ?: 0L
        val fileNameMillis = if (
            mediaStoreCaptureMillis == null && embeddedMillis == null && effectiveTakeoutMillis == null
        ) {
            parseFileNameCaptureTimestamp(item.name)
        } else {
            null
        }
        val captureTimestamp = chooseCaptureTimestampMillis(
            embeddedMillis = embeddedMillis,
            takeoutMillis = effectiveTakeoutMillis,
            fileNameMillis = fileNameMillis,
            mediaStoreDateTakenMillis = effectiveMediaStoreMillis,
            dateModifiedSeconds = item.dateModifiedSeconds,
            dateAddedSeconds = item.dateAddedSeconds
        )

        val sourceRank = when {
            effectiveTakeoutMillis != null && effectiveTakeoutMillis > 0L -> 0
            effectiveMediaStoreMillis > 0L -> 1
            embeddedMillis != null && embeddedMillis > 0L -> 2
            fileNameMillis != null && fileNameMillis > 0L -> 3
            item.dateModifiedSeconds > 0L -> 4
            item.dateAddedSeconds > 0L -> 5
            else -> 6
        }

        // Store successful, fallback, and no-date resolutions alike. This makes each item
        // incur one metadata read per file fingerprint rather than one read per gallery load.
        if (item.uri.isNotBlank()) {
            synchronized(cacheLock) {
                val entry = CachedCaptureDate(
                    name = item.name,
                    dateTakenMillis = rawDateTakenMillis,
                    dateAddedSeconds = item.dateAddedSeconds,
                    dateModifiedSeconds = item.dateModifiedSeconds,
                    sizeBytes = item.sizeBytes,
                    captureTimestampMillis = captureTimestamp,
                    sourceRank = sourceRank
                )
                if (cache[item.uri] != entry) {
                    cache[item.uri] = entry
                    cacheDirty = true
                    cacheDirtyEntryCount++
                    trimCacheLocked()
                }
            }
        }

        return if (captureTimestamp > 0L && captureTimestamp != item.dateTakenMillis) {
            item.copy(dateTakenMillis = captureTimestamp)
        } else {
            item
        }
    }

    private fun readEmbeddedCaptureTimestamp(context: Context, item: MediaItem): Long? {
        if (item.isVideo) return readVideoCaptureTimestamp(context, item)
        if (!canReadExif(item)) return null

        return runCatching {
            context.contentResolver.openInputStream(Uri.parse(item.uri))?.use { input ->
                val exif = ExifInterface(input)
                val xmpDates = parseXmpDates(exif.getAttributeBytes(ExifInterface.TAG_XMP))
                val exifOriginal = parseExifDateTimeMillis(
                    exif.getAttribute("DateTimeOriginal"),
                    exif.getAttribute("OffsetTimeOriginal"),
                    exif.getAttribute("SubSecTimeOriginal")
                )
                val exifDigitized = parseExifDateTimeMillis(
                    exif.getAttribute("DateTimeDigitized"),
                    exif.getAttribute("OffsetTimeDigitized"),
                    exif.getAttribute("SubSecTimeDigitized")
                )
                val exifGeneric = parseExifDateTimeMillis(
                    exif.getAttribute("DateTime"),
                    exif.getAttribute("OffsetTime"),
                    exif.getAttribute("SubSecTime")
                )

                // AndroidX exposes EXIF and raw XMP. Other galleries also check IPTC IIM, which this
                // lightweight Android API does not expose.
                sequenceOf(
                    xmpDates["datetimeoriginal"],
                    exifOriginal,
                    xmpDates["datecreated"],
                    xmpDates["datetimedigitized"],
                    exifDigitized,
                    xmpDates["createdate"],
                    xmpDates["metadatadate"],
                    xmpDates["datetime"],
                    exifGeneric,
                    xmpDates["modifydate"]
                ).filterNotNull().firstOrNull { it > 0L }
            }
        }.getOrNull()
    }

    private fun readVideoCaptureTimestamp(context: Context, item: MediaItem): Long? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, Uri.parse(item.uri))
            parseMetadataDateTimeMillis(
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE)
            )
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            runCatching { android.util.Log.w("MediaCaptureDateResolver", "Suppressed exception: ${e.message}", e) }
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun canReadExif(item: MediaItem): Boolean {
        if (item.isVideo) return false
        val extension = item.name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return item.mimeType?.startsWith("image/", ignoreCase = true) == true ||
            extension in exifSupportedExtensions
    }

    /** Reads XMP date properties stored as RDF attributes or element text. */
    internal fun parseXmpDates(xmpBytes: ByteArray?): Map<String, Long> {
        if (xmpBytes == null || xmpBytes.isEmpty()) return emptyMap()
        val values = LinkedHashMap<String, Long>()
        runCatching {
            val parser = Xml.newPullParser()
            parser.setInput(StringReader(String(xmpBytes, Charsets.UTF_8)))
            var activeProperty: String? = null
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                when (event) {
                    XmlPullParser.START_TAG -> {
                        activeProperty = normalizeXmpProperty(parser.name)
                        for (index in 0 until parser.attributeCount) {
                            val property = normalizeXmpProperty(parser.getAttributeName(index))
                            parseMetadataDateTimeMillis(parser.getAttributeValue(index))?.let {
                                values.putIfAbsent(property, it)
                            }
                        }
                    }
                    XmlPullParser.TEXT, XmlPullParser.CDSECT -> {
                        val property = activeProperty
                        if (property != null) {
                            parseMetadataDateTimeMillis(parser.text)?.let {
                                values.putIfAbsent(property, it)
                            }
                        }
                    }
                    XmlPullParser.END_TAG -> activeProperty = null
                }
                event = parser.next()
            }
        }
        return values
    }

    private fun normalizeXmpProperty(name: String): String =
        name.substringAfter(':').trim().lowercase(Locale.ROOT)

    /**
     * Google Photos Takeout stores photoTakenTime in sibling JSON sidecars. Search each folder
     * once for all candidate sidecar names; scoped-storage restrictions are handled as best effort.
     */
    private fun loadTakeoutSidecarDates(
        context: Context,
        items: List<MediaItem>
    ): Map<String, TakeoutCaptureTimestamp> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return emptyMap()
        val result = HashMap<String, TakeoutCaptureTimestamp>()
        val groups = items.filter { it.relativePath.isNotBlank() }.groupBy { media ->
            val volume = Uri.parse(media.uri).pathSegments.firstOrNull().orEmpty().ifBlank { "external" }
            volume to media.relativePath
        }

        for ((folder, folderItems) in groups) {
            val (volumeName, relativePath) = folder
            val candidateToItem = LinkedHashMap<String, MediaItem>()
            folderItems.forEach { media ->
                takeoutSidecarNames(media.name).forEach { name ->
                    candidateToItem.putIfAbsent(name, media)
                }
            }
            if (candidateToItem.isEmpty()) continue

            val fileCollection = MediaStore.Files.getContentUri(volumeName)
            // Keep the IN clause comfortably below SQLite's bind-variable limit, even when
            // each media item has several possible Google Takeout sidecar names.
            candidateToItem.keys.toList().chunked(SIDECAR_QUERY_NAME_CHUNK_SIZE).forEach { names ->
                val placeholders = names.joinToString(",") { "?" }
                val selection =
                    "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND " +
                        "${MediaStore.MediaColumns.DISPLAY_NAME} IN ($placeholders)"
                val selectionArgs = arrayOf(relativePath, *names.toTypedArray())

                runCatching {
                    context.contentResolver.query(
                        fileCollection,
                        arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME),
                        selection,
                        selectionArgs,
                        null
                    )?.use { cursor ->
                        val idColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                        val nameColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                        while (cursor.moveToNext()) {
                            val sidecarName = cursor.getString(nameColumn) ?: continue
                            val media = candidateToItem[sidecarName] ?: continue
                            if (result.containsKey(media.uri)) continue
                            val sidecarUri = ContentUris.withAppendedId(fileCollection, cursor.getLong(idColumn))
                            val timestamp = readTakeoutSidecarTimestamp(context, sidecarUri)
                            if (timestamp != null) result[media.uri] = timestamp
                        }
                    }
                }
            }
        }
        return result
    }

    internal fun takeoutSidecarNames(fileName: String): List<String> {
        val base = fileName.substringBeforeLast('.', fileName)
        val clipped = fileName.take(46)
        return linkedSetOf(
            "$fileName.json",
            "$fileName.supplemental-metadata.json",
            "$base.json",
            "$base.supplemental-metadata.json",
            "$clipped.supplemental-metadata.json"
        ).toList()
    }

    private fun readTakeoutSidecarTimestamp(context: Context, uri: Uri): TakeoutCaptureTimestamp? =
        runCatching {
            val text = context.contentResolver.openInputStream(uri)?.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8 * 1024)
                while (output.size() <= MAX_SIDECAR_BYTES) {
                    val remaining = MAX_SIDECAR_BYTES + 1 - output.size()
                    val count = input.read(buffer, 0, minOf(buffer.size, remaining))
                    if (count < 0) break
                    output.write(buffer, 0, count)
                }
                val bytes = output.toByteArray()
                if (bytes.size > MAX_SIDECAR_BYTES) null else String(bytes, Charsets.UTF_8)
            } ?: return@runCatching null
            parseTakeoutCaptureTimestamp(text)
        }.getOrNull()

    internal fun parseTakeoutTimestampMillis(jsonText: String): Long? =
        parseTakeoutCaptureTimestamp(jsonText)?.timestampMillis

    internal fun parseTakeoutCaptureTimestamp(jsonText: String): TakeoutCaptureTimestamp? {
        // Google Takeout stores these values as JSON strings. Avoid android.org.json here:
        // its methods are framework stubs in local JVM tests and throw "not mocked".
        fun timestampFor(key: String): Long? {
            val pattern = Regex(
                "\"" + Regex.escape(key) + "\"\\s*:\\s*\\{[^}]*?\"timestamp\"\\s*:\\s*(?:\"(\\d+)\"|(\\d+))"
            )
            val match = pattern.find(jsonText) ?: return null
            val raw = match.groupValues[1].ifEmpty { match.groupValues[2] }
            return raw.toLongOrNull()
                ?.takeIf { it in 1L..4_102_444_800L }
                ?.times(1_000L)
        }

        timestampFor("photoTakenTime")?.let { return TakeoutCaptureTimestamp(it, true) }
        timestampFor("creationTime")?.let { return TakeoutCaptureTimestamp(it, false) }
        return null
    }

    private fun ensureCacheLoaded(context: Context) {
        synchronized(cacheLock) {
            if (cacheLoaded) return
            val file = cacheFile(context)
            if (file.isFile && file.length() > 0L) {
                runCatching {
                    DataInputStream(BufferedInputStream(AtomicFile(file).openRead())).use { input ->
                        require(input.readInt() == CACHE_MAGIC)
                        val storedVersion = input.readInt()
                        // Version 3 has the same serialized entry layout. Keep those existing
                        // EXIF results instead of forcing a full-library reparse on upgrade.
                        require(storedVersion in 3..CACHE_VERSION)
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
                                captureTimestampMillis = input.readLong(),
                                sourceRank = input.readInt()
                            )
                        }
                    }
                }.onFailure { cache.clear() }
            }
            cacheLoaded = true
        }
    }

    private fun persistCache(context: Context, force: Boolean = false) = synchronized(persistenceLock) {
        val file = cacheFile(context)
        var shouldWrite = false
        val entries = synchronized(cacheLock) {
            val cacheFileMissing = !file.isFile || file.length() <= 0L
            if (!cacheDirty ||
                (!force && !cacheFileMissing && cacheDirtyEntryCount < CACHE_PERSIST_ENTRY_INTERVAL)
            ) {
                emptyList()
            } else {
                cacheDirty = false
                cacheDirtyEntryCount = 0
                shouldWrite = true
                cache.entries.map { it.key to it.value }
            }
        }
        if (!shouldWrite) return@synchronized

        val parent = file.parentFile ?: run {
            synchronized(cacheLock) {
                cacheDirty = true
                cacheDirtyEntryCount = maxOf(cacheDirtyEntryCount, CACHE_PERSIST_ENTRY_INTERVAL)
            }
            return@synchronized
        }
        if (!parent.exists() && !parent.mkdirs()) {
            synchronized(cacheLock) {
                cacheDirty = true
                cacheDirtyEntryCount = maxOf(cacheDirtyEntryCount, CACHE_PERSIST_ENTRY_INTERVAL)
            }
            return@synchronized
        }
        val atomicFile = AtomicFile(file)
        val writeResult = runCatching {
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
                    output.writeInt(value.sourceRank)
                }
                output.flush()
                atomicFile.finishWrite(stream)
            } catch (error: Throwable) {
                atomicFile.failWrite(stream)
                throw error
            }
        }
        if (writeResult.isFailure) {
            synchronized(cacheLock) {
                cacheDirty = true
                cacheDirtyEntryCount = maxOf(cacheDirtyEntryCount, CACHE_PERSIST_ENTRY_INTERVAL)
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

    internal fun cacheFile(context: Context): File =
        File(context.noBackupFilesDir, CACHE_FILE_NAME)

    fun clearCache(context: Context): Long {
        synchronized(cacheLock) {
            cache.clear()
            cacheLoaded = false
            cacheDirty = false
            cacheDirtyEntryCount = 0
        }
        return synchronized(persistenceLock) {
            val file = cacheFile(context.applicationContext)
            val size = if (file.isFile) file.length() else 0L
            val deleted = runCatching { file.delete() }.getOrDefault(false)
            if (deleted) size else 0L
        }
    }

    internal fun chooseCaptureTimestampMillis(
        embeddedMillis: Long?,
        takeoutMillis: Long?,
        fileNameMillis: Long?,
        mediaStoreDateTakenMillis: Long,
        dateModifiedSeconds: Long,
        dateAddedSeconds: Long
    ): Long =
        sequenceOf(
            mediaStoreDateTakenMillis.takeIf(::isUsableMediaStoreCaptureDate),
            embeddedMillis,
            takeoutMillis,
            fileNameMillis,
            dateModifiedSeconds.takeIf { it > 0L }?.times(1_000L),
            dateAddedSeconds.takeIf { it > 0L }?.times(1_000L)
        ).filterNotNull().firstOrNull { it > 0L } ?: 0L

    internal fun parseExifDateTimeMillis(
        dateTime: String?,
        offsetTime: String? = null,
        subSecond: String? = null
    ): Long? {
        val raw = dateTime?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val localDateTime = runCatching { LocalDateTime.parse(raw.take(19), exifDateTimeFormatter) }
            .getOrNull() ?: return null
        if (localDateTime.year !in 1800..2100 || localDateTime.year == 4501) return null

        val fractionMillis = subSecond.orEmpty()
            .filter(Char::isDigit).take(3).padEnd(3, '0').toIntOrNull() ?: 0
        val withSubseconds = localDateTime.withNano(fractionMillis * 1_000_000)
        val offset = offsetTime?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { runCatching { ZoneOffset.of(it) }.getOrNull() }

        return runCatching {
            if (offset != null) withSubseconds.toInstant(offset).toEpochMilli()
            else withSubseconds.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        }.getOrNull()?.takeIf { it > 0L }
    }

    internal fun parseMetadataDateTimeMillis(value: String?): Long? {
        val raw = value?.trim()?.trim('"', '\'')?.takeIf { it.isNotEmpty() } ?: return null
        if (raw.startsWith("4501-01-01") || raw.startsWith("0000")) return null
        if (raw.matches(Regex("\\d{4}:\\d{2}:\\d{2} \\d{2}:\\d{2}:\\d{2}.*"))) {
            return parseExifDateTimeMillis(raw)
        }

        // QuickTime commonly uses yyyyMMdd'T'HHmmss[.SSS]Z.
        val quickTime = Regex("(\\d{4})(\\d{2})(\\d{2})T(\\d{2})(\\d{2})(\\d{2})(?:\\.(\\d+))?(Z)?")
            .matchEntire(raw)
        if (quickTime != null) {
            val values = (1..6).map { quickTime.groupValues[it].toInt() }
            val nano = quickTime.groupValues[7].take(3).padEnd(3, '0').toIntOrNull()?.times(1_000_000) ?: 0
            val local = runCatching {
                LocalDateTime.of(values[0], values[1], values[2], values[3], values[4], values[5], nano)
            }.getOrNull() ?: return null
            if (values[0] !in 1800..2100) return null
            return runCatching {
                if (quickTime.groupValues[8] == "Z") local.toInstant(ZoneOffset.UTC).toEpochMilli()
                else local.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            }.getOrNull()?.takeIf { it > 0L }
        }

        return runCatching { OffsetDateTime.parse(raw).toInstant().toEpochMilli() }
            .getOrNull()?.takeIf { isValidEpochMillis(it) }
            ?: runCatching { Instant.parse(raw).toEpochMilli() }
                .getOrNull()?.takeIf { isValidEpochMillis(it) }
            ?: runCatching { LocalDateTime.parse(raw).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() }
                .getOrNull()?.takeIf { isValidEpochMillis(it) }
            ?: runCatching { LocalDate.parse(raw).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() }
                .getOrNull()?.takeIf { isValidEpochMillis(it) }
            ?: runCatching { YearMonth.parse(raw).atDay(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() }
                .getOrNull()?.takeIf { isValidEpochMillis(it) }
    }

    private fun isValidEpochMillis(timestamp: Long): Boolean =
        timestamp > 0L && timestamp <= 4_102_444_800_000L

    internal fun parseFileNameCaptureTimestamp(name: String): Long? {
        val match = fileDatePattern.find(name) ?: return null
        val year = match.groupValues[1].toIntOrNull() ?: return null
        val month = match.groupValues[2].toIntOrNull() ?: return null
        val day = match.groupValues[3].toIntOrNull() ?: return null
        if (year !in 1800..2100) return null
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
