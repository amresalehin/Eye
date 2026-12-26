package com.amresalehin.emregallery.studio.batchorganizer

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.location.Geocoder
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import com.amresalehin.emregallery.files.explorer.FileExplorerEngine
import com.amresalehin.emregallery.files.rclone.RcloneEngine
import com.amresalehin.emregallery.files.rclone.RcloneEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext
import kotlin.math.abs

/**
 * Core execution and preview engine for Emre Batch Organizer.
 * Implements all batch renaming, folder organization, local/SD/SMB moving,
 * conditional EXIF editing, date/timezone shifting, filename-date parsing,
 * file-mtime fixing, GPX geotagging, EXIF thumbnail embedding, WebP/JPEG
 * optimization, manual review application, undo reversal, and Tasker broadcasts.
 */
object BatchOrganizerEngine {

    const val ACTION_FINISHED = "com.amresalehin.emregallery.batch.ACTION_FINISHED"
    const val EXTRA_ACTION_TYPE = "ACTION_TYPE"
    const val EXTRA_ACTION_PRESET = "ACTION_PRESET"
    const val EXTRA_PROCESSED_COUNT = "PROCESSED_COUNT"
    const val EXTRA_FAILED_COUNT = "FAILED_COUNT"
    const val EXTRA_STATUS = "STATUS"

    private val IMAGE_EXTENSIONS = setOf(
        "jpg", "jpeg", "png", "webp", "heic", "heif", "avif", "bmp", "gif",
        "dng", "cr2", "cr3", "nef", "arw", "orf", "rw2", "raf", "tif", "tiff"
    )
    private val VIDEO_EXTENSIONS = setOf(
        "mp4", "mkv", "mov", "avi", "webm", "3gp", "m4v", "mts", "m2ts", "ts", "wmv", "flv"
    )
    private val EXIF_WRITABLE_EXTENSIONS = setOf("jpg", "jpeg", "webp", "png", "dng")

    private val RANDOM_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789"
    private val secureRandom = SecureRandom()

    // Grid-rounded (~1.1 km) reverse-geocoding cache to avoid repeated Geocoder IPC calls
    private data class GeoPlace(val country: String, val state: String, val city: String, val sublocation: String)
    private val geocodeCache = ConcurrentHashMap<String, GeoPlace>()

    // Bounded in-memory EXIF cache keyed by "path|mtime|size" so Preview -> Run skips duplicate disk reads
    private data class CachedMetadata(val meta: BatchFileMetadata, val hasLocationNames: Boolean)
    private const val MAX_METADATA_CACHE_ENTRIES = 100_000
    private val metadataCache = ConcurrentHashMap<String, CachedMetadata>()

    private val workerConcurrency: Int = Runtime.getRuntime().availableProcessors().coerceIn(4, 8)
    @OptIn(ExperimentalCoroutinesApi::class)
    private val parallelIoDispatcher = Dispatchers.IO.limitedParallelism(workerConcurrency)

    private val CUSTOM_DT_TOKEN_REGEX = Regex("""\{DT:([^}]+)\}""")
    private val EXIF_ONLY_TOKENS = listOf(
        "{MAKE}", "{MODEL}", "{LENS}", "{ISO}", "{FSTOP}", "{SHUTTER}", "{FOCAL}",
        "{WIDTH}", "{HEIGHT}", "{RES}", "{ORIENTATION}", "{ARTIST}", "{COPYRIGHT}",
        "{COUNTRY}", "{STATE}", "{CITY}", "{SUBLOCATION}", "{LAT}", "{LON}"
    )
    private val DATE_TOKENS = listOf(
        "{DT:", "{YYYY}", "{YY}", "{MM}", "{DD}", "{HH}", "{mm}", "{ss}", "{SSS}",
        "{DATE}", "{TIME}", "{DATETIME}", "{DAY_NAME}", "{MONTH_NAME}", "{EPOCH}"
    )

    internal fun clearMetadataCache() {
        metadataCache.clear()
    }

    private fun invalidateMetadataCache(path: String) {
        val prefix = "$path|"
        metadataCache.keys.removeIf { it.startsWith(prefix) }
    }

    /**
     * Fast-path gate: returns false when a preset does not require reading EXIF headers from disk
     * (e.g. filename-only renames, local/SMB moves or WebP optimization without EXIF conditions).
     */
    internal fun needsExifExtraction(preset: BatchPreset): Boolean {
        if (preset.filter.exifConditions.isNotEmpty()) return true
        return when (preset.actionType) {
            BatchActionType.RENAME -> {
                val cfg = preset.renameConfig
                if (cfg.sortOrder == BatchSortOrder.EXIF_DATE_ASC || cfg.sortOrder == BatchSortOrder.EXIF_DATE_DESC) {
                    return true
                }
                if (cfg.randomizeLength > 0) return false
                templateNeedsExif(cfg.formatTemplate)
            }
            BatchActionType.ORGANIZE -> templateNeedsExif(preset.organizeConfig.folderTemplate)
            BatchActionType.MOVE_COPY -> false
            BatchActionType.EXIF_EDIT -> false
            BatchActionType.DATE_SHIFT -> true
            BatchActionType.DATE_SET_INCREMENT -> {
                val ord = preset.dateSetIncrementConfig.sortOrder
                ord == BatchSortOrder.EXIF_DATE_ASC || ord == BatchSortOrder.EXIF_DATE_DESC
            }
            BatchActionType.PARSE_DATE_FROM_FILENAME -> preset.filenameDateConfig.onlyIfExifMissing
            BatchActionType.FIX_FILE_MODIFIED_DATE -> true
            BatchActionType.GPX_GEOTAG -> true
            BatchActionType.ADD_EXIF_THUMBNAILS -> preset.thumbnailConfig.onlyWhenMissing
            BatchActionType.OPTIMIZE_IMAGES -> false
            BatchActionType.MANUAL_REVIEW -> false
        }
    }

    private fun templateNeedsExif(template: String): Boolean {
        if (template.isBlank()) return false
        return EXIF_ONLY_TOKENS.any { template.contains(it) } || DATE_TOKENS.any { template.contains(it) }
    }

    /**
     * Lock-free work-stealing parallel executor with fixed worker coroutines (zero coroutine-per-file allocation).
     */
    private suspend fun <T> parallelForEachIndexed(
        items: List<T>,
        concurrency: Int = workerConcurrency,
        block: suspend (index: Int, item: T) -> Unit
    ) {
        if (items.isEmpty()) return
        val workers = concurrency.coerceIn(1, items.size)
        if (workers == 1) {
            for (i in items.indices) {
                coroutineContext.ensureActive()
                block(i, items[i])
            }
            return
        }
        val cursor = AtomicInteger(0)
        coroutineScope {
            repeat(workers) {
                launch(parallelIoDispatcher) {
                    while (true) {
                        coroutineContext.ensureActive()
                        val idx = cursor.getAndIncrement()
                        if (idx >= items.size) break
                        block(idx, items[idx])
                    }
                }
            }
        }
    }

    val AVAILABLE_RENAME_TOKENS = listOf(
        "{DT:yyyyMMdd_HHmmss}" to "Full date & time",
        "{YYYY}" to "Year (4-digit)",
        "{MM}" to "Month (01–12)",
        "{DD}" to "Day (01–31)",
        "{HH}" to "Hour (00–23)",
        "{mm}" to "Minute",
        "{ss}" to "Second",
        "{MODEL}" to "Camera model",
        "{MAKE}" to "Camera make",
        "{CITY}" to "City (GPS)",
        "{COUNTRY}" to "Country (GPS)",
        "{NAME}" to "Original name",
        "{PARENT}" to "Parent folder",
        "{COUNTER}" to "Counter",
        "{RES}" to "Resolution",
        "{ISO}" to "ISO",
        "{RANDOM}" to "Random ID"
    )

    val AVAILABLE_FOLDER_TOKENS = listOf(
        "{YYYY}/{YYYY-MM}" to "Year / Year-Month",
        "{YYYY}/{YYYY-MM-DD}" to "Year / Date",
        "{YYYY}/{MONTH_NAME}" to "Year / Month Name",
        "{COUNTRY}/{CITY}" to "Country / City",
        "{COUNTRY}/{STATE}/{CITY}" to "Country / State / City",
        "{MAKE}/{MODEL}" to "Make / Camera Model",
        "{EXT}" to "File Extension"
    )

    // --- File Discovery & Filtering ---

    private class CompiledBasicFilter(val filter: BatchFileFilter) {
        val customExts: Set<String> = filter.customExtensions
            .map { it.trim().trimStart('.').lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }
            .toHashSet()
        val includeKeywords: List<String> = filter.includeKeywords
            .map { it.trim().lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }
        val excludeKeywords: List<String> = filter.excludeKeywords
            .map { it.trim().lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }
        val filenameRegex: Regex? = filter.filenameRegex.takeIf { it.isNotBlank() }?.let {
            runCatching { Regex(it) }.getOrNull()
        }
        val checkSize: Boolean = filter.minSizeBytes != null || filter.maxSizeBytes != null

        fun matches(file: File): Boolean =
            matchesNameAndSize(file.name, if (checkSize) file.length() else -1L)

        fun matchesRemote(name: String, size: Long): Boolean {
            if (!filter.includeHidden && name.startsWith(".")) return false
            return matchesNameAndSize(name, size)
        }

        private fun matchesNameAndSize(name: String, size: Long): Boolean {
            val dotIdx = name.lastIndexOf('.')
            val ext = if (dotIdx > 0 && dotIdx < name.lastIndex) name.substring(dotIdx + 1).lowercase(Locale.ROOT) else ""
            val scopeOk = when (filter.mediaScope) {
                BatchMediaScope.ALL -> true
                BatchMediaScope.IMAGES -> ext in IMAGE_EXTENSIONS
                BatchMediaScope.VIDEOS -> ext in VIDEO_EXTENSIONS
                BatchMediaScope.MEDIA -> ext in IMAGE_EXTENSIONS || ext in VIDEO_EXTENSIONS
                BatchMediaScope.CUSTOM -> customExts.isEmpty() || ext in customExts
            }
            if (!scopeOk) return false

            if (checkSize && size >= 0L) {
                if (filter.minSizeBytes != null && size < filter.minSizeBytes) return false
                if (filter.maxSizeBytes != null && size > filter.maxSizeBytes) return false
            }

            if (includeKeywords.isNotEmpty() || excludeKeywords.isNotEmpty()) {
                val lowerName = name.lowercase(Locale.ROOT)
                if (includeKeywords.isNotEmpty() && includeKeywords.none { lowerName.contains(it) }) return false
                if (excludeKeywords.isNotEmpty() && excludeKeywords.any { lowerName.contains(it) }) return false
            }
            if (filenameRegex != null && !filenameRegex.containsMatchIn(name)) return false
            return true
        }
    }

    fun collectCandidateFiles(
        folders: List<String>,
        explicitFilePaths: List<String> = emptyList(),
        filter: BatchFileFilter
    ): List<File> {
        val compiled = CompiledBasicFilter(filter)
        val result = LinkedHashMap<String, File>()
        if (explicitFilePaths.isNotEmpty()) {
            explicitFilePaths.forEach { path ->
                val f = File(path)
                if (f.isFile && compiled.matches(f)) {
                    result[f.absolutePath] = f
                }
            }
            return result.values.toList()
        }

        for (folderPath in folders) {
            val dir = File(folderPath)
            if (!dir.isDirectory) continue
            collectFromDir(dir, compiled, result)
        }
        return result.values.toList()
    }

    private fun collectFromDir(dir: File, compiled: CompiledBasicFilter, out: MutableMap<String, File>) {
        val children = dir.listFiles() ?: return
        val includeHidden = compiled.filter.includeHidden
        val recursive = compiled.filter.recursive
        for (child in children) {
            if (!includeHidden && child.name.startsWith(".")) continue
            if (child.isDirectory) {
                if (recursive) {
                    collectFromDir(child, compiled, out)
                }
            } else if (child.isFile) {
                if (compiled.matches(child)) {
                    out[child.absolutePath] = child
                }
            }
        }
    }

