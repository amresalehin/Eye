package com.amresalehin.emregallery.studio.metadata

import android.content.Context
import android.net.Uri
import android.os.Environment
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import com.amresalehin.emregallery.core.catalog.MediaItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.File
import java.io.StringReader
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs

/**
 * Pure-Kotlin ExifTool-compatible metadata engine powering the Metadata & Sidecars screen.
 *
 * Implements core ExifTool workflows without external binaries:
 * - Arbitrary EXIF & XMP tag catalog, aliases, read/write/delete (`-TAG=VALUE`, `-TAG=`)
 * - ExifTool CLI-style command parser & dry-run planner (`-AllDates+=`, `-gps:all=`, `-all=`, `-DateTimeOriginal<Filename`, etc.)
 * - Filename-to-EXIF timestamp parser (`-DateTimeOriginal<Filename`)
 * - Incremental timestamp sequencing (for `NoDate` archives)
 * - GPX track parser & linear-interpolated geotagging (`-geotag track.gpx`)
 * - Selective tag cloning (`-TagsFromFile SRC`)
 * - ExifTool-compatible JSON (`-j -G1`) & CSV (`-csv`) metadata export
 * - Two-way `.xmp` sidecar batch sync & import
 */
object ExifToolEngine {

    enum class TagCategory(val label: String) {
        EDITORIAL("Editorial"),
        CAMERA("Camera"),
        EXPOSURE("Exposure"),
        DATES("Dates"),
        GPS("GPS"),
        XMP("XMP"),
        TECHNICAL("Technical")
    }

    data class ExifTagSpec(
        val key: String,
        val displayName: String,
        val category: TagCategory,
        val example: String,
        val isXmp: Boolean = false
    )

    data class ExifToolRecipe(
        val label: String,
        val command: String
    )

    val QUICK_RECIPES: List<ExifToolRecipe> = listOf(
        ExifToolRecipe("Strip GPS", "-gps:all="),
        ExifToolRecipe("Privacy Clean", "-all= -TagsFromFile @ -Orientation -Copyright"),
        ExifToolRecipe("Date ← Filename", "-DateTimeOriginal<Filename"),
        ExifToolRecipe("File Time ← EXIF", "-FileModifyDate<DateTimeOriginal"),
        ExifToolRecipe("EXIF ← File Time", "-DateTimeOriginal<FileModifyDate"),
        ExifToolRecipe("Shift +5h30m", "-AllDates+=\"0:0:0 5:30:0\""),
        ExifToolRecipe("Strip Camera IDs", "-Camera:all="),
        ExifToolRecipe("5★ + Green", "-XMP:Rating=5 -XMP:Label=Green")
    )

    val WRITABLE_TAG_CATALOG: List<ExifTagSpec> = listOf(
        // Editorial
        ExifTagSpec("DocumentName", "Title / DocumentName", TagCategory.EDITORIAL, "Sunset at Howrah Bridge"),
        ExifTagSpec(ExifInterface.TAG_IMAGE_DESCRIPTION, "Description / Caption", TagCategory.EDITORIAL, "Golden hour view"),
        ExifTagSpec(ExifInterface.TAG_ARTIST, "Artist / Author", TagCategory.EDITORIAL, "Amre Salehin"),
        ExifTagSpec(ExifInterface.TAG_COPYRIGHT, "Copyright", TagCategory.EDITORIAL, "© 2026 Amre Salehin"),
        ExifTagSpec(ExifInterface.TAG_USER_COMMENT, "UserComment", TagCategory.EDITORIAL, "Shot on tripod"),
        ExifTagSpec(ExifInterface.TAG_CAMERA_OWNER_NAME, "CameraOwnerName", TagCategory.EDITORIAL, "Amre Salehin"),
        // Camera
        ExifTagSpec(ExifInterface.TAG_MAKE, "Make", TagCategory.CAMERA, "Fujifilm"),
        ExifTagSpec(ExifInterface.TAG_MODEL, "Model", TagCategory.CAMERA, "X-T5"),
        ExifTagSpec(ExifInterface.TAG_LENS_MAKE, "LensMake", TagCategory.CAMERA, "FUJIFILM"),
        ExifTagSpec(ExifInterface.TAG_LENS_MODEL, "LensModel", TagCategory.CAMERA, "XF 35mm f/1.4 R"),
        ExifTagSpec(ExifInterface.TAG_SOFTWARE, "Software", TagCategory.CAMERA, "Emre Gallery"),
        ExifTagSpec(ExifInterface.TAG_BODY_SERIAL_NUMBER, "BodySerialNumber", TagCategory.CAMERA, "SN123456"),
        ExifTagSpec(ExifInterface.TAG_LENS_SERIAL_NUMBER, "LensSerialNumber", TagCategory.CAMERA, "LSN987654"),
        // Exposure
        ExifTagSpec(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, "ISO", TagCategory.EXPOSURE, "400"),
        ExifTagSpec(ExifInterface.TAG_F_NUMBER, "FNumber (Aperture)", TagCategory.EXPOSURE, "1.8"),
        ExifTagSpec(ExifInterface.TAG_EXPOSURE_TIME, "ExposureTime (sec)", TagCategory.EXPOSURE, "0.008"),
        ExifTagSpec(ExifInterface.TAG_FOCAL_LENGTH, "FocalLength (mm)", TagCategory.EXPOSURE, "3500/100"),
        ExifTagSpec(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, "FocalLengthIn35mmFilm", TagCategory.EXPOSURE, "50"),
        ExifTagSpec(ExifInterface.TAG_EXPOSURE_BIAS_VALUE, "ExposureBiasValue (EV)", TagCategory.EXPOSURE, "-0.33"),
        ExifTagSpec(ExifInterface.TAG_WHITE_BALANCE, "WhiteBalance (0=Auto,1=Manual)", TagCategory.EXPOSURE, "0"),
        ExifTagSpec(ExifInterface.TAG_FLASH, "Flash", TagCategory.EXPOSURE, "0"),
        ExifTagSpec(ExifInterface.TAG_METERING_MODE, "MeteringMode", TagCategory.EXPOSURE, "5"),
        ExifTagSpec(ExifInterface.TAG_EXPOSURE_PROGRAM, "ExposureProgram", TagCategory.EXPOSURE, "3"),
        // Dates
        ExifTagSpec(ExifInterface.TAG_DATETIME_ORIGINAL, "DateTimeOriginal", TagCategory.DATES, "2026:12:16 18:30:00"),
        ExifTagSpec(ExifInterface.TAG_DATETIME_DIGITIZED, "CreateDate / DateTimeDigitized", TagCategory.DATES, "2026:12:16 18:30:00"),
        ExifTagSpec(ExifInterface.TAG_DATETIME, "ModifyDate / DateTime", TagCategory.DATES, "2026:12:16 18:30:00"),
        ExifTagSpec("OffsetTimeOriginal", "OffsetTimeOriginal", TagCategory.DATES, "+05:30"),
        ExifTagSpec("OffsetTimeDigitized", "OffsetTimeDigitized", TagCategory.DATES, "+05:30"),
        ExifTagSpec("OffsetTime", "OffsetTime", TagCategory.DATES, "+05:30"),
        // GPS
        ExifTagSpec(ExifInterface.TAG_GPS_LATITUDE, "GPSLatitude", TagCategory.GPS, "22.5726"),
        ExifTagSpec(ExifInterface.TAG_GPS_LONGITUDE, "GPSLongitude", TagCategory.GPS, "88.3639"),
        ExifTagSpec(ExifInterface.TAG_GPS_ALTITUDE, "GPSAltitude (m)", TagCategory.GPS, "12.5"),
        ExifTagSpec(ExifInterface.TAG_GPS_IMG_DIRECTION, "GPSImgDirection", TagCategory.GPS, "180/1"),
        // Technical
        ExifTagSpec(ExifInterface.TAG_ORIENTATION, "Orientation (1..8)", TagCategory.TECHNICAL, "1"),
        ExifTagSpec(ExifInterface.TAG_COLOR_SPACE, "ColorSpace (1=sRGB)", TagCategory.TECHNICAL, "1"),
        ExifTagSpec(ExifInterface.TAG_IMAGE_UNIQUE_ID, "ImageUniqueID", TagCategory.TECHNICAL, "a1b2c3d4"),
        // XMP
        ExifTagSpec("xmp:Rating", "XMP Rating (0..5)", TagCategory.XMP, "5", isXmp = true),
        ExifTagSpec("xmp:Label", "XMP Label", TagCategory.XMP, "Green", isXmp = true),
        ExifTagSpec("dc:subject", "XMP Keywords / Subject", TagCategory.XMP, "street, kolkata", isXmp = true),
        ExifTagSpec("photoshop:City", "XMP City", TagCategory.XMP, "Kolkata", isXmp = true),
        ExifTagSpec("photoshop:State", "XMP State", TagCategory.XMP, "West Bengal", isXmp = true),
        ExifTagSpec("photoshop:Country", "XMP Country", TagCategory.XMP, "India", isXmp = true),
        ExifTagSpec("photoshop:Headline", "XMP Headline", TagCategory.XMP, "Monsoon Evening", isXmp = true),
        ExifTagSpec("photoshop:Credit", "XMP Credit", TagCategory.XMP, "Personal Archive", isXmp = true),
        ExifTagSpec("photoshop:Source", "XMP Source", TagCategory.XMP, "Camera RAW", isXmp = true)
    )

