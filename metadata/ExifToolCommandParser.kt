package com.amresalehin.emregallery.studio.metadata

import java.util.Date
import java.util.Locale

/**
 * Parses ExifTool-style CLI command strings into executable [ExifToolEngine.ExifToolCommandPlan]s.
 */
internal object ExifToolCommandParser {

    /**
     * Parses an ExifTool-style argument string into an executable [ExifToolCommandPlan].
     */
    fun parseCommand(
        commandLine: String,
        writeMode: MetadataWriteMode = MetadataWriteMode.AUTO
    ): ExifToolEngine.ExifToolCommandPlan {
        val rawTokens = ExifToolDateAndArgParser.tokenizeArgs(commandLine.trim())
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
                val ms = ExifToolDateAndArgParser.parseShiftExpression(combinedShift)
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
                            val parsed = ExifToolDateAndArgParser.parseDateInput(combinedDate, timezoneOffset.orEmpty())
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
                            val canonical = ExifToolTagCatalog.resolveCanonicalExifKey(tagTrim)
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

        return ExifToolEngine.ExifToolCommandPlan(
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
}