    internal fun matchesBasicFilter(file: File, filter: BatchFileFilter): Boolean =
        CompiledBasicFilter(filter).matches(file)

    internal fun matchesExifConditions(meta: BatchFileMetadata, conditions: List<ExifCondition>): Boolean {
        if (conditions.isEmpty()) return true
        return conditions.all { cond ->
            val rawValue: String? = when (cond.field) {
                ExifField.MAKE -> meta.make.ifBlank { null }
                ExifField.MODEL -> meta.model.ifBlank { null }
                ExifField.LENS -> meta.lens.ifBlank { null }
                ExifField.DATE_TAKEN -> meta.captureDateMillis?.toString()
                ExifField.GPS -> if (meta.latitude != null && meta.longitude != null) "${meta.latitude},${meta.longitude}" else null
                ExifField.ISO -> meta.iso?.toString()
                ExifField.WIDTH -> meta.width.takeIf { it > 0 }?.toString()
                ExifField.HEIGHT -> meta.height.takeIf { it > 0 }?.toString()
                ExifField.ORIENTATION -> meta.orientation.takeIf { it > 0 }?.toString()
                ExifField.ARTIST -> meta.artist.ifBlank { null }
                ExifField.COPYRIGHT -> meta.copyright.ifBlank { null }
                ExifField.DESCRIPTION -> meta.description.ifBlank { null }
                ExifField.SOFTWARE -> meta.software.ifBlank { null }
                ExifField.HAS_THUMBNAIL -> if (meta.hasThumbnail) "true" else null
            }
            val target = cond.value.trim()
            when (cond.operator) {
                ExifConditionOperator.EXISTS -> !rawValue.isNullOrBlank()
                ExifConditionOperator.MISSING -> rawValue.isNullOrBlank()
                ExifConditionOperator.EQUALS -> rawValue != null && rawValue.equals(target, ignoreCase = true)
                ExifConditionOperator.NOT_EQUALS -> rawValue == null || !rawValue.equals(target, ignoreCase = true)
                ExifConditionOperator.CONTAINS -> rawValue != null && rawValue.contains(target, ignoreCase = true)
                ExifConditionOperator.NOT_CONTAINS -> rawValue == null || !rawValue.contains(target, ignoreCase = true)
                ExifConditionOperator.GREATER_THAN -> {
                    val a = rawValue?.toDoubleOrNull()
                    val b = target.toDoubleOrNull()
                    a != null && b != null && a > b
                }
                ExifConditionOperator.LESS_THAN -> {
                    val a = rawValue?.toDoubleOrNull()
                    val b = target.toDoubleOrNull()
                    a != null && b != null && a < b
                }
            }
        }
    }

    // --- Metadata Extraction & Reverse Geocoding ---