    private val TAG_ALIASES: Map<String, String> = mapOf(
        "title" to "DocumentName",
        "documentname" to "DocumentName",
        "description" to ExifInterface.TAG_IMAGE_DESCRIPTION,
        "caption" to ExifInterface.TAG_IMAGE_DESCRIPTION,
        "imagedescription" to ExifInterface.TAG_IMAGE_DESCRIPTION,
        "artist" to ExifInterface.TAG_ARTIST,
        "author" to ExifInterface.TAG_ARTIST,
        "creator" to ExifInterface.TAG_ARTIST,
        "copyright" to ExifInterface.TAG_COPYRIGHT,
        "rights" to ExifInterface.TAG_COPYRIGHT,
        "make" to ExifInterface.TAG_MAKE,
        "model" to ExifInterface.TAG_MODEL,
        "lens" to ExifInterface.TAG_LENS_MODEL,
        "lensmodel" to ExifInterface.TAG_LENS_MODEL,
        "lensmake" to ExifInterface.TAG_LENS_MAKE,
        "software" to ExifInterface.TAG_SOFTWARE,
        "usercomment" to ExifInterface.TAG_USER_COMMENT,
        "comment" to ExifInterface.TAG_USER_COMMENT,
        "owner" to ExifInterface.TAG_CAMERA_OWNER_NAME,
        "cameraownername" to ExifInterface.TAG_CAMERA_OWNER_NAME,
        "iso" to ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
        "isospeedratings" to ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
        "photographicsensitivity" to ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
        "aperture" to ExifInterface.TAG_F_NUMBER,
        "fnumber" to ExifInterface.TAG_F_NUMBER,
        "shutterspeed" to ExifInterface.TAG_EXPOSURE_TIME,
        "exposuretime" to ExifInterface.TAG_EXPOSURE_TIME,
        "focallength" to ExifInterface.TAG_FOCAL_LENGTH,
        "focallengthin35mmformat" to ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM,
        "focallengthin35mmfilm" to ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM,
        "exposurecompensation" to ExifInterface.TAG_EXPOSURE_BIAS_VALUE,
        "exposurebiasvalue" to ExifInterface.TAG_EXPOSURE_BIAS_VALUE,
        "orientation" to ExifInterface.TAG_ORIENTATION,
        "datetimeoriginal" to ExifInterface.TAG_DATETIME_ORIGINAL,
        "createdate" to ExifInterface.TAG_DATETIME_DIGITIZED,
        "datetimedigitized" to ExifInterface.TAG_DATETIME_DIGITIZED,
        "modifydate" to ExifInterface.TAG_DATETIME,
        "datetime" to ExifInterface.TAG_DATETIME,
        "offsettimeoriginal" to "OffsetTimeOriginal",
        "offsettimedigitized" to "OffsetTimeDigitized",
        "offsettime" to "OffsetTime"
    )

    fun resolveCanonicalExifKey(tag: String): String {
        val cleaned = tag.trim().substringAfter(':')
        return TAG_ALIASES[cleaned.lowercase(Locale.ROOT)] ?: cleaned
    }

