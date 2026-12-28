package com.amresalehin.emregallery.studio.batchorganizer

import android.content.Context
import android.location.Geocoder
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/**
 * Extracts and caches EXIF metadata, performs grid-cached reverse geocoding,
 * determines whether a preset requires EXIF inspection, and formats/parses EXIF dates.
 */
object BatchMetadataExtractor {

    // Grid-rounded (~1.1 km) reverse-geocoding cache to avoid repeated Geocoder IPC calls
    private data class GeoPlace(val country: String, val state: String, val city: String, val sublocation: String)
    private val geocodeCache = ConcurrentHashMap<String, GeoPlace>()

    // Bounded in-memory EXIF cache keyed by "path|mtime|size" so Preview -> Run skips duplicate disk reads
    private data class CachedMetadata(val meta: BatchFileMetadata, val hasLocationNames: Boolean)
    private const val MAX_METADATA_CACHE_ENTRIES = 100_000
    private val metadataCache = ConcurrentHashMap<String, CachedMetadata>()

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

    internal fun invalidateMetadataCache(path: String) {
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

    fun extractMetadata(
        context: Context?,
        file: File,
        needLocationNames: Boolean = false
    ): BatchFileMetadata {
        val ext = file.extension.lowercase(Locale.ROOT)
        if (ext !in BatchOrganizerConstants.IMAGE_EXTENSIONS) {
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

    internal fun templateUsesLocation(template: String): Boolean =
        template.contains("{COUNTRY}") || template.contains("{STATE}") ||
            template.contains("{CITY}") || template.contains("{SUBLOCATION}")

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
}