    fun extractMetadata(
        context: Context?,
        file: File,
        needLocationNames: Boolean = false
    ): BatchFileMetadata {
        val ext = file.extension.lowercase(Locale.ROOT)
        if (ext !in IMAGE_EXTENSIONS) {
            return BatchFileMetadata(captureDateMillis = file.lastModified().takeIf { it > 0L })
        }
        val cacheKey = "${file.absolutePath}|${file.lastModified()}|${file.length()}"
        metadataCache[cacheKey]?.let { cached ->
            if (!needLocationNames || cached.hasLocationNames) {
                return cached.meta
            }
        }
        val extracted = runCatching {
            val exif = ExifInterface(file.absolutePath)
            val dateStr = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
                ?: exif.getAttribute(ExifInterface.TAG_DATETIME_DIGITIZED)
                ?: exif.getAttribute(ExifInterface.TAG_DATETIME)
            val subSec = exif.getAttribute(ExifInterface.TAG_SUBSEC_TIME_ORIGINAL)
                ?: exif.getAttribute(ExifInterface.TAG_SUBSEC_TIME)
            val captureMs = parseExifDateMillis(dateStr, subSec)

            val latLong = exif.latLong
            val lat = latLong?.getOrNull(0)?.takeIf { abs(it) > 0.0001 || abs(latLong[1]) > 0.0001 }
            val lon = latLong?.getOrNull(1)?.takeIf { lat != null }
            val alt = exif.getAltitude(Double.NaN).takeIf { !it.isNaN() }

            var country = ""
            var state = ""
            var city = ""
            var sublocation = ""
            if (needLocationNames && lat != null && lon != null && context != null) {
                val geo = resolveLocationNames(context, lat, lon)
                country = geo.country
                state = geo.state
                city = geo.city
                sublocation = geo.sublocation
            }

            BatchFileMetadata(
                captureDateMillis = captureMs,
                make = exif.getAttribute(ExifInterface.TAG_MAKE)?.trim().orEmpty(),
                model = exif.getAttribute(ExifInterface.TAG_MODEL)?.trim().orEmpty(),
                lens = exif.getAttribute(ExifInterface.TAG_LENS_MODEL)?.trim().orEmpty(),
                iso = exif.getAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY)?.toIntOrNull(),
                fStop = exif.getAttribute(ExifInterface.TAG_F_NUMBER)?.trim().orEmpty(),
                shutterSpeed = exif.getAttribute(ExifInterface.TAG_EXPOSURE_TIME)?.trim().orEmpty(),
                focalLength = exif.getAttribute(ExifInterface.TAG_FOCAL_LENGTH)?.trim().orEmpty(),
                width = exif.getAttributeInt(ExifInterface.TAG_IMAGE_WIDTH, 0),
                height = exif.getAttributeInt(ExifInterface.TAG_IMAGE_LENGTH, 0),
                orientation = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, 0),
                artist = exif.getAttribute(ExifInterface.TAG_ARTIST)?.trim().orEmpty(),
                copyright = exif.getAttribute(ExifInterface.TAG_COPYRIGHT)?.trim().orEmpty(),
                description = exif.getAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION)?.trim().orEmpty(),
                software = exif.getAttribute(ExifInterface.TAG_SOFTWARE)?.trim().orEmpty(),
                latitude = lat,
                longitude = lon,
                altitude = alt,
                country = country,
                state = state,
                city = city,
                sublocation = sublocation,
                hasThumbnail = exif.hasThumbnail()
            )
        }.getOrDefault(BatchFileMetadata())
        if (metadataCache.size >= MAX_METADATA_CACHE_ENTRIES) {
            metadataCache.clear()
        }
        metadataCache[cacheKey] = CachedMetadata(extracted, hasLocationNames = needLocationNames)
        return extracted
    }

    @Suppress("DEPRECATION")
    private fun resolveLocationNames(context: Context, lat: Double, lon: Double): GeoPlace {
        val key = String.format(Locale.US, "%.2f,%.2f", lat, lon)
        geocodeCache[key]?.let { return it }
        val place = runCatching {
            if (!Geocoder.isPresent()) return@runCatching GeoPlace("", "", "", "")
            val geocoder = Geocoder(context, Locale.getDefault())
            val addresses = geocoder.getFromLocation(lat, lon, 1)
            val addr = addresses?.firstOrNull()
            GeoPlace(
                country = addr?.countryName?.trim().orEmpty(),
                state = addr?.adminArea?.trim().orEmpty(),
                city = (addr?.locality ?: addr?.subAdminArea ?: addr?.adminArea)?.trim().orEmpty(),
                sublocation = (addr?.subLocality ?: addr?.featureName)?.trim().orEmpty()
            )
        }.getOrDefault(GeoPlace("", "", "", ""))
        geocodeCache[key] = place
        return place
    }

    // --- Pure Token & Filename Formatting (100% Unit-Testable) ---

    fun formatRenameTarget(
        originalName: String,
        parentFolderName: String,
        fileLastModifiedMillis: Long,
        metadata: BatchFileMetadata,
        config: BatchRenameConfig,
        counterValue: Int,
        timeZone: TimeZone = TimeZone.getDefault()
    ): String {
        val dotIndex = originalName.lastIndexOf('.')
        val origStem = if (dotIndex > 0) originalName.substring(0, dotIndex) else originalName
        val origExt = if (dotIndex > 0 && dotIndex < originalName.lastIndex) originalName.substring(dotIndex + 1) else ""

        val effectiveDateMs = metadata.captureDateMillis
            ?: BatchFilenameDateParser.parse(originalName, timeZone = timeZone)?.epochMillis
            ?: fileLastModifiedMillis.takeIf { it > 0L }
            ?: System.currentTimeMillis()

        val counterStr = counterValue.toString().padStart(config.counterPadDigits.coerceIn(1, 8), '0')

        var stem = if (config.randomizeLength > 0) {
            randomAlphanumeric(config.randomizeLength.coerceIn(4, 32))
        } else if (config.formatTemplate.isNotBlank()) {
            applyTokens(
                template = config.formatTemplate,
                origStem = origStem,
                origExt = origExt,
                parentName = parentFolderName,
                dateMillis = effectiveDateMs,
                meta = metadata,
                counterStr = counterStr,
                timeZone = timeZone,
                isPathTemplate = false
            )
        } else {
            origStem
        }

        // Find & Replace
        if (config.findText.isNotEmpty()) {
            stem = if (config.useRegex) {
                runCatching {
                    val opts = if (config.caseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE)
                    Regex(config.findText, opts).replace(stem, config.replaceText)
                }.getOrDefault(stem)
            } else {
                stem.replace(config.findText, config.replaceText, ignoreCase = !config.caseSensitive)
            }
        }

        // Append counter if toggled on and template didn't already include {COUNTER}
        if (config.useCounter && !config.formatTemplate.contains("{COUNTER}", ignoreCase = true)) {
            stem = if (stem.isEmpty()) counterStr else "${stem}_$counterStr"
        }

        // Prefix & Suffix
        stem = "${config.prefix}$stem${config.suffix}"

        // Case transform
        stem = applyCaseTransform(stem, config.caseTransform)
        stem = sanitizeFileNamePart(stem).ifBlank { origStem }

        val ext = if (origExt.isNotEmpty()) {
            applyCaseTransform(origExt, config.extensionCase)
        } else ""

        return if (ext.isNotEmpty()) "$stem.$ext" else stem
    }

    fun formatFolderPath(
        template: String,
        originalName: String,
        parentFolderName: String,
        fileLastModifiedMillis: Long,
        metadata: BatchFileMetadata,
        fallbackFolder: String,
        timeZone: TimeZone = TimeZone.getDefault()
    ): String {
        val dotIndex = originalName.lastIndexOf('.')
        val origStem = if (dotIndex > 0) originalName.substring(0, dotIndex) else originalName
        val origExt = if (dotIndex > 0 && dotIndex < originalName.lastIndex) originalName.substring(dotIndex + 1) else ""

        val effectiveDateMs = metadata.captureDateMillis
            ?: BatchFilenameDateParser.parse(originalName, timeZone = timeZone)?.epochMillis
            ?: fileLastModifiedMillis.takeIf { it > 0L }

        val resolved = applyTokens(
            template = template,
            origStem = origStem,
            origExt = origExt,
            parentName = parentFolderName,
            dateMillis = effectiveDateMs,
            meta = metadata,
            counterStr = "001",
            timeZone = timeZone,
            isPathTemplate = true
        )

        val segments = resolved.split('/', '\\')
            .map { sanitizeFileNamePart(it) }
            .filter { it.isNotBlank() && it != "." && it != ".." }

        return if (segments.isEmpty()) {
            sanitizeFileNamePart(fallbackFolder).ifBlank { "Unsorted" }
        } else {
            segments.joinToString("/")
        }
    }

    private fun applyTokens(
        template: String,
        origStem: String,
        origExt: String,
        parentName: String,
        dateMillis: Long?,
        meta: BatchFileMetadata,
        counterStr: String,
        timeZone: TimeZone,
        isPathTemplate: Boolean
    ): String {
        val date = dateMillis?.let { Date(it) }
        fun fmt(pattern: String): String {
            if (date == null) return ""
            return runCatching {
                SimpleDateFormat(pattern, Locale.US).apply { this.timeZone = timeZone }.format(date)
            }.getOrDefault("")
        }

        // First expand custom {DT:...} tokens (supports single quotes like {DT:'IMG_'yyyyMMdd})
        var out = CUSTOM_DT_TOKEN_REGEX.replace(template) { m ->
            val pattern = m.groupValues[1]
            fmt(pattern)
        }

        val replacements = linkedMapOf(
            // Combined date tokens must be expanded before their component tokens.
            "{YYYY-MM-DD}" to fmt("yyyy-MM-dd"),
            "{YYYY-MM}" to fmt("yyyy-MM"),
            "{YYYY}" to fmt("yyyy"),
            "{YY}" to fmt("yy"),
            "{MM}" to fmt("MM"),
            "{DD}" to fmt("dd"),
            "{HH}" to fmt("HH"),
            "{mm}" to fmt("mm"),
            "{ss}" to fmt("ss"),
            "{SSS}" to fmt("SSS"),
            "{DATE}" to fmt("yyyy-MM-dd"),
            "{TIME}" to fmt("HH-mm-ss"),
            "{DATETIME}" to fmt("yyyyMMdd_HHmmss"),
            "{DAY_NAME}" to fmt("EEEE"),
            "{MONTH_NAME}" to fmt("MMMM"),
            "{EPOCH}" to (dateMillis?.div(1000L)?.toString().orEmpty()),
            "{MAKE}" to meta.make,
            "{MODEL}" to meta.model,
            "{LENS}" to meta.lens,
            "{ISO}" to (meta.iso?.toString().orEmpty()),
            "{FSTOP}" to meta.fStop,
            "{SHUTTER}" to meta.shutterSpeed,
            "{FOCAL}" to meta.focalLength,
            "{WIDTH}" to (meta.width.takeIf { it > 0 }?.toString().orEmpty()),
            "{HEIGHT}" to (meta.height.takeIf { it > 0 }?.toString().orEmpty()),
            "{RES}" to (if (meta.width > 0 && meta.height > 0) "${meta.width}x${meta.height}" else ""),
            "{ORIENTATION}" to (meta.orientation.takeIf { it > 0 }?.toString().orEmpty()),
            "{ARTIST}" to meta.artist,
            "{COPYRIGHT}" to meta.copyright,
            "{COUNTRY}" to meta.country,
            "{STATE}" to meta.state,
            "{CITY}" to meta.city,
            "{SUBLOCATION}" to meta.sublocation,
            "{LAT}" to (meta.latitude?.let { String.format(Locale.US, "%.4f", it) }.orEmpty()),
            "{LON}" to (meta.longitude?.let { String.format(Locale.US, "%.4f", it) }.orEmpty()),
            "{NAME}" to origStem,
            "{EXT}" to origExt.uppercase(Locale.ROOT),
            "{PARENT}" to parentName,
            "{COUNTER}" to counterStr,
            "{RANDOM}" to randomAlphanumeric(8),
            "{UUID}" to UUID.randomUUID().toString().take(8)
        )

        for ((token, value) in replacements) {
            if (out.contains(token)) {
                out = out.replace(token, value)
            }
        }

        if (!isPathTemplate) {
            // Collapse redundant separators created when an optional EXIF token (e.g. {MODEL}) was empty
            out = out.replace(Regex("_{2,}"), "_")
                .replace(Regex("-{2,}"), "-")
                .replace(Regex("\\s{2,}"), " ")
                .trim('_', '-', ' ')
        }
        return out
    }

    internal fun applyCaseTransform(input: String, transform: RenameCaseTransform): String = when (transform) {
        RenameCaseTransform.ORIGINAL -> input
        RenameCaseTransform.LOWERCASE -> input.lowercase(Locale.ROOT)
        RenameCaseTransform.UPPERCASE -> input.uppercase(Locale.ROOT)
        RenameCaseTransform.TITLE_CASE -> input.split(Regex("(?<=[\\s_-])|(?=[\\s_-])")).joinToString("") { part ->
            if (part.isNotEmpty() && part[0].isLetter()) {
                part[0].titlecase(Locale.ROOT) + part.substring(1).lowercase(Locale.ROOT)
            } else part
        }
        RenameCaseTransform.SNAKE_CASE -> input.trim()
            .replace(Regex("[\\s-]+"), "_")
            .replace(Regex("([a-z0-9])([A-Z])"), "$1_$2")
            .lowercase(Locale.ROOT)
    }

    internal fun sanitizeFileNamePart(raw: String): String =
        raw.replace(Regex("[/\\\\:*?\"<>|\\u0000-\\u001F]"), "_").trim().trim('.')

    private fun randomAlphanumeric(length: Int): String = buildString(length) {
        repeat(length) {
            append(RANDOM_ALPHABET[secureRandom.nextInt(RANDOM_ALPHABET.length)])
        }
    }

    // --- Dry-Run Preview ---

    suspend fun previewPreset(
        context: Context,
        preset: BatchPreset,
        overrideFolders: List<String> = emptyList(),
        explicitFilePaths: List<String> = emptyList(),
        maxPreviewItems: Int = 500
    ): List<BatchPreviewItem> = withContext(Dispatchers.IO) {
        if (preset.sourceType == BatchSourceType.SMB_REMOTE && explicitFilePaths.isEmpty() && overrideFolders.isEmpty()) {
            return@withContext previewRemotePreset(context, preset, maxPreviewItems)
        }
        val folders = overrideFolders.ifEmpty { preset.sourceFolders }
        val candidates = collectCandidateFiles(folders, explicitFilePaths, preset.filter)
        val needsExif = needsExifExtraction(preset)
        val needsGeo = needsExif && (
            preset.actionType == BatchActionType.ORGANIZE && templateUsesLocation(preset.organizeConfig.folderTemplate) ||
            preset.actionType == BatchActionType.RENAME && templateUsesLocation(preset.renameConfig.formatTemplate)
        )

        val metaMap = ConcurrentHashMap<String, BatchFileMetadata>(if (needsExif) candidates.size else 1)
        val filtered: List<File> = if (!needsExif) {
            candidates
        } else {
            val matchedFlags = BooleanArray(candidates.size)
            parallelForEachIndexed(candidates) { idx, file ->
                val meta = extractMetadata(context, file, needLocationNames = needsGeo)
                if (matchesExifConditions(meta, preset.filter.exifConditions)) {
                    metaMap[file.absolutePath] = meta
                    matchedFlags[idx] = true
                }
            }
            candidates.filterIndexed { idx, _ -> matchedFlags[idx] }
        }

        val sortOrder = when (preset.actionType) {
            BatchActionType.RENAME -> preset.renameConfig.sortOrder
            BatchActionType.DATE_SET_INCREMENT -> preset.dateSetIncrementConfig.sortOrder
            else -> BatchSortOrder.NAME_ASC
        }
        val sorted = sortFiles(filtered, sortOrder, metaMap)

        val gpxPoints = if (preset.actionType == BatchActionType.GPX_GEOTAG && preset.gpxConfig.gpxFilePath.isNotBlank()) {
            BatchGpxEngine.parseFile(File(preset.gpxConfig.gpxFilePath))
        } else emptyList()

        val claimedTargets = HashSet<String>()
        val previews = ArrayList<BatchPreviewItem>(minOf(sorted.size, maxPreviewItems))

        sorted.take(maxPreviewItems).forEachIndexed { index, file ->
            coroutineContext.ensureActive()
            val meta = metaMap[file.absolutePath] ?: BatchFileMetadata()
            val item = buildPreviewItem(
                file = file,
                index = index,
                preset = preset,
                meta = meta,
                gpxPoints = gpxPoints,
                claimedTargets = claimedTargets
            )
            previews += item
        }
        previews
    }

    private fun buildPreviewItem(
        file: File,
        index: Int,
        preset: BatchPreset,
        meta: BatchFileMetadata,
        gpxPoints: List<BatchGpxEngine.GpxPoint>,
        claimedTargets: MutableSet<String>
    ): BatchPreviewItem {
        val parent = file.parentFile ?: File("/")
        return when (preset.actionType) {
            BatchActionType.RENAME -> {
                val cfg = preset.renameConfig
                val counter = cfg.counterStart + (index * cfg.counterStep)
                val targetName = formatRenameTarget(
                    originalName = file.name,
                    parentFolderName = parent.name,
                    fileLastModifiedMillis = file.lastModified(),
                    metadata = meta,
                    config = cfg,
                    counterValue = counter
                )
                val resolvedTarget = resolveCollision(File(parent, targetName), file, cfg.collisionPolicy, claimedTargets)
                val changed = resolvedTarget != null && resolvedTarget.absolutePath != file.absolutePath
                BatchPreviewItem(
                    sourcePath = file.absolutePath,
                    sourceName = file.name,
                    targetPath = resolvedTarget?.absolutePath ?: file.absolutePath,
                    targetName = resolvedTarget?.name ?: file.name,
                    actionSummary = if (changed) "Rename" else "Unchanged",
                    willChange = changed,
                    hasConflict = resolvedTarget == null,
                    warning = if (resolvedTarget == null) "Skipped (collision)" else null
                )
            }

            BatchActionType.ORGANIZE -> {
                val cfg = preset.organizeConfig
                val relDir = formatFolderPath(
                    template = cfg.folderTemplate,
                    originalName = file.name,
                    parentFolderName = parent.name,
                    fileLastModifiedMillis = file.lastModified(),
                    metadata = meta,
                    fallbackFolder = cfg.missingMetadataFallback
                )
                val baseRoot = if (cfg.destinationRoot.isNotBlank()) File(cfg.destinationRoot) else parent
                val targetDir = File(baseRoot, relDir)
                val resolved = resolveCollision(File(targetDir, file.name), file, cfg.collisionPolicy, claimedTargets)
                val changed = resolved != null && resolved.absolutePath != file.absolutePath
                BatchPreviewItem(
                    sourcePath = file.absolutePath,
                    sourceName = file.name,
                    targetPath = resolved?.absolutePath ?: file.absolutePath,
                    targetName = "$relDir/${resolved?.name ?: file.name}",
                    actionSummary = if (cfg.copyInsteadOfMove) "Copy to $relDir" else "Move to $relDir",
                    willChange = changed,
                    hasConflict = resolved == null
                )
            }

            BatchActionType.MOVE_COPY -> {
                val cfg = preset.moveConfig
                if (cfg.destinationType == DestinationStorageType.SMB_REMOTE) {
                    val destLabel = "${cfg.smbRemoteName}:${cfg.smbRemotePath.trim('/')}/${file.name}"
                    BatchPreviewItem(
                        sourcePath = file.absolutePath,
                        sourceName = file.name,
                        targetPath = destLabel,
                        targetName = destLabel,
                        actionSummary = if (cfg.copyInsteadOfMove) "Copy to SMB" else "Move to SMB",
                        willChange = cfg.smbRemoteName.isNotBlank(),
                        warning = if (cfg.smbRemoteName.isBlank()) "Select an SMB remote" else null
                    )
                } else {
                    val dstDir = File(cfg.localDestinationPath)
                    val resolved = if (cfg.localDestinationPath.isNotBlank()) {
                        resolveCollision(File(dstDir, file.name), file, cfg.collisionPolicy, claimedTargets)
                    } else null
                    val changed = resolved != null && resolved.absolutePath != file.absolutePath
                    BatchPreviewItem(
                        sourcePath = file.absolutePath,
                        sourceName = file.name,
                        targetPath = resolved?.absolutePath ?: file.absolutePath,
                        targetName = resolved?.absolutePath ?: file.name,
                        actionSummary = if (cfg.copyInsteadOfMove) "Copy" else "Move",
                        willChange = changed,
                        warning = if (cfg.localDestinationPath.isBlank()) "Select destination folder" else null
                    )
                }
            }

            BatchActionType.EXIF_EDIT -> {
                val editable = file.extension.lowercase(Locale.ROOT) in EXIF_WRITABLE_EXTENSIONS
                BatchPreviewItem(
                    sourcePath = file.absolutePath,
                    sourceName = file.name,
                    targetPath = file.absolutePath,
                    targetName = file.name,
                    actionSummary = if (editable) "Update EXIF" else "Unsupported format",
                    willChange = editable
                )
            }

            BatchActionType.DATE_SHIFT -> {
                val baseMs = meta.captureDateMillis ?: file.lastModified()
                val shiftedMs = baseMs + preset.dateShiftConfig.totalDeltaMillis
                val label = formatDisplayDate(shiftedMs)
                BatchPreviewItem(
                    sourcePath = file.absolutePath,
                    sourceName = file.name,
                    targetPath = file.absolutePath,
                    targetName = label,
                    actionSummary = "Shift → $label",
                    willChange = preset.dateShiftConfig.totalDeltaMillis != 0L
                )
            }

            BatchActionType.DATE_SET_INCREMENT -> {
                val cfg = preset.dateSetIncrementConfig
                val targetMs = cfg.baseEpochMillis + (index.toLong() * cfg.stepMillis)
                val label = formatDisplayDate(targetMs)
                BatchPreviewItem(
                    sourcePath = file.absolutePath,
                    sourceName = file.name,
                    targetPath = file.absolutePath,
                    targetName = label,
                    actionSummary = "Set → $label",
                    willChange = true
                )
            }

            BatchActionType.PARSE_DATE_FROM_FILENAME -> {
                val cfg = preset.filenameDateConfig
                val parsed = BatchFilenameDateParser.parse(file.name, cfg.customRegex, cfg.customDateFormat)
                val skipExisting = cfg.onlyIfExifMissing && meta.captureDateMillis != null
                val willChange = parsed != null && !skipExisting
                BatchPreviewItem(
                    sourcePath = file.absolutePath,
                    sourceName = file.name,
                    targetPath = file.absolutePath,
                    targetName = parsed?.let { formatDisplayDate(it.epochMillis) } ?: "No date in filename",
                    actionSummary = when {
                        skipExisting -> "Has EXIF date (skip)"
                        parsed != null -> "${parsed.matchedPattern} → ${formatDisplayDate(parsed.epochMillis)}"
                        else -> "No pattern matched"
                    },
                    willChange = willChange
                )
            }

            BatchActionType.FIX_FILE_MODIFIED_DATE -> {
                val exifMs = meta.captureDateMillis
                val diffMs = if (exifMs != null) abs(file.lastModified() - exifMs) else 0L
                val needsFix = exifMs != null && diffMs > 2_000L
                BatchPreviewItem(
                    sourcePath = file.absolutePath,
                    sourceName = file.name,
                    targetPath = file.absolutePath,
                    targetName = exifMs?.let(::formatDisplayDate) ?: "No EXIF date",
                    actionSummary = when {
                        exifMs == null -> "No EXIF date"
                        needsFix -> "Fix mtime → ${formatDisplayDate(exifMs)}"
                        else -> "Already synced"
                    },
                    willChange = needsFix
                )
            }

            BatchActionType.GPX_GEOTAG -> {
                val cfg = preset.gpxConfig
                val hasGps = meta.latitude != null && meta.longitude != null
                val photoMs = meta.captureDateMillis ?: file.lastModified()
                val match = if (gpxPoints.isNotEmpty() && (cfg.overwriteExistingGps || !hasGps)) {
                    BatchGpxEngine.matchTimestamp(
                        points = gpxPoints,
                        photoEpochMillis = photoMs,
                        maxTimeGapSeconds = cfg.maxTimeGapSeconds,
                        cameraTimezoneOffsetSeconds = cfg.cameraTimezoneOffsetSeconds,
                        interpolate = cfg.interpolateTrackpoints
                    )
                } else null
                BatchPreviewItem(
                    sourcePath = file.absolutePath,
                    sourceName = file.name,
                    targetPath = file.absolutePath,
                    targetName = match?.let { String.format(Locale.US, "%.5f, %.5f", it.latitude, it.longitude) } ?: "No GPX match",
                    actionSummary = when {
                        hasGps && !cfg.overwriteExistingGps -> "Already has GPS"
                        match != null -> String.format(Locale.US, "GPS %.4f, %.4f", match.latitude, match.longitude)
                        gpxPoints.isEmpty() -> "Select a .gpx file"
                        else -> "Outside GPX time window"
                    },
                    willChange = match != null
                )
            }

            BatchActionType.ADD_EXIF_THUMBNAILS -> {
                val isJpg = BatchExifThumbnailInjector.isJpegFile(file)
                val needsThumb = isJpg && (!preset.thumbnailConfig.onlyWhenMissing || !meta.hasThumbnail)
                BatchPreviewItem(
                    sourcePath = file.absolutePath,
                    sourceName = file.name,
                    targetPath = file.absolutePath,
                    targetName = file.name,
                    actionSummary = when {
                        !isJpg -> "JPEG only"
                        needsThumb -> "Embed ${preset.thumbnailConfig.maxDimensionPx}px thumbnail"
                        else -> "Thumbnail present"
                    },
                    willChange = needsThumb
                )
            }

            BatchActionType.OPTIMIZE_IMAGES -> {
                val cfg = preset.optimizeConfig
                val isImg = file.extension.lowercase(Locale.ROOT) in IMAGE_EXTENSIONS
                val outName = "${file.nameWithoutExtension}.${cfg.format.extension}"
                BatchPreviewItem(
                    sourcePath = file.absolutePath,
                    sourceName = file.name,
                    targetPath = file.absolutePath,
                    targetName = outName,
                    actionSummary = if (isImg) "${cfg.format.label} Q${cfg.quality} (${cfg.maxWidthPx}px)" else "Not an image",
                    willChange = isImg
                )
            }

            BatchActionType.MANUAL_REVIEW -> BatchPreviewItem(
                sourcePath = file.absolutePath,
                sourceName = file.name,
                targetPath = file.absolutePath,
                targetName = file.name,
                actionSummary = "Review",
                willChange = false
            )
        }
    }

    // --- Execution ---

    private data class PlannedPathOp(
        val source: File,
        val target: File,
        val overwrite: Boolean,
        val copyInsteadOfMove: Boolean,
        val pruneParent: File? = null,
        val failVerb: String
    )

    suspend fun executePreset(
        context: Context,
        preset: BatchPreset,
        overrideFolders: List<String> = emptyList(),
        explicitFilePaths: List<String> = emptyList(),
        trigger: String = "Manual",
        onProgress: ((completed: Int, total: Int, currentName: String) -> Unit)? = null
    ): BatchExecutionResult = withContext(Dispatchers.IO) {
        if (preset.sourceType == BatchSourceType.SMB_REMOTE && explicitFilePaths.isEmpty() && overrideFolders.isEmpty()) {
            return@withContext executeRemotePreset(context, preset, trigger, onProgress)
        }
        val startMs = System.currentTimeMillis()
        val folders = overrideFolders.ifEmpty { preset.sourceFolders }
        val candidates = collectCandidateFiles(folders, explicitFilePaths, preset.filter)
        val needsExif = needsExifExtraction(preset)
        val needsGeo = needsExif && (
            preset.actionType == BatchActionType.ORGANIZE && templateUsesLocation(preset.organizeConfig.folderTemplate) ||
            preset.actionType == BatchActionType.RENAME && templateUsesLocation(preset.renameConfig.formatTemplate)
        )

        val metaMap = ConcurrentHashMap<String, BatchFileMetadata>(if (needsExif) candidates.size else 1)
        val filtered: List<File> = if (!needsExif) {
            candidates
        } else {
            val matchedFlags = BooleanArray(candidates.size)
            parallelForEachIndexed(candidates) { idx, file ->
                val meta = extractMetadata(context, file, needLocationNames = needsGeo)
                if (matchesExifConditions(meta, preset.filter.exifConditions)) {
                    metaMap[file.absolutePath] = meta
                    matchedFlags[idx] = true
                }
            }
            candidates.filterIndexed { idx, _ -> matchedFlags[idx] }
        }

        val sortOrder = when (preset.actionType) {
            BatchActionType.RENAME -> preset.renameConfig.sortOrder
            BatchActionType.DATE_SET_INCREMENT -> preset.dateSetIncrementConfig.sortOrder
            else -> BatchSortOrder.NAME_ASC
        }
        val sorted = sortFiles(filtered, sortOrder, metaMap)

        val gpxPoints = if (preset.actionType == BatchActionType.GPX_GEOTAG && preset.gpxConfig.gpxFilePath.isNotBlank()) {
            BatchGpxEngine.parseFile(File(preset.gpxConfig.gpxFilePath))
        } else emptyList()

        val processedCount = AtomicInteger(0)
        val skippedCount = AtomicInteger(0)
        val failedCount = AtomicInteger(0)
        val bytesSavedTotal = AtomicLong(0L)
        val completedCount = AtomicInteger(0)
        val lastProgressEmitMs = AtomicLong(0L)
        val totalFiles = sorted.size

        fun reportProgress(name: String) {
            val done = completedCount.incrementAndGet()
            if (onProgress == null) return
            val now = System.currentTimeMillis()
            val prev = lastProgressEmitMs.get()
            if (done >= totalFiles || now - prev >= 60L) {
                if (done >= totalFiles || lastProgressEmitMs.compareAndSet(prev, now)) {
                    onProgress.invoke(done, totalFiles, name)
                }
            }
        }

        val errors = Collections.synchronizedList(ArrayList<String>())
        val affectedPaths = Collections.synchronizedList(ArrayList<String>())
        val undoOps = Collections.synchronizedList(ArrayList<BatchUndoOperation>())
        val sourceDirsToPrune = Collections.newSetFromMap(ConcurrentHashMap<File, Boolean>())

        val isLocalPathPlanOp = preset.actionType == BatchActionType.RENAME ||
            preset.actionType == BatchActionType.ORGANIZE ||
            (preset.actionType == BatchActionType.MOVE_COPY && preset.moveConfig.destinationType == DestinationStorageType.LOCAL_OR_SD)

        if (isLocalPathPlanOp) {
            // Phase 1: Resolve all target paths & collisions in O(N) memory and pre-create unique dirs once
            val claimedTargets = HashSet<String>(sorted.size * 2)
            val createdDirs = HashSet<String>()
            val plannedOps = ArrayList<PlannedPathOp>(sorted.size)

            sorted.forEachIndexed { index, file ->
                coroutineContext.ensureActive()
                val meta = metaMap[file.absolutePath] ?: BatchFileMetadata()
                when (preset.actionType) {
                    BatchActionType.RENAME -> {
                        val cfg = preset.renameConfig
                        val counter = cfg.counterStart + (index * cfg.counterStep)
                        val parent = file.parentFile ?: File("/")
                        val targetName = formatRenameTarget(file.name, parent.name, file.lastModified(), meta, cfg, counter)
                        val target = resolveCollision(File(parent, targetName), file, cfg.collisionPolicy, claimedTargets)
                        if (target == null || target.absolutePath == file.absolutePath) {
                            skippedCount.incrementAndGet()
                            reportProgress(file.name)
                        } else {
                            plannedOps += PlannedPathOp(
                                source = file,
                                target = target,
                                overwrite = cfg.collisionPolicy == CollisionPolicy.OVERWRITE,
                                copyInsteadOfMove = false,
                                failVerb = "rename"
                            )
                        }
                    }
                    BatchActionType.ORGANIZE -> {
                        val cfg = preset.organizeConfig
                        val parent = file.parentFile ?: File("/")
                        val relDir = formatFolderPath(cfg.folderTemplate, file.name, parent.name, file.lastModified(), meta, cfg.missingMetadataFallback)
                        val baseRoot = if (cfg.destinationRoot.isNotBlank()) File(cfg.destinationRoot) else parent
                        val targetDir = File(baseRoot, relDir)
                        if (createdDirs.add(targetDir.absolutePath)) targetDir.mkdirs()
                        val target = resolveCollision(File(targetDir, file.name), file, cfg.collisionPolicy, claimedTargets)
                        if (target == null || target.absolutePath == file.absolutePath) {
                            skippedCount.incrementAndGet()
                            reportProgress(file.name)
                        } else {
                            plannedOps += PlannedPathOp(
                                source = file,
                                target = target,
                                overwrite = cfg.collisionPolicy == CollisionPolicy.OVERWRITE,
                                copyInsteadOfMove = cfg.copyInsteadOfMove,
                                pruneParent = if (cfg.deleteEmptyFolders && !cfg.copyInsteadOfMove) parent else null,
                                failVerb = "organize"
                            )
                        }
                    }
                    else -> {
                        val cfg = preset.moveConfig
                        if (cfg.localDestinationPath.isBlank()) {
                            skippedCount.incrementAndGet()
                            reportProgress(file.name)
                        } else {
                            val dstRoot = File(cfg.localDestinationPath)
                            if (createdDirs.add(dstRoot.absolutePath)) dstRoot.mkdirs()
                            val target = resolveCollision(File(dstRoot, file.name), file, cfg.collisionPolicy, claimedTargets)
                            if (target == null || target.absolutePath == file.absolutePath) {
                                skippedCount.incrementAndGet()
                                reportProgress(file.name)
                            } else {
                                plannedOps += PlannedPathOp(
                                    source = file,
                                    target = target,
                                    overwrite = cfg.collisionPolicy == CollisionPolicy.OVERWRITE,
                                    copyInsteadOfMove = cfg.copyInsteadOfMove,
                                    pruneParent = if (cfg.deleteEmptyFolders && !cfg.copyInsteadOfMove) file.parentFile else null,
                                    failVerb = "move"
                                )
                            }
                        }
                    }
                }
            }

            // Phase 2: Execute planned renames/moves in parallel whenever paths are disjoint (safe against chains/swaps)
            val sourceSet = HashSet<String>(plannedOps.size * 2)
            plannedOps.forEach { sourceSet += it.source.absolutePath.lowercase(Locale.ROOT) }
            val hasOverlap = plannedOps.any { it.target.absolutePath.lowercase(Locale.ROOT) in sourceSet }
            val execConcurrency = if (hasOverlap) 1 else workerConcurrency

            parallelForEachIndexed(plannedOps, concurrency = execConcurrency) { _, op ->
                try {
                    val ok = if (op.copyInsteadOfMove) {
                        safeCopy(op.source, op.target, overwrite = op.overwrite)
                    } else {
                        safeRenameOrMove(op.source, op.target, overwrite = op.overwrite)
                    }
                    if (ok) {
                        processedCount.incrementAndGet()
                        invalidateMetadataCache(op.source.absolutePath)
                        affectedPaths += op.source.absolutePath
                        affectedPaths += op.target.absolutePath
                        undoOps += BatchUndoOperation(op.source.absolutePath, op.target.absolutePath, wasCopy = op.copyInsteadOfMove)
                        op.pruneParent?.let { sourceDirsToPrune += it }
                    } else {
                        failedCount.incrementAndGet()
                        errors += "Failed to ${op.failVerb} ${op.source.name}"
                    }
                } catch (t: Throwable) {
                    failedCount.incrementAndGet()
                    errors += "${op.source.name}: ${t.message ?: "error"}"
                } finally {
                    reportProgress(op.source.name)
                }
            }
        } else {
            // Independent per-file mutations & SMB transfers run across the bounded parallel worker pool
            val execConcurrency = if (preset.actionType == BatchActionType.MOVE_COPY) 4 else workerConcurrency
            parallelForEachIndexed(sorted, concurrency = execConcurrency) { index, file ->
                val meta = metaMap[file.absolutePath] ?: BatchFileMetadata()
                try {
                    when (preset.actionType) {
                        BatchActionType.MOVE_COPY -> {
                            val cfg = preset.moveConfig
                            val remoteName = cfg.smbRemoteName.trim()
                            if (remoteName.isBlank()) {
                                skippedCount.incrementAndGet()
                            } else {
                                val dstFs = RcloneEngine.normalizeRemoteFs(remoteName)
                                val sub = cfg.smbRemotePath.trim('/')
                                val dstRemote = if (sub.isEmpty()) file.name else "$sub/${file.name}"
                                val srcFs = file.parentFile?.absolutePath ?: "/"
                                val transferResult = if (cfg.copyInsteadOfMove) {
                                    RcloneEngine.copyFile(context, srcFs, file.name, dstFs, dstRemote, async = false)
                                        .map { Unit }
                                } else {
                                    RcloneEngine.moveFile(context, srcFs, file.name, dstFs, dstRemote)
                                }
                                if (transferResult.isSuccess) {
                                    processedCount.incrementAndGet()
                                    if (!cfg.copyInsteadOfMove) invalidateMetadataCache(file.absolutePath)
                                    affectedPaths += file.absolutePath
                                    if (cfg.deleteEmptyFolders && !cfg.copyInsteadOfMove) {
                                        file.parentFile?.let { sourceDirsToPrune += it }
                                    }
                                } else {
                                    failedCount.incrementAndGet()
                                    errors += "SMB ${file.name}: ${transferResult.exceptionOrNull()?.message ?: "transfer failed"}"
                                }
                            }
                        }

                        BatchActionType.EXIF_EDIT -> {
                            if (applyExifEditToFile(file, preset.exifEditConfig)) {
                                processedCount.incrementAndGet()
                                invalidateMetadataCache(file.absolutePath)
                                affectedPaths += file.absolutePath
                            } else {
                                skippedCount.incrementAndGet()
                            }
                        }

                        BatchActionType.DATE_SHIFT -> {
                            val delta = preset.dateShiftConfig.totalDeltaMillis
                            if (delta == 0L) {
                                skippedCount.incrementAndGet()
                            } else {
                                val baseMs = meta.captureDateMillis ?: file.lastModified()
                                val newMs = (baseMs + delta).coerceAtLeast(0L)
                                if (writeDateToFile(file, newMs, writeExif = true, writeMtime = preset.dateShiftConfig.syncFileModifiedDate)) {
                                    processedCount.incrementAndGet()
                                    invalidateMetadataCache(file.absolutePath)
                                    affectedPaths += file.absolutePath
                                } else {
                                    failedCount.incrementAndGet()
                                    errors += "Date shift failed: ${file.name}"
                                }
                            }
                        }

                        BatchActionType.DATE_SET_INCREMENT -> {
                            val cfg = preset.dateSetIncrementConfig
                            val newMs = cfg.baseEpochMillis + (index.toLong() * cfg.stepMillis)
                            if (writeDateToFile(file, newMs, writeExif = true, writeMtime = cfg.syncFileModifiedDate)) {
                                processedCount.incrementAndGet()
                                invalidateMetadataCache(file.absolutePath)
                                affectedPaths += file.absolutePath
                            } else {
                                failedCount.incrementAndGet()
                                errors += "Set date failed: ${file.name}"
                            }
                        }

                        BatchActionType.PARSE_DATE_FROM_FILENAME -> {
                            val cfg = preset.filenameDateConfig
                            if (cfg.onlyIfExifMissing && meta.captureDateMillis != null) {
                                skippedCount.incrementAndGet()
                            } else {
                                val parsed = BatchFilenameDateParser.parse(file.name, cfg.customRegex, cfg.customDateFormat)
                                if (parsed == null) {
                                    skippedCount.incrementAndGet()
                                } else if (writeDateToFile(file, parsed.epochMillis, cfg.writeExifDate, cfg.writeFileModifiedDate)) {
                                    processedCount.incrementAndGet()
                                    invalidateMetadataCache(file.absolutePath)
                                    affectedPaths += file.absolutePath
                                } else {
                                    failedCount.incrementAndGet()
                                    errors += "Filename date write failed: ${file.name}"
                                }
                            }
                        }

                        BatchActionType.FIX_FILE_MODIFIED_DATE -> {
                            val exifMs = meta.captureDateMillis
                            if (exifMs == null || abs(file.lastModified() - exifMs) <= 2_000L) {
                                skippedCount.incrementAndGet()
                            } else if (file.setLastModified(exifMs)) {
                                processedCount.incrementAndGet()
                                invalidateMetadataCache(file.absolutePath)
                                affectedPaths += file.absolutePath
                            } else {
                                failedCount.incrementAndGet()
                                errors += "Could not set mtime: ${file.name}"
                            }
                        }

                        BatchActionType.GPX_GEOTAG -> {
                            val cfg = preset.gpxConfig
                            val hasGps = meta.latitude != null && meta.longitude != null
                            if (gpxPoints.isEmpty() || (hasGps && !cfg.overwriteExistingGps)) {
                                skippedCount.incrementAndGet()
                            } else {
                                val photoMs = meta.captureDateMillis ?: file.lastModified()
                                val match = BatchGpxEngine.matchTimestamp(
                                    points = gpxPoints,
                                    photoEpochMillis = photoMs,
                                    maxTimeGapSeconds = cfg.maxTimeGapSeconds,
                                    cameraTimezoneOffsetSeconds = cfg.cameraTimezoneOffsetSeconds,
                                    interpolate = cfg.interpolateTrackpoints
                                )
                                if (match == null) {
                                    skippedCount.incrementAndGet()
                                } else if (writeGpsToFile(file, match.latitude, match.longitude, match.altitudeMeters)) {
                                    processedCount.incrementAndGet()
                                    invalidateMetadataCache(file.absolutePath)
                                    affectedPaths += file.absolutePath
                                } else {
                                    failedCount.incrementAndGet()
                                    errors += "GPX write failed: ${file.name}"
                                }
                            }
                        }

                        BatchActionType.ADD_EXIF_THUMBNAILS -> {
                            when (BatchExifThumbnailInjector.addMissingThumbnail(context, file, preset.thumbnailConfig)) {
                                BatchExifThumbnailInjector.Outcome.ADDED -> {
                                    processedCount.incrementAndGet()
                                    invalidateMetadataCache(file.absolutePath)
                                    affectedPaths += file.absolutePath
                                }
                                BatchExifThumbnailInjector.Outcome.ALREADY_PRESENT,
                                BatchExifThumbnailInjector.Outcome.UNSUPPORTED_FORMAT -> skippedCount.incrementAndGet()
                                BatchExifThumbnailInjector.Outcome.FAILED -> {
                                    failedCount.incrementAndGet()
                                    errors += "Thumbnail embed failed: ${file.name}"
                                }
                            }
                        }

                        BatchActionType.OPTIMIZE_IMAGES -> {
                            val opt = optimizeImageFile(file, preset.optimizeConfig)
                            if (opt.succeeded) {
                                processedCount.incrementAndGet()
                                bytesSavedTotal.addAndGet(opt.bytesSaved)
                                affectedPaths += opt.outputPath
                                if (preset.optimizeConfig.replaceOriginal) {
                                    invalidateMetadataCache(file.absolutePath)
                                    affectedPaths += file.absolutePath
                                }
                            } else if (opt.skipped) {
                                skippedCount.incrementAndGet()
                            } else {
                                failedCount.incrementAndGet()
                                errors += "Optimize failed: ${file.name}"
                            }
                        }

                        else -> skippedCount.incrementAndGet()
                    }
                } catch (t: Throwable) {
                    failedCount.incrementAndGet()
                    errors += "${file.name}: ${t.message ?: "error"}"
                } finally {
                    reportProgress(file.name)
                }
            }
        }

        val processed = processedCount.get()
        val skipped = skippedCount.get()
        val failed = failedCount.get()
        val bytesSaved = bytesSavedTotal.get()

        // Delete empty source folders if requested
        sourceDirsToPrune.forEach { dir ->
            runCatching {
                if (dir.isDirectory && dir.listFiles()?.isEmpty() == true) {
                    dir.delete()
                }
            }
        }

        // Push undo batch if any file renames/moves occurred
        val undoBatchId = if (undoOps.isNotEmpty()) {
            val batch = BatchUndoBatch(label = preset.name, operations = undoOps.toList())
            BatchOrganizerStore.pushUndoBatch(context, batch)
            batch.id
        } else null

        val distinctAffected = affectedPaths.distinct()
        if (distinctAffected.isNotEmpty()) {
            FileExplorerEngine.notifyMediaScanner(context, distinctAffected)
        }

        val duration = System.currentTimeMillis() - startMs
        val result = BatchExecutionResult(
            title = preset.name,
            actionType = preset.actionType,
            totalScanned = candidates.size,
            processed = processed,
            skipped = skipped,
            failed = failed,
            bytesSaved = bytesSaved,
            undoBatchId = undoBatchId,
            errors = errors.toList(),
            affectedPaths = distinctAffected,
            durationMillis = duration
        )

        BatchOrganizerStore.appendRunLog(
            context,
            BatchRunLogEntry(
                trigger = trigger,
                title = preset.name,
                processed = processed,
                skipped = skipped,
                failed = failed,
                bytesSaved = bytesSaved,
                summary = "${preset.actionType.shortLabel}: $processed done, $skipped skipped, $failed failed"
            )
        )

        sendFinishedBroadcast(
            context = context,
            actionType = preset.actionType.name,
            presetName = preset.name,
            processed = processed,
            failed = failed
        )

        result
    }

    suspend fun executeWorkflow(
        context: Context,
        workflow: BatchWorkflow,
        overrideFolders: List<String> = emptyList(),
        trigger: String = "Manual",
        onStepProgress: ((stepIndex: Int, totalSteps: Int, stepName: String) -> Unit)? = null
    ): BatchExecutionResult = withContext(Dispatchers.IO) {
        BatchOrganizerStore.ensureLoaded(context)
        val presets = workflow.presetIds.mapNotNull { id ->
            BatchOrganizerStore.presets.value.firstOrNull { it.id == id }
        }
        val startMs = System.currentTimeMillis()
        var totalScanned = 0
        var totalProcessed = 0
        var totalSkipped = 0
        var totalFailed = 0
        var totalSaved = 0L
        val allErrors = ArrayList<String>()
        val allAffected = ArrayList<String>()

        presets.forEachIndexed { idx, preset ->
            coroutineContext.ensureActive()
            onStepProgress?.invoke(idx + 1, presets.size, preset.name)
            val stepRes = executePreset(
                context = context,
                preset = preset,
                overrideFolders = overrideFolders,
                trigger = "$trigger (${workflow.name})"
            )
            totalScanned += stepRes.totalScanned
            totalProcessed += stepRes.processed
            totalSkipped += stepRes.skipped
            totalFailed += stepRes.failed
            totalSaved += stepRes.bytesSaved
            allErrors += stepRes.errors
            allAffected += stepRes.affectedPaths
        }

        BatchOrganizerStore.markWorkflowRun(context, workflow.id)
        sendFinishedBroadcast(
            context = context,
            actionType = "WORKFLOW",
            presetName = workflow.name,
            processed = totalProcessed,
            failed = totalFailed
        )

        BatchExecutionResult(
            title = workflow.name,
            actionType = null,
            totalScanned = totalScanned,
            processed = totalProcessed,
            skipped = totalSkipped,
            failed = totalFailed,
            bytesSaved = totalSaved,
            errors = allErrors.toList(),
            affectedPaths = allAffected.distinct(),
            durationMillis = System.currentTimeMillis() - startMs
        )
    }

    suspend fun executeManualReview(
        context: Context,
        items: List<BatchPreviewItem>
    ): BatchExecutionResult = withContext(Dispatchers.IO) {
        val startMs = System.currentTimeMillis()
        var processed = 0
        var skipped = 0
        var failed = 0
        val errors = ArrayList<String>()
        val affected = ArrayList<String>()
        val undoOps = ArrayList<BatchUndoOperation>()

        for (item in items) {
            coroutineContext.ensureActive()
            val src = File(item.sourcePath)
            if (!src.exists()) {
                skipped++
                continue
            }
            if (item.markedForDelete) {
                if (src.delete()) {
                    processed++
                    affected += src.absolutePath
                } else {
                    failed++
                    errors += "Delete failed: ${src.name}"
                }
            } else if (item.targetName.isNotBlank() && item.targetName != src.name) {
                val safeName = sanitizeFileNamePart(item.targetName)
                val dst = File(src.parentFile ?: File("/"), safeName)
                if (dst.exists() && dst.absolutePath != src.absolutePath) {
                    failed++
                    errors += "Already exists: $safeName"
                } else if (safeRenameOrMove(src, dst, overwrite = false)) {
                    processed++
                    affected += src.absolutePath
                    affected += dst.absolutePath
                    undoOps += BatchUndoOperation(src.absolutePath, dst.absolutePath)
                } else {
                    failed++
                    errors += "Rename failed: ${src.name}"
                }
            } else {
                skipped++
            }
        }

        val undoId = if (undoOps.isNotEmpty()) {
            val batch = BatchUndoBatch(label = "Manual Review", operations = undoOps)
            BatchOrganizerStore.pushUndoBatch(context, batch)
            batch.id
        } else null

        if (affected.isNotEmpty()) {
            FileExplorerEngine.notifyMediaScanner(context, affected.distinct())
        }

        val res = BatchExecutionResult(
            title = "Manual Review",
            actionType = BatchActionType.MANUAL_REVIEW,
            totalScanned = items.size,
            processed = processed,
            skipped = skipped,
            failed = failed,
            undoBatchId = undoId,
            errors = errors,
            affectedPaths = affected.distinct(),
            durationMillis = System.currentTimeMillis() - startMs
        )
        BatchOrganizerStore.appendRunLog(
            context,
            BatchRunLogEntry(
                trigger = "Manual",
                title = "Manual Rename & Delete",
                processed = processed,
                skipped = skipped,
                failed = failed,
                summary = "$processed applied, $skipped unchanged, $failed failed"
            )
        )
        res
    }

    suspend fun undoBatch(context: Context, batch: BatchUndoBatch): BatchExecutionResult = withContext(Dispatchers.IO) {
        var restored = 0
        var failed = 0
        val affected = ArrayList<String>()
        val errors = ArrayList<String>()

        for (op in batch.operations.asReversed()) {
            val current = File(op.toPath)
            val original = File(op.fromPath)
            if (op.wasCopy) {
                if (current.exists() && current.delete()) {
                    restored++
                    affected += current.absolutePath
                } else {
                    failed++
                }
            } else {
                original.parentFile?.mkdirs()
                if (current.exists() && !original.exists() && safeRenameOrMove(current, original, overwrite = false)) {
                    restored++
                    affected += current.absolutePath
                    affected += original.absolutePath
                } else {
                    failed++
                    errors += "Could not restore ${original.name}"
                }
            }
        }

        BatchOrganizerStore.removeUndoBatch(context, batch.id)
        if (affected.isNotEmpty()) {
            FileExplorerEngine.notifyMediaScanner(context, affected.distinct())
        }
        BatchExecutionResult(
            title = "Undo: ${batch.label}",
            actionType = null,
            totalScanned = batch.operations.size,
            processed = restored,
            skipped = 0,
            failed = failed,
            errors = errors,
            affectedPaths = affected.distinct()
        )
    }

    // --- EXIF, GPS & Image Optimization Helpers ---

    private fun applyExifEditToFile(file: File, cfg: BatchExifEditConfig): Boolean {
        if (file.extension.lowercase(Locale.ROOT) !in EXIF_WRITABLE_EXTENSIONS) return false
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

    private fun writeDateToFile(
        file: File,
        epochMillis: Long,
        writeExif: Boolean,
        writeMtime: Boolean
    ): Boolean {
        val origMtime = file.lastModified()
        var ok = false
        if (writeExif && file.extension.lowercase(Locale.ROOT) in EXIF_WRITABLE_EXTENSIONS) {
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

    private fun writeGpsToFile(
        file: File,
        latitude: Double,
        longitude: Double,
        altitudeMeters: Double?
    ): Boolean {
        if (file.extension.lowercase(Locale.ROOT) !in EXIF_WRITABLE_EXTENSIONS) return false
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

    private data class OptimizeOutcome(
        val succeeded: Boolean,
        val skipped: Boolean = false,
        val outputPath: String = "",
        val bytesSaved: Long = 0L
    )

    private fun optimizeImageFile(file: File, cfg: BatchOptimizeConfig): OptimizeOutcome {
        if (file.extension.lowercase(Locale.ROOT) !in IMAGE_EXTENSIONS) {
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

    // --- Utilities ---

    private fun templateUsesLocation(template: String): Boolean =
        template.contains("{COUNTRY}") || template.contains("{STATE}") ||
            template.contains("{CITY}") || template.contains("{SUBLOCATION}")

    private fun sortFiles(
        files: List<File>,
        order: BatchSortOrder,
        metaMap: Map<String, BatchFileMetadata>
    ): List<File> = when (order) {
        BatchSortOrder.NAME_ASC -> files.sortedBy { it.name.lowercase(Locale.ROOT) }
        BatchSortOrder.NAME_DESC -> files.sortedByDescending { it.name.lowercase(Locale.ROOT) }
        BatchSortOrder.EXIF_DATE_ASC -> files.sortedBy { metaMap[it.absolutePath]?.captureDateMillis ?: it.lastModified() }
        BatchSortOrder.EXIF_DATE_DESC -> files.sortedByDescending { metaMap[it.absolutePath]?.captureDateMillis ?: it.lastModified() }
        BatchSortOrder.MODIFIED_ASC -> files.sortedBy { it.lastModified() }
        BatchSortOrder.MODIFIED_DESC -> files.sortedByDescending { it.lastModified() }
        BatchSortOrder.SIZE_ASC -> files.sortedBy { it.length() }
        BatchSortOrder.SIZE_DESC -> files.sortedByDescending { it.length() }
    }

    private fun resolveCollision(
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

    private fun resolveUniqueFile(desired: File): File {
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

    private fun safeRenameOrMove(src: File, dst: File, overwrite: Boolean): Boolean {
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

    private fun safeCopy(src: File, dst: File, overwrite: Boolean): Boolean {
        dst.parentFile?.let { if (!it.exists()) it.mkdirs() }
        if (dst.exists() && !overwrite) return false
        val mtime = src.lastModified()
        return runCatching {
            fastChannelCopy(src, dst)
            if (mtime > 0L) dst.setLastModified(mtime)
            true
        }.getOrDefault(false)
    }

    internal fun parseExifDateMillis(dateStr: String?, subSec: String? = null): Long? {
        if (dateStr.isNullOrBlank()) return null
        val cleaned = dateStr.trim()
        if (cleaned.startsWith("0000")) return null
        val base = runCatching {
            SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).apply {
                isLenient = false
            }.parse(cleaned)?.time
        }.getOrNull() ?: return null
        val ms = subSec?.trim()?.take(3)?.padEnd(3, '0')?.toIntOrNull()?.coerceIn(0, 999) ?: 0
        return base + ms
    }

    fun formatDisplayDate(epochMillis: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(epochMillis))

    // --- SMB / Remote Source Support ---

    private suspend fun collectRemoteCandidateEntries(
        context: Context,
        remoteName: String,
        remotePath: String,
        filter: BatchFileFilter
    ): List<RcloneEntry> {
        val cleanRemote = remoteName.trim()
        if (cleanRemote.isBlank()) return emptyList()
        val compiled = CompiledBasicFilter(filter)
        val out = ArrayList<RcloneEntry>()
        val queue = ArrayDeque<String>()
        queue.add(RcloneEngine.normalizeSubPath(remotePath))
        val visited = HashSet<String>()

        while (queue.isNotEmpty()) {
            coroutineContext.ensureActive()
            val dir = queue.removeFirst()
            if (!visited.add(dir)) continue
            val entries = RcloneEngine.listEntries(
                context = context,
                remoteName = cleanRemote,
                remotePath = dir,
                forceRefresh = false,
                includeModTime = true
            ).getOrNull().orEmpty()
            for (entry in entries) {
                if (!filter.includeHidden && entry.name.startsWith(".")) continue
                val fullPath = entry.path.takeIf { it.isNotBlank() }
                    ?: if (dir.isEmpty()) entry.name else "$dir/${entry.name}"
                if (entry.isDir) {
                    if (filter.recursive) queue.add(RcloneEngine.normalizeSubPath(fullPath))
                } else if (compiled.matchesRemote(entry.name, entry.size)) {
                    out += entry.copy(path = RcloneEngine.normalizeSubPath(fullPath))
                }
            }
        }
        return out
    }

    internal fun parseIsoModTimeMillis(modTime: String): Long {
        val raw = modTime.trim()
        if (raw.isEmpty()) return 0L
        // Normalize fractional seconds and trailing Z / timezone offset for SimpleDateFormat
        val cleaned = raw.replace(Regex("\\.\\d+"), "")
        val patterns = listOf(
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ss",
            "yyyy-MM-dd HH:mm:ss"
        )
        for (pat in patterns) {
            val parsed = runCatching {
                SimpleDateFormat(pat, Locale.US).apply {
                    if (pat.endsWith("'Z'")) timeZone = TimeZone.getTimeZone("UTC")
                }.parse(cleaned)?.time
            }.getOrNull()
            if (parsed != null && parsed > 0L) return parsed
        }
        return 0L
    }

    private fun sortRemoteEntries(entries: List<RcloneEntry>, order: BatchSortOrder): List<RcloneEntry> = when (order) {
        BatchSortOrder.NAME_ASC -> entries.sortedBy { it.name.lowercase(Locale.ROOT) }
        BatchSortOrder.NAME_DESC -> entries.sortedByDescending { it.name.lowercase(Locale.ROOT) }
        BatchSortOrder.EXIF_DATE_ASC, BatchSortOrder.MODIFIED_ASC -> entries.sortedBy { parseIsoModTimeMillis(it.modTime) }
        BatchSortOrder.EXIF_DATE_DESC, BatchSortOrder.MODIFIED_DESC -> entries.sortedByDescending { parseIsoModTimeMillis(it.modTime) }
        BatchSortOrder.SIZE_ASC -> entries.sortedBy { it.size }
        BatchSortOrder.SIZE_DESC -> entries.sortedByDescending { it.size }
    }

    private suspend fun previewRemotePreset(
        context: Context,
        preset: BatchPreset,
        maxPreviewItems: Int
    ): List<BatchPreviewItem> {
        val remoteName = preset.smbSourceRemoteName.trim()
        if (remoteName.isBlank()) return emptyList()
        val entries = collectRemoteCandidateEntries(context, remoteName, preset.smbSourceRemotePath, preset.filter)
        val sortOrder = when (preset.actionType) {
            BatchActionType.RENAME -> preset.renameConfig.sortOrder
            BatchActionType.DATE_SET_INCREMENT -> preset.dateSetIncrementConfig.sortOrder
            else -> BatchSortOrder.NAME_ASC
        }
        val sorted = sortRemoteEntries(entries, sortOrder)
        val srcFs = RcloneEngine.normalizeRemoteFs(remoteName)

        return sorted.take(maxPreviewItems).mapIndexed { index, entry ->
            coroutineContext.ensureActive()
            val modMs = parseIsoModTimeMillis(entry.modTime)
            val parentDir = entry.path.substringBeforeLast('/', "")
            val parentName = parentDir.substringAfterLast('/').ifBlank { remoteName }
            val meta = BatchFileMetadata(captureDateMillis = modMs.takeIf { it > 0L })
            val srcLabel = "$srcFs${entry.path}"

            when (preset.actionType) {
                BatchActionType.RENAME -> {
                    val cfg = preset.renameConfig
                    val counter = cfg.counterStart + (index * cfg.counterStep)
                    val newName = formatRenameTarget(entry.name, parentName, modMs, meta, cfg, counter)
                    val changed = newName != entry.name
                    BatchPreviewItem(
                        sourcePath = srcLabel,
                        sourceName = entry.name,
                        targetPath = if (parentDir.isEmpty()) "$srcFs$newName" else "$srcFs$parentDir/$newName",
                        targetName = newName,
                        actionSummary = if (changed) "SMB Rename" else "Unchanged",
                        willChange = changed
                    )
                }
                BatchActionType.ORGANIZE -> {
                    val cfg = preset.organizeConfig
                    val relDir = formatFolderPath(cfg.folderTemplate, entry.name, parentName, modMs, meta, cfg.missingMetadataFallback)
                    val destLabel = if (cfg.destinationRoot.isNotBlank()) {
                        "${cfg.destinationRoot.trimEnd('/')}/$relDir/${entry.name}"
                    } else {
                        "$srcFs$relDir/${entry.name}"
                    }
                    BatchPreviewItem(
                        sourcePath = srcLabel,
                        sourceName = entry.name,
                        targetPath = destLabel,
                        targetName = "$relDir/${entry.name}",
                        actionSummary = if (cfg.destinationRoot.isNotBlank()) {
                            if (cfg.copyInsteadOfMove) "Pull → $relDir" else "Move → $relDir"
                        } else {
                            if (cfg.copyInsteadOfMove) "SMB Copy → $relDir" else "SMB Move → $relDir"
                        },
                        willChange = true
                    )
                }
                BatchActionType.MOVE_COPY -> {
                    val cfg = preset.moveConfig
                    if (cfg.destinationType == DestinationStorageType.SMB_REMOTE) {
                        val dstName = cfg.smbRemoteName.trim()
                        val sub = cfg.smbRemotePath.trim('/')
                        val dstLabel = if (sub.isEmpty()) "$dstName:${entry.name}" else "$dstName:$sub/${entry.name}"
                        BatchPreviewItem(
                            sourcePath = srcLabel,
                            sourceName = entry.name,
                            targetPath = dstLabel,
                            targetName = dstLabel,
                            actionSummary = if (cfg.copyInsteadOfMove) "SMB → SMB Copy" else "SMB → SMB Move",
                            willChange = dstName.isNotBlank(),
                            warning = if (dstName.isBlank()) "Select destination remote" else null
                        )
                    } else {
                        val localDest = cfg.localDestinationPath.trim()
                        val targetPath = if (localDest.isNotBlank()) File(localDest, entry.name).absolutePath else entry.name
                        BatchPreviewItem(
                            sourcePath = srcLabel,
                            sourceName = entry.name,
                            targetPath = targetPath,
                            targetName = targetPath,
                            actionSummary = if (cfg.copyInsteadOfMove) "Pull from SMB" else "Move from SMB",
                            willChange = localDest.isNotBlank(),
                            warning = if (localDest.isBlank()) "Select local folder" else null
                        )
                    }
                }
                else -> BatchPreviewItem(
                    sourcePath = srcLabel,
                    sourceName = entry.name,
                    targetPath = srcLabel,
                    targetName = entry.name,
                    actionSummary = "${preset.actionType.shortLabel} (SMB)",
                    willChange = true
                )
            }
        }
    }

    private suspend fun executeRemotePreset(
        context: Context,
        preset: BatchPreset,
        trigger: String,
        onProgress: ((completed: Int, total: Int, currentName: String) -> Unit)?
    ): BatchExecutionResult {
        val startMs = System.currentTimeMillis()
        val remoteName = preset.smbSourceRemoteName.trim()
        val entries = collectRemoteCandidateEntries(context, remoteName, preset.smbSourceRemotePath, preset.filter)
        val sortOrder = when (preset.actionType) {
            BatchActionType.RENAME -> preset.renameConfig.sortOrder
            BatchActionType.DATE_SET_INCREMENT -> preset.dateSetIncrementConfig.sortOrder
            else -> BatchSortOrder.NAME_ASC
        }
        val sorted = sortRemoteEntries(entries, sortOrder)
        val srcFs = RcloneEngine.normalizeRemoteFs(remoteName)

        val gpxPoints = if (preset.actionType == BatchActionType.GPX_GEOTAG && preset.gpxConfig.gpxFilePath.isNotBlank()) {
            BatchGpxEngine.parseFile(File(preset.gpxConfig.gpxFilePath))
        } else emptyList()

        val processedCount = AtomicInteger(0)
        val skippedCount = AtomicInteger(0)
        val failedCount = AtomicInteger(0)
        val bytesSavedTotal = AtomicLong(0L)
        val completedCount = AtomicInteger(0)
        val lastProgressEmitMs = AtomicLong(0L)
        val totalFiles = sorted.size

        fun reportProgress(name: String) {
            val done = completedCount.incrementAndGet()
            if (onProgress == null) return
            val now = System.currentTimeMillis()
            val prev = lastProgressEmitMs.get()
            if (done >= totalFiles || now - prev >= 60L) {
                if (done >= totalFiles || lastProgressEmitMs.compareAndSet(prev, now)) {
                    onProgress.invoke(done, totalFiles, name)
                }
            }
        }

        val errors = Collections.synchronizedList(ArrayList<String>())
        val affectedLocalPaths = Collections.synchronizedList(ArrayList<String>())
        val stageDir = File(context.cacheDir, "batch_smb_stage_${System.currentTimeMillis()}")

        parallelForEachIndexed(sorted, concurrency = 4) { index, entry ->
            val modMs = parseIsoModTimeMillis(entry.modTime)
            val parentDir = entry.path.substringBeforeLast('/', "")
            val parentName = parentDir.substringAfterLast('/').ifBlank { remoteName }
            val baseMeta = BatchFileMetadata(captureDateMillis = modMs.takeIf { it > 0L })

            try {
                when (preset.actionType) {
                    BatchActionType.RENAME -> {
                        val cfg = preset.renameConfig
                        val counter = cfg.counterStart + (index * cfg.counterStep)
                        val newName = formatRenameTarget(entry.name, parentName, modMs, baseMeta, cfg, counter)
                        if (newName == entry.name) {
                            skippedCount.incrementAndGet()
                        } else {
                            val dstRemote = if (parentDir.isEmpty()) newName else "$parentDir/$newName"
                            val res = RcloneEngine.moveFile(context, srcFs, entry.path, srcFs, dstRemote)
                            if (res.isSuccess) {
                                processedCount.incrementAndGet()
                            } else {
                                failedCount.incrementAndGet()
                                errors += "SMB rename ${entry.name}: ${res.exceptionOrNull()?.message ?: "failed"}"
                            }
                        }
                    }

                    BatchActionType.ORGANIZE -> {
                        val cfg = preset.organizeConfig
                        val relDir = formatFolderPath(cfg.folderTemplate, entry.name, parentName, modMs, baseMeta, cfg.missingMetadataFallback)
                        if (cfg.destinationRoot.isNotBlank()) {
                            val targetDir = File(cfg.destinationRoot, relDir).apply { mkdirs() }
                            val res = if (cfg.copyInsteadOfMove) {
                                RcloneEngine.copyFile(context, srcFs, entry.path, targetDir.absolutePath, entry.name, async = false).map { Unit }
                            } else {
                                RcloneEngine.moveFile(context, srcFs, entry.path, targetDir.absolutePath, entry.name)
                            }
                            if (res.isSuccess) {
                                processedCount.incrementAndGet()
                                affectedLocalPaths += File(targetDir, entry.name).absolutePath
                            } else {
                                failedCount.incrementAndGet()
                                errors += "Pull organize ${entry.name}: ${res.exceptionOrNull()?.message ?: "failed"}"
                            }
                        } else {
                            val baseSub = RcloneEngine.normalizeSubPath(preset.smbSourceRemotePath)
                            val dstRemote = listOf(baseSub, relDir, entry.name).filter { it.isNotEmpty() }.joinToString("/")
                            if (dstRemote == entry.path) {
                                skippedCount.incrementAndGet()
                            } else {
                                val res = if (cfg.copyInsteadOfMove) {
                                    RcloneEngine.copyFile(context, srcFs, entry.path, srcFs, dstRemote, async = false).map { Unit }
                                } else {
                                    RcloneEngine.moveFile(context, srcFs, entry.path, srcFs, dstRemote)
                                }
                                if (res.isSuccess) {
                                    processedCount.incrementAndGet()
                                } else {
                                    failedCount.incrementAndGet()
                                    errors += "SMB organize ${entry.name}: ${res.exceptionOrNull()?.message ?: "failed"}"
                                }
                            }
                        }
                    }

                    BatchActionType.MOVE_COPY -> {
                        val cfg = preset.moveConfig
                        if (cfg.destinationType == DestinationStorageType.SMB_REMOTE) {
                            val dstRemoteName = cfg.smbRemoteName.trim()
                            if (dstRemoteName.isBlank()) {
                                skippedCount.incrementAndGet()
                            } else {
                                val dstFs = RcloneEngine.normalizeRemoteFs(dstRemoteName)
                                val sub = cfg.smbRemotePath.trim('/')
                                val dstRemote = if (sub.isEmpty()) entry.name else "$sub/${entry.name}"
                                val res = if (cfg.copyInsteadOfMove) {
                                    RcloneEngine.copyFile(context, srcFs, entry.path, dstFs, dstRemote, async = false).map { Unit }
                                } else {
                                    RcloneEngine.moveFile(context, srcFs, entry.path, dstFs, dstRemote)
                                }
                                if (res.isSuccess) {
                                    processedCount.incrementAndGet()
                                } else {
                                    failedCount.incrementAndGet()
                                    errors += "SMB transfer ${entry.name}: ${res.exceptionOrNull()?.message ?: "failed"}"
                                }
                            }
                        } else {
                            val localDest = cfg.localDestinationPath.trim()
                            if (localDest.isBlank()) {
                                skippedCount.incrementAndGet()
                            } else {
                                val dstDir = File(localDest).apply { mkdirs() }
                                val targetFile = File(dstDir, entry.name)
                                if (targetFile.exists() && cfg.collisionPolicy == CollisionPolicy.SKIP) {
                                    skippedCount.incrementAndGet()
                                } else {
                                    val finalTarget = if (cfg.collisionPolicy == CollisionPolicy.APPEND_NUMBER) {
                                        resolveUniqueFile(targetFile)
                                    } else targetFile
                                    val res = if (cfg.copyInsteadOfMove) {
                                        RcloneEngine.copyFile(context, srcFs, entry.path, dstDir.absolutePath, finalTarget.name, async = false).map { Unit }
                                    } else {
                                        RcloneEngine.moveFile(context, srcFs, entry.path, dstDir.absolutePath, finalTarget.name)
                                    }
                                    if (res.isSuccess) {
                                        processedCount.incrementAndGet()
                                        affectedLocalPaths += finalTarget.absolutePath
                                    } else {
                                        failedCount.incrementAndGet()
                                        errors += "Pull ${entry.name}: ${res.exceptionOrNull()?.message ?: "failed"}"
                                    }
                                }
                            }
                        }
                    }

                    BatchActionType.EXIF_EDIT,
                    BatchActionType.DATE_SHIFT,
                    BatchActionType.DATE_SET_INCREMENT,
                    BatchActionType.PARSE_DATE_FROM_FILENAME,
                    BatchActionType.GPX_GEOTAG,
                    BatchActionType.ADD_EXIF_THUMBNAILS,
                    BatchActionType.OPTIMIZE_IMAGES -> {
                        // Stage remotely -> mutate locally -> upload back to SMB
                        val workSubDir = File(stageDir, "f_$index").apply { mkdirs() }
                        val staged = File(workSubDir, entry.name)
                        try {
                            val pullRes = RcloneEngine.copyFile(context, srcFs, entry.path, workSubDir.absolutePath, entry.name, async = false)
                            if (pullRes.isFailure || !staged.isFile) {
                                failedCount.incrementAndGet()
                                errors += "Stage ${entry.name}: ${pullRes.exceptionOrNull()?.message ?: "pull failed"}"
                            } else {
                                val meta = extractMetadata(context, staged, needLocationNames = false)
                                if (!matchesExifConditions(meta, preset.filter.exifConditions)) {
                                    skippedCount.incrementAndGet()
                                } else {
                                    var uploadFile: File? = null
                                    var targetRemotePath = entry.path
                                    when (preset.actionType) {
                                        BatchActionType.EXIF_EDIT -> {
                                            if (applyExifEditToFile(staged, preset.exifEditConfig)) uploadFile = staged
                                        }
                                        BatchActionType.DATE_SHIFT -> {
                                            val delta = preset.dateShiftConfig.totalDeltaMillis
                                            if (delta != 0L) {
                                                val baseMs = meta.captureDateMillis ?: modMs.takeIf { it > 0L } ?: staged.lastModified()
                                                if (writeDateToFile(staged, (baseMs + delta).coerceAtLeast(0L), true, preset.dateShiftConfig.syncFileModifiedDate)) {
                                                    uploadFile = staged
                                                }
                                            }
                                        }
                                        BatchActionType.DATE_SET_INCREMENT -> {
                                            val cfg = preset.dateSetIncrementConfig
                                            val newMs = cfg.baseEpochMillis + (index.toLong() * cfg.stepMillis)
                                            if (writeDateToFile(staged, newMs, true, cfg.syncFileModifiedDate)) uploadFile = staged
                                        }
                                        BatchActionType.PARSE_DATE_FROM_FILENAME -> {
                                            val cfg = preset.filenameDateConfig
                                            if (!(cfg.onlyIfExifMissing && meta.captureDateMillis != null)) {
                                                val parsed = BatchFilenameDateParser.parse(entry.name, cfg.customRegex, cfg.customDateFormat)
                                                if (parsed != null && writeDateToFile(staged, parsed.epochMillis, cfg.writeExifDate, cfg.writeFileModifiedDate)) {
                                                    uploadFile = staged
                                                }
                                            }
                                        }
                                        BatchActionType.GPX_GEOTAG -> {
                                            val cfg = preset.gpxConfig
                                            val hasGps = meta.latitude != null && meta.longitude != null
                                            if (gpxPoints.isNotEmpty() && (cfg.overwriteExistingGps || !hasGps)) {
                                                val photoMs = meta.captureDateMillis ?: modMs.takeIf { it > 0L } ?: staged.lastModified()
                                                val match = BatchGpxEngine.matchTimestamp(gpxPoints, photoMs, cfg.maxTimeGapSeconds, cfg.cameraTimezoneOffsetSeconds, cfg.interpolateTrackpoints)
                                                if (match != null && writeGpsToFile(staged, match.latitude, match.longitude, match.altitudeMeters)) {
                                                    uploadFile = staged
                                                }
                                            }
                                        }
                                        BatchActionType.ADD_EXIF_THUMBNAILS -> {
                                            if (BatchExifThumbnailInjector.addMissingThumbnail(context, staged, preset.thumbnailConfig) == BatchExifThumbnailInjector.Outcome.ADDED) {
                                                uploadFile = staged
                                            }
                                        }
                                        BatchActionType.OPTIMIZE_IMAGES -> {
                                            val opt = optimizeImageFile(staged, preset.optimizeConfig.copy(outputFolderPath = workSubDir.absolutePath))
                                            if (opt.succeeded) {
                                                bytesSavedTotal.addAndGet(opt.bytesSaved)
                                                val outF = File(opt.outputPath)
                                                uploadFile = outF
                                                targetRemotePath = if (parentDir.isEmpty()) outF.name else "$parentDir/${outF.name}"
                                            }
                                        }
                                        else -> Unit
                                    }

                                    val fileToUpload = uploadFile
                                    if (fileToUpload != null && fileToUpload.isFile) {
                                        val pushRes = RcloneEngine.copyFile(context, fileToUpload.parentFile!!.absolutePath, fileToUpload.name, srcFs, targetRemotePath, async = false)
                                        if (pushRes.isSuccess) {
                                            if (preset.actionType == BatchActionType.OPTIMIZE_IMAGES && preset.optimizeConfig.replaceOriginal && targetRemotePath != entry.path) {
                                                RcloneEngine.deleteFile(context, remoteName, entry.path)
                                            }
                                            processedCount.incrementAndGet()
                                        } else {
                                            failedCount.incrementAndGet()
                                            errors += "Upload ${entry.name}: ${pushRes.exceptionOrNull()?.message ?: "push failed"}"
                                        }
                                    } else {
                                        skippedCount.incrementAndGet()
                                    }
                                }
                            }
                        } finally {
                            workSubDir.deleteRecursively()
                        }
                    }

                    else -> skippedCount.incrementAndGet()
                }
            } catch (t: Throwable) {
                failedCount.incrementAndGet()
                errors += "${entry.name}: ${t.message ?: "error"}"
            } finally {
                reportProgress(entry.name)
            }
        }

        stageDir.deleteRecursively()

        val processed = processedCount.get()
        val skipped = skippedCount.get()
        val failed = failedCount.get()
        val bytesSaved = bytesSavedTotal.get()
        val distinctAffected = affectedLocalPaths.distinct()
        if (distinctAffected.isNotEmpty()) {
            FileExplorerEngine.notifyMediaScanner(context, distinctAffected)
        }

        val duration = System.currentTimeMillis() - startMs
        val result = BatchExecutionResult(
            title = preset.name,
            actionType = preset.actionType,
            totalScanned = entries.size,
            processed = processed,
            skipped = skipped,
            failed = failed,
            bytesSaved = bytesSaved,
            errors = errors.toList(),
            affectedPaths = distinctAffected,
            durationMillis = duration
        )

        BatchOrganizerStore.appendRunLog(
            context,
            BatchRunLogEntry(
                trigger = trigger,
                title = preset.name,
                processed = processed,
                skipped = skipped,
                failed = failed,
                bytesSaved = bytesSaved,
                summary = "${preset.actionType.shortLabel} (SMB): $processed done, $skipped skipped, $failed failed"
            )
        )

        sendFinishedBroadcast(context, preset.actionType.name, preset.name, processed, failed)
        return result
    }

    private fun sendFinishedBroadcast(
        context: Context,
        actionType: String,
        presetName: String,
        processed: Int,
        failed: Int
    ) {
        runCatching {
            val intent = Intent(ACTION_FINISHED).apply {
                putExtra(EXTRA_ACTION_TYPE, actionType)
                putExtra(EXTRA_ACTION_PRESET, presetName)
                putExtra(EXTRA_PROCESSED_COUNT, processed)
                putExtra(EXTRA_FAILED_COUNT, failed)
                putExtra(EXTRA_STATUS, if (failed == 0) "SUCCESS" else "COMPLETED_WITH_ERRORS")
            }
            context.sendBroadcast(intent)
        }
    }
}