    /**
     * Parses common date strings (`yyyy:MM:dd HH:mm:ss`, `yyyy-MM-dd HH:mm:ss`, ISO-8601, `yyyy-MM-dd`)
     * into epoch milliseconds using local timezone unless offset is provided.
     */
    fun parseDateInput(raw: String, offsetTime: String = ""): Long? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val tz = if (offsetTime.isNotBlank()) TimeZone.getTimeZone("GMT$offsetTime") else TimeZone.getDefault()
        val patterns = listOf(
            "yyyy:MM:dd HH:mm:ss",
            "yyyy-MM-dd HH:mm:ss",
            "yyyy/MM/dd HH:mm:ss",
            "yyyy-MM-dd'T'HH:mm:ss",
            "yyyy:MM:dd HH:mm",
            "yyyy-MM-dd HH:mm",
            "yyyy-MM-dd",
            "yyyy:MM:dd"
        )
        for (pattern in patterns) {
            val parsed = runCatching {
                SimpleDateFormat(pattern, Locale.US).apply {
                    isLenient = false
                    timeZone = tz
                }.parse(trimmed)?.time
            }.getOrNull()
            if (parsed != null) return parsed
        }
        return runCatching { Instant.parse(trimmed).toEpochMilli() }.getOrNull()
    }

    fun formatExifDate(millis: Long, offsetTime: String = ""): String {
        val tz = if (offsetTime.isNotBlank()) TimeZone.getTimeZone("GMT$offsetTime") else TimeZone.getDefault()
        return SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).apply {
            timeZone = tz
        }.format(Date(millis))
    }

    /**
     * Parses ExifTool shift expressions:
     * - `Y:M:D h:m:s` (e.g. `0:0:1 2:30:0`)
     * - `D h:m:s` or `h:m:s` (e.g. `5:30:0`)
     * - Shorthand durations (`2h`, `30m`, `1d`, `45s`, `1d 2h 30m`)
     * Returns positive duration in milliseconds (caller applies sign from `+=` / `-=`).
     */
    fun parseShiftExpression(expr: String): Long? {
        val clean = expr.trim()
        if (clean.isEmpty()) return null

        // Format: Y:M:D h:m:s
        val fullMatch = Regex("^(\\d+):(\\d+):(\\d+)\\s+(\\d+):(\\d+):(\\d+)$").matchEntire(clean)
        if (fullMatch != null) {
            val y = fullMatch.groupValues[1].toLong()
            val mo = fullMatch.groupValues[2].toLong()
            val d = fullMatch.groupValues[3].toLong()
            val h = fullMatch.groupValues[4].toLong()
            val mi = fullMatch.groupValues[5].toLong()
            val s = fullMatch.groupValues[6].toLong()
            val totalDays = y * 365L + mo * 30L + d
            return (((totalDays * 24L + h) * 60L + mi) * 60L + s) * 1000L
        }

        // Format: D h:m:s
        val dhmsMatch = Regex("^(\\d+)\\s+(\\d+):(\\d+):(\\d+)$").matchEntire(clean)
        if (dhmsMatch != null) {
            val d = dhmsMatch.groupValues[1].toLong()
            val h = dhmsMatch.groupValues[2].toLong()
            val mi = dhmsMatch.groupValues[3].toLong()
            val s = dhmsMatch.groupValues[4].toLong()
            return (((d * 24L + h) * 60L + mi) * 60L + s) * 1000L
        }

        // Format: h:m:s
        val hmsMatch = Regex("^(\\d+):(\\d+):(\\d+)$").matchEntire(clean)
        if (hmsMatch != null) {
            val h = hmsMatch.groupValues[1].toLong()
            val mi = hmsMatch.groupValues[2].toLong()
            val s = hmsMatch.groupValues[3].toLong()
            return ((h * 60L + mi) * 60L + s) * 1000L
        }

        // Format: shorthand tokens like 1d 2h 30m 15s
        val tokenRegex = Regex("(\\d+)\\s*([dhms])", RegexOption.IGNORE_CASE)
        val matches = tokenRegex.findAll(clean).toList()
        if (matches.isNotEmpty()) {
            var totalMs = 0L
            for (m in matches) {
                val n = m.groupValues[1].toLong()
                when (m.groupValues[2].lowercase(Locale.ROOT)) {
                    "d" -> totalMs += n * 86_400_000L
                    "h" -> totalMs += n * 3_600_000L
                    "m" -> totalMs += n * 60_000L
                    "s" -> totalMs += n * 1_000L
                }
            }
            return totalMs
        }
        return null
    }

    /**
     * Parses capture date/time from common camera, phone, WhatsApp, and screenshot filenames
     * (`-DateTimeOriginal<Filename`).
     */
    fun parseDateFromFilename(filename: String): Long? {
        val base = filename.substringBeforeLast('.', filename)
        val pattern = Regex(
            "(?<!\\d)((?:19|20)\\d{2})[-_.]?([01]\\d)[-_.]?([0-3]\\d)(?:[T _-]?([0-2]\\d)[-_.:]?([0-5]\\d)(?:[-_.:]?([0-5]\\d))?)?(?!\\d)"
        )
        val match = pattern.find(base) ?: return null
        val year = match.groupValues[1].toIntOrNull() ?: return null
        val month = match.groupValues[2].toIntOrNull()?.takeIf { it in 1..12 } ?: return null
        val day = match.groupValues[3].toIntOrNull()?.takeIf { it in 1..31 } ?: return null
        val hour = match.groupValues[4].toIntOrNull()?.takeIf { it in 0..23 } ?: 12
        val minute = match.groupValues[5].toIntOrNull()?.takeIf { it in 0..59 } ?: 0
        val second = match.groupValues[6].toIntOrNull()?.takeIf { it in 0..59 } ?: 0
        return runCatching {
            LocalDateTime.of(year, month, day, hour, minute, second)
                .atZone(ZoneId.systemDefault())
                .toInstant()
                .toEpochMilli()
        }.getOrNull()
    }

    /**
     * Shell-style argument tokenizer supporting single and double quotes.
     */
    fun tokenizeArgs(commandLine: String): List<String> {
        val tokens = ArrayList<String>()
        val current = StringBuilder()
        var quoteChar: Char? = null
        var i = 0
        while (i < commandLine.length) {
            val ch = commandLine[i]
            when {
                ch == '\\' && i + 1 < commandLine.length && quoteChar != '\'' -> {
                    current.append(commandLine[i + 1])
                    i += 2
                    continue
                }
                quoteChar != null -> {
                    if (ch == quoteChar) {
                        quoteChar = null
                    } else {
                        current.append(ch)
                    }
                }
                ch == '"' || ch == '\'' -> {
                    quoteChar = ch
                }
                ch.isWhitespace() -> {
                    if (current.isNotEmpty()) {
                        tokens.add(current.toString())
                        current.clear()
                    }
                }
                else -> current.append(ch)
            }
            i++
        }
        if (current.isNotEmpty()) {
            tokens.add(current.toString())
        }
        return tokens
    }

    data class ExifToolCommandPlan(
        val rawCommand: String,
        val patch: MetadataEditPatch,
        val parseDateFromFilename: Boolean = false,
        val actions: List<String> = emptyList(),
        val warnings: List<String> = emptyList()
    ) {
        val isValid: Boolean
            get() = patch.hasAnyChange || parseDateFromFilename
    }

    /**
     * Parses an ExifTool-style argument string into an executable [ExifToolCommandPlan].
     */
    fun parseCommand(
        commandLine: String,
        writeMode: MetadataWriteMode = MetadataWriteMode.AUTO
    ): ExifToolCommandPlan {
        val rawTokens = tokenizeArgs(commandLine.trim())
        val tokens = if (rawTokens.firstOrNull()?.equals("exiftool", ignoreCase = true) == true) {
            rawTokens.drop(1)
        } else {
            rawTokens
        }

        val actions = ArrayList<String>()
        val warnings = ArrayList<String>()

        var title: String? = null
        var description: String? = null
        var author: String? = null
        var copyright: String? = null
        var rating: Int? = null
        var clearRating = false
        var label: String? = null
        val keywordsAdd = ArrayList<String>()
        val keywordsRemove = ArrayList<String>()
        var keywordsReplace: List<String>? = null
        var setDateMillis: Long? = null
        var shiftDateMillis: Long? = null
        var timezoneOffset: String? = null
        var setLat: Double? = null
        var setLon: Double? = null
        var setAlt: Double? = null
        var clearGps = false
        var city: String? = null
        var state: String? = null
        var country: String? = null
        var make: String? = null
        var model: String? = null
        var lensMake: String? = null
        var lensModel: String? = null
        var software: String? = null
        var userComment: String? = null
        var cameraOwner: String? = null
        var orientation: Int? = null
        var iso: Int? = null
        var aperture: Double? = null
        var shutterSeconds: Double? = null
        var focalLengthMm: Double? = null
        var focalLength35mm: Int? = null
        var exposureBiasEv: Double? = null
        val rawExifTags = LinkedHashMap<String, String?>()
        val rawXmpProps = LinkedHashMap<String, String?>()
        var stripAll = false
        var stripCamera = false
        var stripDates = false
        var stripNonExif = false
        var preserveCopyright = false
        var preserveOrientation = false
        var syncFileMtime = false
        var syncExifFromMtime = false
        var parseDateFromFilename = false
        var inTagsFromSelf = false

        var idx = 0
        while (idx < tokens.size) {
            val tok = tokens[idx]
            idx++

            if (!tok.startsWith("-")) {
                if (tok == "@" && inTagsFromSelf) continue
                warnings.add("Ignored non-option token: $tok")
                continue
            }

            val body = tok.removePrefix("-")
            val bodyLower = body.lowercase(Locale.ROOT)

            // Handle -TagsFromFile @ -Orientation -Copyright preservation idiom
            if (bodyLower == "tagsfromfile") {
                if (idx < tokens.size && tokens[idx] == "@") {
                    inTagsFromSelf = true
                    idx++
                }
                continue
            }
            if (inTagsFromSelf && !body.contains('=') && !body.contains('<')) {
                when (bodyLower) {
                    "orientation" -> {
                        preserveOrientation = true
                        actions.add("Preserve Orientation")
                    }
                    "copyright" -> {
                        preserveCopyright = true
                        actions.add("Preserve Copyright")
                    }
                    else -> warnings.add("Preservation flag -$body noted")
                }
                continue
            }

            // Copy directives using '<'
            if (body.contains('<')) {
                val dest = body.substringBefore('<').trim().lowercase(Locale.ROOT)
                val src = body.substringAfter('<').trim().lowercase(Locale.ROOT)
                when {
                    src == "filename" && (dest.contains("date") || dest == "alldates") -> {
                        parseDateFromFilename = true
                        actions.add("Set DateTimeOriginal from Filename")
                    }
                    dest.contains("filemodifydate") && src.contains("date") -> {
                        syncFileMtime = true
                        actions.add("Sync FileModifyDate ← EXIF Date")
                    }
                    src.contains("filemodifydate") && dest.contains("date") -> {
                        syncExifFromMtime = true
                        actions.add("Sync EXIF Date ← FileModifyDate")
                    }
                    else -> warnings.add("Unsupported copy expression: -$body")
                }
                continue
            }

            // Determine operator: +=, -=, or =
            val (rawTag, op, value) = when {
                body.contains("+=") -> Triple(body.substringBefore("+="), "+=", body.substringAfter("+="))
                body.contains("-=") -> Triple(body.substringBefore("-="), "-=", body.substringAfter("-="))
                body.contains("=") -> Triple(body.substringBefore("="), "=", body.substringAfter("="))
                else -> {
                    warnings.add("Ignored flag without value: -$body")
                    continue
                }
            }

            val tagTrim = rawTag.trim()
            val tagLower = tagTrim.lowercase(Locale.ROOT)
            val valTrim = value.trim()

            // Group strip directives
            if (op == "=" && valTrim.isEmpty()) {
                when (tagLower) {
                    "all" -> {
                        stripAll = true
                        actions.add("Strip all metadata (-all=)")
                        continue
                    }
                    "gps:all", "gps*", "gps" -> {
                        clearGps = true
                        actions.add("Strip GPS (-gps:all=)")
                        continue
                    }
                    "time:all", "alldates" -> {
                        stripDates = true
                        actions.add("Strip all dates (-Time:all=)")
                        continue
                    }
                    "camera:all", "makernotes", "makernote" -> {
                        stripCamera = true
                        actions.add("Strip camera identifiers (-$tagTrim=)")
                        continue
                    }
                    "xmp:all", "iptc:all", "comment" -> {
                        stripNonExif = true
                        actions.add("Strip XMP/IPTC/Comments (-$tagTrim=)")
                        continue
                    }
                }
            }

            // Date shifts: -AllDates+= / -DateTimeOriginal+= / -=
            if ((op == "+=" || op == "-=") &&
                (tagLower == "alldates" || tagLower.endsWith("datetimeoriginal") || tagLower.endsWith("createdate"))
            ) {
                val shiftParts = StringBuilder(valTrim)
                while (idx < tokens.size && !tokens[idx].startsWith("-")) {
                    if (shiftParts.isNotEmpty()) shiftParts.append(' ')
                    shiftParts.append(tokens[idx])
                    idx++
                }
                val combinedShift = shiftParts.toString().trim()
                val ms = parseShiftExpression(combinedShift)
                if (ms != null) {
                    shiftDateMillis = if (op == "-=") -ms else ms
                    actions.add("Shift dates $op$combinedShift")
                } else {
                    warnings.add("Invalid shift format for -$tagTrim$op$combinedShift (use Y:M:D h:m:s or 2h 30m)")
                }
                continue
            }

            // Keywords += / -=
            val localTag = tagLower.substringAfter(':')
            if (localTag == "subject" || localTag == "keywords") {
                val items = valTrim.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }
                when (op) {
                    "+=" -> {
                        keywordsAdd.addAll(items)
                        actions.add("Add keywords: ${items.joinToString(", ")}")
                    }
                    "-=" -> {
                        keywordsRemove.addAll(items)
                        actions.add("Remove keywords: ${items.joinToString(", ")}")
                    }
                    "=" -> {
                        keywordsReplace = items
                        actions.add(if (items.isEmpty()) "Clear keywords" else "Set keywords: ${items.joinToString(", ")}")
                    }
                }
                continue
            }

            // Standard '=' assignments
            if (op == "=") {
                when (localTag) {
                    "alldates", "datetimeoriginal" -> {
                        if (valTrim.isEmpty()) {
                            stripDates = true
                            actions.add("Clear dates")
                        } else {
                            val combinedDate = if (idx < tokens.size && Regex("^\\d{1,2}:\\d{2}(:\\d{2})?$").matches(tokens[idx])) {
                                val timeTok = tokens[idx]
                                idx++
                                "$valTrim $timeTok"
                            } else {
                                valTrim
                            }
                            val parsed = parseDateInput(combinedDate, timezoneOffset.orEmpty())
                            if (parsed != null) {
                                setDateMillis = parsed
                                actions.add("Set date = $combinedDate")
                            } else {
                                warnings.add("Could not parse date: $combinedDate")
                            }
                        }
                    }
                    "offsettimeoriginal", "offsettime" -> {
                        timezoneOffset = valTrim
                        actions.add("Timezone = $valTrim")
                    }
                    "title", "documentname" -> {
                        title = valTrim
                        actions.add(if (valTrim.isEmpty()) "Clear Title" else "Title = $valTrim")
                    }
                    "description", "caption", "imagedescription" -> {
                        description = valTrim
                        actions.add(if (valTrim.isEmpty()) "Clear Description" else "Description = $valTrim")
                    }
                    "artist", "author", "creator" -> {
                        author = valTrim
                        actions.add(if (valTrim.isEmpty()) "Clear Artist" else "Artist = $valTrim")
                    }
                    "copyright", "rights" -> {
                        copyright = valTrim
                        actions.add(if (valTrim.isEmpty()) "Clear Copyright" else "Copyright = $valTrim")
                    }
                    "rating" -> {
                        if (valTrim.isEmpty()) {
                            clearRating = true
                            actions.add("Clear Rating")
                        } else {
                            rating = valTrim.toIntOrNull()?.coerceIn(0, 5)
                            actions.add("Rating = $rating")
                        }
                    }
                    "label" -> {
                        label = valTrim
                        actions.add(if (valTrim.isEmpty()) "Clear Label" else "Label = $valTrim")
                    }
                    "city" -> {
                        city = valTrim
                        actions.add("City = $valTrim")
                    }
                    "state", "province-state" -> {
                        state = valTrim
                        actions.add("State = $valTrim")
                    }
                    "country", "country-primarylocationname" -> {
                        country = valTrim
                        actions.add("Country = $valTrim")
                    }
                    "gpslatitude" -> {
                        setLat = valTrim.toDoubleOrNull()
                        if (setLat != null) actions.add("GPSLatitude = $setLat")
                        else warnings.add("Invalid GPSLatitude: $valTrim")
                    }
                    "gpslongitude" -> {
                        setLon = valTrim.toDoubleOrNull()
                        if (setLon != null) actions.add("GPSLongitude = $setLon")
                        else warnings.add("Invalid GPSLongitude: $valTrim")
                    }
                    "gpsaltitude" -> {
                        setAlt = valTrim.toDoubleOrNull()
                        if (setAlt != null) actions.add("GPSAltitude = ${setAlt}m")
                    }
                    "make" -> {
                        make = valTrim
                        actions.add("Make = $valTrim")
                    }
                    "model" -> {
                        model = valTrim
                        actions.add("Model = $valTrim")
                    }
                    "lensmake" -> {
                        lensMake = valTrim
                        actions.add("LensMake = $valTrim")
                    }
                    "lens", "lensmodel" -> {
                        lensModel = valTrim
                        actions.add("LensModel = $valTrim")
                    }
                    "software" -> {
                        software = valTrim
                        actions.add("Software = $valTrim")
                    }
                    "usercomment" -> {
                        userComment = valTrim
                        actions.add("UserComment = $valTrim")
                    }
                    "cameraownername", "owner" -> {
                        cameraOwner = valTrim
                        actions.add("CameraOwnerName = $valTrim")
                    }
                    "orientation" -> {
                        orientation = valTrim.toIntOrNull()?.coerceIn(1, 8)
                        if (orientation != null) actions.add("Orientation = $orientation")
                        else warnings.add("Orientation must be 1..8")
                    }
                    "iso", "isospeedratings", "photographicsensitivity" -> {
                        iso = valTrim.toIntOrNull()
                        if (iso != null) actions.add("ISO = $iso")
                        else warnings.add("Invalid ISO: $valTrim")
                    }
                    "fnumber", "aperture" -> {
                        aperture = valTrim.toDoubleOrNull()
                        if (aperture != null) actions.add("FNumber = f/$aperture")
                        else warnings.add("Invalid FNumber: $valTrim")
                    }
                    "exposuretime", "shutterspeed" -> {
                        shutterSeconds = parseFractionOrDouble(valTrim)
                        if (shutterSeconds != null) actions.add("ExposureTime = $valTrim")
                        else warnings.add("Invalid ExposureTime: $valTrim")
                    }
                    "focallength" -> {
                        focalLengthMm = parseFractionOrDouble(valTrim.removeSuffix("mm").trim())
                        if (focalLengthMm != null) actions.add("FocalLength = ${focalLengthMm}mm")
                        else warnings.add("Invalid FocalLength: $valTrim")
                    }
                    "focallengthin35mmfilm", "focallengthin35mmformat" -> {
                        focalLength35mm = valTrim.removeSuffix("mm").trim().toIntOrNull()
                        if (focalLength35mm != null) actions.add("FocalLength35mm = ${focalLength35mm}mm")
                    }
                    "exposurebiasvalue", "exposurecompensation" -> {
                        exposureBiasEv = valTrim.toDoubleOrNull()
                        if (exposureBiasEv != null) actions.add("ExposureBias = ${exposureBiasEv} EV")
                    }
                    else -> {
                        if (tagLower.startsWith("xmp:") || tagLower.startsWith("dc:") ||
                            tagLower.startsWith("photoshop:") || tagLower.startsWith("aux:") ||
                            tagLower.startsWith("emre:")
                        ) {
                            rawXmpProps[tagTrim] = valTrim.ifEmpty { null }
                            actions.add(if (valTrim.isEmpty()) "Delete $tagTrim" else "$tagTrim = $valTrim")
                        } else {
                            val canonical = resolveCanonicalExifKey(tagTrim)
                            rawExifTags[canonical] = valTrim.ifEmpty { null }
                            actions.add(if (valTrim.isEmpty()) "Delete $canonical" else "$canonical = $valTrim")
                        }
                    }
                }
            }
        }

        val patch = MetadataEditPatch(
            title = title,
            description = description,
            author = author,
            copyright = copyright,
            rating = rating,
            clearRating = clearRating,
            label = label,
            keywordsAdd = keywordsAdd,
            keywordsRemove = keywordsRemove,
            keywordsReplace = keywordsReplace,
            setCaptureDateMillis = setDateMillis,
            shiftCaptureDateMillis = shiftDateMillis,
            setTimezoneOffset = timezoneOffset,
            setLatitude = setLat,
            setLongitude = setLon,
            setAltitudeMeters = setAlt,
            clearGps = clearGps,
            city = city,
            state = state,
            country = country,
            make = make,
            model = model,
            lensMake = lensMake,
            lensModel = lensModel,
            software = software,
            userComment = userComment,
            cameraOwner = cameraOwner,
            orientation = orientation,
            iso = iso,
            aperture = aperture,
            shutterSeconds = shutterSeconds,
            focalLengthMm = focalLengthMm,
            focalLength35mm = focalLength35mm,
            exposureBiasEv = exposureBiasEv,
            rawExifTags = rawExifTags,
            rawXmpProperties = rawXmpProps,
            stripAllMetadata = stripAll,
            stripCameraIdentifiers = stripCamera,
            stripDates = stripDates,
            stripNonExifSegments = stripNonExif,
            preserveCopyrightOnStrip = if (stripAll) preserveCopyright else true,
            preserveOrientationOnStrip = if (stripAll) preserveOrientation else true,
            syncFileMtimeToExif = syncFileMtime,
            syncExifFromFileMtime = syncExifFromMtime,
            writeMode = writeMode
        )

        return ExifToolCommandPlan(
            rawCommand = commandLine,
            patch = patch,
            parseDateFromFilename = parseDateFromFilename,
            actions = actions,
            warnings = warnings
        )
    }

    private fun parseFractionOrDouble(raw: String): Double? {
        val clean = raw.trim()
        if (clean.contains('/')) {
            val parts = clean.split('/')
            if (parts.size == 2) {
                val n = parts[0].trim().toDoubleOrNull() ?: return null
                val d = parts[1].trim().toDoubleOrNull()?.takeIf { it != 0.0 } ?: return null
                return n / d
            }
        }
        return clean.toDoubleOrNull()
    }

    /**
     * Executes an [ExifToolCommandPlan] across [items] as a single undoable batch.
     */
    data class CliExecutionOutcome(
        val usedRealExifTool: Boolean,
        val bulkResult: BulkMetadataEditor.BulkEditResult,
        val stdout: String = "",
        val stderr: String = ""
    )

    suspend fun executeCliCommand(
        context: Context,
        items: List<MediaItem>,
        rawCommand: String,
        writeMode: MetadataWriteMode = MetadataWriteMode.AUTO,
        onProgress: ((Int, Int) -> Unit)? = null
    ): CliExecutionOutcome = withContext(Dispatchers.IO) {
        val tokens = tokenizeArgs(rawCommand.trim()).let {
            if (it.firstOrNull()?.equals("exiftool", ignoreCase = true) == true) it.drop(1) else it
        }
        if (RealExifToolBridge.isAvailable(context) && writeMode != MetadataWriteMode.SIDECAR_ONLY && tokens.isNotEmpty()) {
            val batchId = MetadataUndoStore.getInstance(context).newBatchId()
            val res = RealExifToolBridge.executeCliOnItems(context, items, tokens, onProgress = onProgress)
            val bulk = BulkMetadataEditor.BulkEditResult(
                batchId = batchId,
                totalItems = items.size,
                succeeded = if (res.isSuccess) items.size else 0,
                failed = if (res.isSuccess) 0 else items.size,
                c2paSkipped = 0,
                summary = "ExifTool: ${tokens.take(3).joinToString(" ")}"
            )
            return@withContext CliExecutionOutcome(
                usedRealExifTool = true,
                bulkResult = bulk,
                stdout = res.stdout.trim(),
                stderr = res.stderr.trim()
            )
        }
        val plan = parseCommand(rawCommand, writeMode)
        val bulk = executeCommandPlan(context, items, plan, onProgress)
        CliExecutionOutcome(
            usedRealExifTool = false,
            bulkResult = bulk,
            stdout = plan.actions.joinToString("\n"),
            stderr = plan.warnings.joinToString("\n")
        )
    }

    suspend fun executeCommandPlan(
        context: Context,
        items: List<MediaItem>,
        plan: ExifToolCommandPlan,
        onProgress: ((Int, Int) -> Unit)? = null
    ): BulkMetadataEditor.BulkEditResult = withContext(Dispatchers.IO) {
        if (!plan.parseDateFromFilename) {
            return@withContext BulkMetadataEditor.applyBulkPatch(context, items, plan.patch, onProgress)
        }
        val batchId = MetadataUndoStore.getInstance(context).newBatchId()
        val summary = "ExifTool: ${plan.actions.take(2).joinToString(", ")} (${items.size} items)"
        var ok = 0
        var fail = 0
        var c2pa = 0
        val needsPerm = ArrayList<String>()

        items.forEachIndexed { idx, item ->
            val parsedDate = parseDateFromFilename(item.name)
            val itemPatch = if (parsedDate != null) {
                plan.patch.copy(setCaptureDateMillis = parsedDate)
            } else {
                plan.patch
            }
            if (itemPatch.hasAnyChange) {
                when (val out = MetadataWriteEngine.applyEdit(context, item, itemPatch, batchId, summary, recordUndo = true)) {
                    is MetadataWriteOutcome.Success -> ok++
                    is MetadataWriteOutcome.NeedsC2paConfirmation -> c2pa++
                    is MetadataWriteOutcome.NeedsScopedStoragePermission -> needsPerm.addAll(out.mediaUris)
                    is MetadataWriteOutcome.Failure -> fail++
                }
            }
            onProgress?.invoke(idx + 1, items.size)
        }

        if (ok > 0) MetadataSyncEvents.notifyBatchMutated(items.map { it.uri })
        BulkMetadataEditor.BulkEditResult(batchId, items.size, ok, fail, c2pa, needsPerm, summary)
    }

    enum class IncrementalSortOrder(val label: String) {
        NAME_ASC("Name A→Z"),
        NAME_DESC("Name Z→A"),
        CURRENT_DATE("Current Date")
    }

    /**
     * Applies sequential incremental timestamps (`startMillis + index * stepSeconds * 1000`)
     * to [items] in one undoable batch — ideal for undated photo archives.
     */
    suspend fun applyIncrementalTimestamps(
        context: Context,
        items: List<MediaItem>,
        startMillis: Long,
        stepSeconds: Long,
        timezoneOffset: String = "",
        sortOrder: IncrementalSortOrder = IncrementalSortOrder.NAME_ASC,
        writeMode: MetadataWriteMode = MetadataWriteMode.AUTO,
        onProgress: ((Int, Int) -> Unit)? = null
    ): BulkMetadataEditor.BulkEditResult = withContext(Dispatchers.IO) {
        val sorted = when (sortOrder) {
            IncrementalSortOrder.NAME_ASC -> items.sortedBy { it.name.lowercase(Locale.ROOT) }
            IncrementalSortOrder.NAME_DESC -> items.sortedByDescending { it.name.lowercase(Locale.ROOT) }
            IncrementalSortOrder.CURRENT_DATE -> items.sortedBy { it.dateTakenMillis }
        }
        val batchId = MetadataUndoStore.getInstance(context).newBatchId()
        val summary = "Incremental dates (+${stepSeconds}s, ${sorted.size} items)"
        var ok = 0
        var fail = 0
        var c2pa = 0
        val needsPerm = ArrayList<String>()

        sorted.forEachIndexed { idx, item ->
            val targetMillis = startMillis + idx * stepSeconds * 1000L
            val patch = MetadataEditPatch(
                setCaptureDateMillis = targetMillis,
                setTimezoneOffset = timezoneOffset.trim().takeIf { it.isNotEmpty() },
                writeMode = writeMode
            )
            when (val out = MetadataWriteEngine.applyEdit(context, item, patch, batchId, summary, recordUndo = true)) {
                is MetadataWriteOutcome.Success -> ok++
                is MetadataWriteOutcome.NeedsC2paConfirmation -> c2pa++
                is MetadataWriteOutcome.NeedsScopedStoragePermission -> needsPerm.addAll(out.mediaUris)
                is MetadataWriteOutcome.Failure -> fail++
            }
            onProgress?.invoke(idx + 1, sorted.size)
        }

        if (ok > 0) MetadataSyncEvents.notifyBatchMutated(sorted.map { it.uri })
        BulkMetadataEditor.BulkEditResult(batchId, sorted.size, ok, fail, c2pa, needsPerm, summary)
    }

    // ──────────────────────────────────────────────────────────────────────────
    // GPX Track Parser & Geotagging (-geotag track.gpx)
    // ──────────────────────────────────────────────────────────────────────────

    data class GpxTrackPoint(
        val latitude: Double,
        val longitude: Double,
        val elevationMeters: Double? = null,
        val timeMillis: Long
    )

    data class GpxMatchPreview(
        val item: MediaItem,
        val matchedPoint: GpxTrackPoint?,
        val deltaSeconds: Long?
    )

    fun parseGpxTrack(gpxXml: String): List<GpxTrackPoint> {
        if (gpxXml.isBlank()) return emptyList()
        val points = ArrayList<GpxTrackPoint>()
        runCatching {
            val factory = XmlPullParserFactory.newInstance().apply { isNamespaceAware = false }
            val parser = factory.newPullParser()
            parser.setInput(StringReader(gpxXml))

            var inPoint = false
            var lat: Double? = null
            var lon: Double? = null
            var ele: Double? = null
            var timeMs: Long? = null
            var activeTag = ""

            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                when (event) {
                    XmlPullParser.START_TAG -> {
                        val name = parser.name.orEmpty().lowercase(Locale.ROOT).substringAfter(':')
                        activeTag = name
                        if (name == "trkpt" || name == "wpt" || name == "rtept") {
                            inPoint = true
                            lat = parser.getAttributeValue(null, "lat")?.toDoubleOrNull()
                            lon = parser.getAttributeValue(null, "lon")?.toDoubleOrNull()
                            ele = null
                            timeMs = null
                        }
                    }
                    XmlPullParser.TEXT -> {
                        if (inPoint) {
                            val text = parser.text?.trim().orEmpty()
                            if (text.isNotEmpty()) {
                                when (activeTag) {
                                    "ele" -> ele = text.toDoubleOrNull()
                                    "time" -> timeMs = parseIsoTimestamp(text)
                                }
                            }
                        }
                    }
                    XmlPullParser.END_TAG -> {
                        val name = parser.name.orEmpty().lowercase(Locale.ROOT).substringAfter(':')
                        if (name == "trkpt" || name == "wpt" || name == "rtept") {
                            val la = lat
                            val lo = lon
                            val ts = timeMs
                            if (la != null && lo != null && ts != null && la.isFinite() && lo.isFinite()) {
                                points.add(GpxTrackPoint(la, lo, ele, ts))
                            }
                            inPoint = false
                        }
                        activeTag = ""
                    }
                }
                event = parser.next()
            }
        }
        return points.sortedBy { it.timeMillis }
    }

    private fun parseIsoTimestamp(iso: String): Long? {
        return runCatching { Instant.parse(iso).toEpochMilli() }.getOrNull()
            ?: runCatching {
                DateTimeFormatter.ISO_OFFSET_DATE_TIME.parse(iso, Instant::from).toEpochMilli()
            }.getOrNull()
    }

    /**
     * Interpolates a [GpxTrackPoint] for [photoTimeMillis] along a sorted [track] within [maxGapSeconds].
     */
    fun matchTimestampToGpx(
        photoTimeMillis: Long,
        track: List<GpxTrackPoint>,
        maxGapSeconds: Long = 3600L,
        clockOffsetSeconds: Long = 0L
    ): Pair<GpxTrackPoint, Long>? {
        if (track.isEmpty() || photoTimeMillis <= 0L) return null
        val targetMs = photoTimeMillis + clockOffsetSeconds * 1000L
        val maxGapMs = maxGapSeconds.coerceAtLeast(1L) * 1000L

        var idx = track.binarySearchBy(targetMs) { it.timeMillis }
        if (idx >= 0) {
            return track[idx] to 0L
        }
        val insertPos = -(idx + 1)
        val before = track.getOrNull(insertPos - 1)
        val after = track.getOrNull(insertPos)

        if (before != null && after != null) {
            val span = after.timeMillis - before.timeMillis
            val distBefore = abs(targetMs - before.timeMillis)
            val distAfter = abs(after.timeMillis - targetMs)
            val nearestDist = minOf(distBefore, distAfter)
            if (nearestDist > maxGapMs) return null
            if (span <= 0L) return before to (nearestDist / 1000L)
            val t = (targetMs - before.timeMillis).toDouble() / span.toDouble()
            val interpLat = before.latitude + (after.latitude - before.latitude) * t
            val interpLon = before.longitude + (after.longitude - before.longitude) * t
            val interpEle = if (before.elevationMeters != null && after.elevationMeters != null) {
                before.elevationMeters + (after.elevationMeters - before.elevationMeters) * t
            } else {
                before.elevationMeters ?: after.elevationMeters
            }
            return GpxTrackPoint(interpLat, interpLon, interpEle, targetMs) to (nearestDist / 1000L)
        }

        val nearest = before ?: after ?: return null
        val dist = abs(targetMs - nearest.timeMillis)
        return if (dist <= maxGapMs) nearest to (dist / 1000L) else null
    }

    suspend fun applyGpxGeotag(
        context: Context,
        items: List<MediaItem>,
        track: List<GpxTrackPoint>,
        maxGapSeconds: Long = 3600L,
        clockOffsetSeconds: Long = 0L,
        writeMode: MetadataWriteMode = MetadataWriteMode.AUTO,
        onProgress: ((Int, Int) -> Unit)? = null
    ): BulkMetadataEditor.BulkEditResult = withContext(Dispatchers.IO) {
        val batchId = MetadataUndoStore.getInstance(context).newBatchId()
        val summary = "GPX Geotag (${items.size} items)"
        var ok = 0
        var fail = 0
        var c2pa = 0
        val needsPerm = ArrayList<String>()

        items.forEachIndexed { idx, item ->
            val fastTs = item.mediaStoreDateTakenMillis?.takeIf { it >= 946_684_800_000L }
                ?: item.dateTakenMillis.takeIf { it >= 946_684_800_000L }
            val ts = fastTs
                ?: UnifiedMetadataExtractor.extract(context, item, includeAllTags = false).captureDateMillis
                ?: 0L
            val match = matchTimestampToGpx(ts, track, maxGapSeconds, clockOffsetSeconds)
            if (match != null) {
                val pt = match.first
                val patch = MetadataEditPatch(
                    setLatitude = pt.latitude,
                    setLongitude = pt.longitude,
                    setAltitudeMeters = pt.elevationMeters,
                    writeMode = writeMode
                )
                when (val out = MetadataWriteEngine.applyEdit(context, item, patch, batchId, summary, recordUndo = true)) {
                    is MetadataWriteOutcome.Success -> ok++
                    is MetadataWriteOutcome.NeedsC2paConfirmation -> c2pa++
                    is MetadataWriteOutcome.NeedsScopedStoragePermission -> needsPerm.addAll(out.mediaUris)
                    is MetadataWriteOutcome.Failure -> fail++
                }
            }
            onProgress?.invoke(idx + 1, items.size)
        }

        if (ok > 0) MetadataSyncEvents.notifyBatchMutated(items.map { it.uri })
        BulkMetadataEditor.BulkEditResult(batchId, items.size, ok, fail, c2pa, needsPerm, summary)
    }

    // ──────────────────────────────────────────────────────────────────────────
    // Selective Metadata Clone (-TagsFromFile SRC)
    // ──────────────────────────────────────────────────────────────────────────

    fun buildCloneMetadataPatch(
        context: Context,
        sourceItem: MediaItem,
        copyCameraAndExposure: Boolean = true,
        copyDateAndTime: Boolean = false,
        copyGpsAndLocation: Boolean = true,
        copyEditorial: Boolean = true,
        copyKeywordsAndRating: Boolean = true,
        copySoftwareAndOrientation: Boolean = false,
        writeMode: MetadataWriteMode = MetadataWriteMode.AUTO
    ): MetadataEditPatch {
        val src = UnifiedMetadataExtractor.extract(context, sourceItem, includeAllTags = false)
        return MetadataEditPatch(
            title = if (copyEditorial && src.title.isNotBlank()) src.title else null,
            description = if (copyEditorial && src.description.isNotBlank()) src.description else null,
            author = if (copyEditorial && src.author.isNotBlank()) src.author else null,
            copyright = if (copyEditorial && src.copyright.isNotBlank()) src.copyright else null,
            keywordsAdd = if (copyKeywordsAndRating) src.keywords else emptyList(),
            rating = if (copyKeywordsAndRating) src.rating else null,
            label = if (copyKeywordsAndRating && src.label.isNotBlank()) src.label else null,
            setCaptureDateMillis = if (copyDateAndTime) src.captureDateMillis else null,
            setTimezoneOffset = if (copyDateAndTime && src.offsetTimeOriginal.isNotBlank()) src.offsetTimeOriginal else null,
            setLatitude = if (copyGpsAndLocation) src.latitude else null,
            setLongitude = if (copyGpsAndLocation) src.longitude else null,
            setAltitudeMeters = if (copyGpsAndLocation) src.altitudeMeters else null,
            city = if (copyGpsAndLocation && src.city.isNotBlank()) src.city else null,
            state = if (copyGpsAndLocation && src.state.isNotBlank()) src.state else null,
            country = if (copyGpsAndLocation && src.country.isNotBlank()) src.country else null,
            make = if (copyCameraAndExposure && src.make.isNotBlank()) src.make else null,
            model = if (copyCameraAndExposure && src.model.isNotBlank()) src.model else null,
            lensModel = if (copyCameraAndExposure && src.lens.isNotBlank()) src.lens else null,
            iso = if (copyCameraAndExposure) src.iso else null,
            aperture = if (copyCameraAndExposure) src.aperture else null,
            shutterSeconds = if (copyCameraAndExposure) src.shutterSeconds else null,
            focalLengthMm = if (copyCameraAndExposure) src.focalLengthMm else null,
            focalLength35mm = if (copyCameraAndExposure) src.focalLength35mm else null,
            exposureBiasEv = if (copyCameraAndExposure) src.exposureBiasEv else null,
            software = if (copySoftwareAndOrientation && src.software.isNotBlank()) src.software else null,
            orientation = if (copySoftwareAndOrientation) src.orientation else null,
            writeMode = writeMode
        )
    }

    // ──────────────────────────────────────────────────────────────────────────
    // ExifTool JSON (-j -G1) & CSV (-csv) Export
    // ──────────────────────────────────────────────────────────────────────────

    fun exportMetadataToJson(
        records: List<Pair<MediaItem, UnifiedMediaMetadata>>,
        includeGroupNames: Boolean = true
    ): String {
        val root = JSONArray()
        for ((item, meta) in records) {
            val obj = JSONObject()
            val sourcePath = if (item.relativePath.isNotBlank()) {
                "${item.relativePath.trimEnd('/')}/${item.name}"
            } else {
                item.name
            }
            obj.put("SourceFile", sourcePath)
            obj.put("File:FileName", item.name)
            obj.put("File:FileSize", item.sizeBytes)
            if (meta.allTags.isNotEmpty()) {
                for (tag in meta.allTags) {
                    val key = if (includeGroupNames) "${tag.namespace.name}:${tag.key}" else tag.key
                    obj.put(key, tag.rawValue)
                }
            } else {
                if (meta.make.isNotBlank()) obj.put(if (includeGroupNames) "EXIF:Make" else "Make", meta.make)
                if (meta.model.isNotBlank()) obj.put(if (includeGroupNames) "EXIF:Model" else "Model", meta.model)
                if (meta.lens.isNotBlank()) obj.put(if (includeGroupNames) "EXIF:LensModel" else "LensModel", meta.lens)
                meta.captureDateMillis?.let {
                    obj.put(if (includeGroupNames) "EXIF:DateTimeOriginal" else "DateTimeOriginal", formatExifDate(it, meta.offsetTimeOriginal))
                }
                meta.latitude?.let { obj.put(if (includeGroupNames) "GPS:GPSLatitude" else "GPSLatitude", it) }
                meta.longitude?.let { obj.put(if (includeGroupNames) "GPS:GPSLongitude" else "GPSLongitude", it) }
                if (meta.author.isNotBlank()) obj.put(if (includeGroupNames) "EXIF:Artist" else "Artist", meta.author)
                if (meta.copyright.isNotBlank()) obj.put(if (includeGroupNames) "EXIF:Copyright" else "Copyright", meta.copyright)
                if (meta.title.isNotBlank()) obj.put(if (includeGroupNames) "XMP:Title" else "Title", meta.title)
                if (meta.description.isNotBlank()) obj.put(if (includeGroupNames) "XMP:Description" else "Description", meta.description)
                if (meta.keywords.isNotEmpty()) obj.put(if (includeGroupNames) "XMP:Subject" else "Subject", JSONArray(meta.keywords))
                meta.rating?.let { obj.put(if (includeGroupNames) "XMP:Rating" else "Rating", it) }
            }
            root.put(obj)
        }
        return root.toString(2)
    }

    fun exportMetadataToCsv(records: List<Pair<MediaItem, UnifiedMediaMetadata>>): String {
        val headers = listOf(
            "SourceFile", "FileName", "FileSizeBytes", "Make", "Model", "LensModel",
            "ISO", "FNumber", "ExposureTime", "FocalLength", "DateTimeOriginal", "OffsetTimeOriginal",
            "GPSLatitude", "GPSLongitude", "GPSAltitude", "City", "State", "Country",
            "Title", "Description", "Artist", "Copyright", "Rating", "Label", "Keywords",
            "Software", "HasSidecarXmp", "HasC2PA"
        )
        val sb = StringBuilder(records.size * 180)
        sb.append(headers.joinToString(",")).append('\n')
        for ((item, m) in records) {
            val sourcePath = if (item.relativePath.isNotBlank()) {
                "${item.relativePath.trimEnd('/')}/${item.name}"
            } else {
                item.name
            }
            val row = listOf(
                sourcePath,
                item.name,
                item.sizeBytes.toString(),
                m.make,
                m.model,
                m.lens,
                m.iso?.toString().orEmpty(),
                m.aperture?.let { String.format(Locale.US, "%.2f", it) }.orEmpty(),
                m.shutterSeconds?.let { String.format(Locale.US, "%.6f", it) }.orEmpty(),
                m.focalLengthMm?.let { String.format(Locale.US, "%.1f", it) }.orEmpty(),
                m.captureDateMillis?.let { formatExifDate(it, m.offsetTimeOriginal) }.orEmpty(),
                m.offsetTimeOriginal,
                m.latitude?.let { String.format(Locale.US, "%.6f", it) }.orEmpty(),
                m.longitude?.let { String.format(Locale.US, "%.6f", it) }.orEmpty(),
                m.altitudeMeters?.let { String.format(Locale.US, "%.1f", it) }.orEmpty(),
                m.city,
                m.state,
                m.country,
                m.title,
                m.description,
                m.author,
                m.copyright,
                m.rating?.toString().orEmpty(),
                m.label,
                m.keywords.joinToString("; "),
                m.software,
                m.hasSidecarXmp.toString(),
                m.c2pa.present.toString()
            )
            sb.append(row.joinToString(",") { escapeCsvCell(it) }).append('\n')
        }
        return sb.toString()
    }

    private fun escapeCsvCell(value: String): String {
        val needsQuotes = value.any { it == ',' || it == '"' || it == '\n' || it == '\r' }
        return if (needsQuotes) "\"${value.replace("\"", "\"\"")}\"" else value
    }

    data class ExportedFileResult(
        val file: File,
        val shareUri: Uri?
    )

    suspend fun exportSelectedMetadata(
        context: Context,
        items: List<MediaItem>,
        asCsv: Boolean,
        includeGroupNames: Boolean = true
    ): Result<ExportedFileResult> = withContext(Dispatchers.IO) {
        runCatching {
            val realCliContent = if (RealExifToolBridge.isAvailable(context)) {
                val flags = if (asCsv) listOf("-csv") else if (includeGroupNames) listOf("-j", "-G1", "-a", "-u", "-s") else listOf("-j", "-a", "-u", "-s")
                val res = RealExifToolBridge.executeCliOnItems(context, items, flags, addOverwriteOriginal = false)
                if (res.isSuccess && res.stdout.isNotBlank()) res.stdout else null
            } else null

            val content = realCliContent ?: run {
                val extracted = items.map { item ->
                    item to UnifiedMetadataExtractor.extract(context, item, includeAllTags = !asCsv)
                }
                if (asCsv) exportMetadataToCsv(extracted) else exportMetadataToJson(extracted, includeGroupNames)
            }
            val ext = if (asCsv) "csv" else "json"
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val fileName = "emre_exiftool_${stamp}.$ext"

            val dir = runCatching {
                val docs = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
                val target = File(docs, "EmreGallery/metadata_exports")
                if (target.exists() || target.mkdirs()) target else null
            }.getOrNull() ?: File(context.cacheDir, "metadata_exports").apply { mkdirs() }

            val outFile = File(dir, fileName)
            outFile.writeText(content, Charsets.UTF_8)

            // Also copy into cacheDir for FileProvider sharing if saved in public Documents
            val shareFile = if (outFile.absolutePath.startsWith(context.cacheDir.absolutePath)) {
                outFile
            } else {
                val cacheCopyDir = File(context.cacheDir, "metadata_exports").apply { mkdirs() }
                File(cacheCopyDir, fileName).apply { writeText(content, Charsets.UTF_8) }
            }
            val shareUri = runCatching {
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", shareFile)
            }.getOrNull()

            ExportedFileResult(outFile, shareUri)
        }
    }

    // ──────────────────────────────────────────────────────────────────────────
    // Two-way .xmp Sidecar Batch Sync
    // ──────────────────────────────────────────────────────────────────────────

    suspend fun batchExportSidecars(
        context: Context,
        items: List<MediaItem>,
        includeAiTags: Boolean = true,
        includeUserNote: Boolean = true,
        includeFaceRegions: Boolean = true,
        onProgress: ((Int, Int) -> Unit)? = null
    ): Pair<Int, Int> = withContext(Dispatchers.IO) {
        var ok = 0
        var fail = 0
        items.forEachIndexed { idx, item ->
            val res = SidecarSyncManager.exportEmreIntelligenceToSidecar(
                context, item, includeAiTags, includeUserNote, includeFaceRegions
            )
            if (res.isSuccess) ok++ else fail++
            onProgress?.invoke(idx + 1, items.size)
        }
        ok to fail
    }

    /**
     * Bakes existing `.xmp` sidecar metadata (Title, Description, Author, Copyright, Date, GPS)
     * back into embedded EXIF inside each supported media file.
     */
    suspend fun batchImportSidecarsToEmbedded(
        context: Context,
        items: List<MediaItem>,
        onProgress: ((Int, Int) -> Unit)? = null
    ): BulkMetadataEditor.BulkEditResult = withContext(Dispatchers.IO) {
        val batchId = MetadataUndoStore.getInstance(context).newBatchId()
        val summary = "Import .xmp → Embedded (${items.size} items)"
        var ok = 0
        var fail = 0
        var c2pa = 0
        val needsPerm = ArrayList<String>()

        items.forEachIndexed { idx, item ->
            val sidecar = SidecarSyncManager.readSidecarXmp(context, item)?.second
            if (sidecar != null && sidecar.present) {
                val parsedDate = listOf(sidecar.dateCreatedIso, sidecar.createDateIso)
                    .firstOrNull { it.isNotBlank() }
                    ?.let { parseIsoTimestamp(it) ?: parseDateInput(it) }
                val lat = sidecar.rawProperties.entries
                    .firstOrNull { it.key.equals("exif:GPSLatitude", ignoreCase = true) }
                    ?.value?.let { UnifiedMetadataExtractor.parseXmpDms(it) }
                val lon = sidecar.rawProperties.entries
                    .firstOrNull { it.key.equals("exif:GPSLongitude", ignoreCase = true) }
                    ?.value?.let { UnifiedMetadataExtractor.parseXmpDms(it) }

                val patch = MetadataEditPatch(
                    title = sidecar.title.takeIf { it.isNotBlank() },
                    description = sidecar.description.takeIf { it.isNotBlank() },
                    author = sidecar.creator.takeIf { it.isNotBlank() },
                    copyright = sidecar.copyright.takeIf { it.isNotBlank() },
                    setCaptureDateMillis = parsedDate,
                    setLatitude = lat,
                    setLongitude = lon,
                    writeMode = MetadataWriteMode.EMBEDDED_ONLY
                )
                if (patch.hasAnyChange) {
                    when (val out = MetadataWriteEngine.applyEdit(context, item, patch, batchId, summary, recordUndo = true, skipSidecarWrite = true)) {
                        is MetadataWriteOutcome.Success -> ok++
                        is MetadataWriteOutcome.NeedsC2paConfirmation -> c2pa++
                        is MetadataWriteOutcome.NeedsScopedStoragePermission -> needsPerm.addAll(out.mediaUris)
                        is MetadataWriteOutcome.Failure -> fail++
                    }
                }
            }
            onProgress?.invoke(idx + 1, items.size)
        }

        if (ok > 0) MetadataSyncEvents.notifyBatchMutated(items.map { it.uri })
        BulkMetadataEditor.BulkEditResult(batchId, items.size, ok, fail, c2pa, needsPerm, summary)
    }
}
