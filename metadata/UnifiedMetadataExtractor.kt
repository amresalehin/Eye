package com.amresalehin.emregallery.studio.metadata

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import com.amresalehin.emregallery.core.catalog.MediaCaptureDateResolver
import com.amresalehin.emregallery.core.catalog.MediaItem
import com.drew.imaging.ImageMetadataReader
import com.drew.metadata.exif.ExifIFD0Directory
import com.drew.metadata.exif.ExifSubIFDDirectory
import com.drew.metadata.exif.GpsDirectory
import com.drew.metadata.iptc.IptcDirectory
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs

/**
 * Single-pass unified metadata extractor combining:
 * 1. Drew Noakes `metadata-extractor` (EXIF, MakerNotes, IPTC IIM, ICC, container directories)
 * 2. AndroidX `ExifInterface` (reliable EXIF/GPS/Orientation/XMP bytes on Android)
 * 3. `XmpCodec` (full RDF/XML XMP + MWG face regions + GCamera/Ultra HDR flags)
 * 4. `IptcIimParser` (pure-Kotlin APP13 8BIM fallback)
 * 5. `C2paInspector` (JUMBF/CBOR Content Credentials)
 * 6. `AdvancedVideoMetadataExtractor` (MediaExtractor + MediaMetadataRetriever + ISO-BMFF)
 * 7. Companion `.xmp` sidecars & Google Takeout `.json` sidecars
 *
 * Tracks explicit [MetadataSource] provenance and records [MetadataConflict]s whenever
 * authoritative sources disagree.
 */
object UnifiedMetadataExtractor {

    private const val MAX_HEADER_BYTES = 2 * 1024 * 1024
    private val RAW_EXTENSIONS = setOf("dng", "cr2", "cr3", "nef", "nrw", "arw", "orf", "rw2", "pef", "srw", "raf")

    fun extract(
        context: Context,
        item: MediaItem,
        includeAllTags: Boolean = true
    ): UnifiedMediaMetadata {
        val uri = Uri.parse(item.uri)
        val tags = if (includeAllTags) ArrayList<MetadataTagEntry>(64) else null
        val conflicts = ArrayList<MetadataConflict>()

        // Read bounded header bytes once so ExifInterface, metadata-extractor, XMP, IPTC, C2PA share memory
        val readUri = resolveOriginalUri(uri)
        val headerBytes = readHeaderBytes(context, readUri, uri)

        var make = ""
        var model = ""
        var lens = ""
        var software = ""
        var iso: Int? = null
        var aperture: Double? = null
        var shutterSeconds: Double? = null
        var focalLengthMm: Double? = null
        var focalLength35mm: Int? = null
        var exposureBiasEv: Double? = null
        var meteringMode = ""
        var exposureProgram = ""
        var flashFired: Boolean? = null
        var whiteBalance: Int? = null
        var colorSpace = ""
        var orientation = 1
        var hasExif = false
        var hasMakerNotes = false
        var offsetTimeOriginal = ""

        var exifDateMillis: Long? = null
        var exifLat: Double? = null
        var exifLon: Double? = null
        var exifAlt: Double? = null
        var exifDirection: Double? = null
        var exifTitle = ""
        var exifDescription = ""
        var exifAuthor = ""
        var exifCopyright = ""
        var embeddedXmpBytes: ByteArray? = null

        // 1. AndroidX ExifInterface (images)
        if (!item.isVideo && headerBytes.isNotEmpty()) {
            runCatching {
                val exif = ExifInterface(ByteArrayInputStream(headerBytes))
                make = exif.getAttribute(ExifInterface.TAG_MAKE)?.trim().orEmpty()
                model = exif.getAttribute(ExifInterface.TAG_MODEL)?.trim().orEmpty()
                lens = exif.getAttribute(ExifInterface.TAG_LENS_MODEL)?.trim().orEmpty()
                software = exif.getAttribute(ExifInterface.TAG_SOFTWARE)?.trim().orEmpty()
                orientation = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
                offsetTimeOriginal = exif.getAttribute("OffsetTimeOriginal")?.trim().orEmpty()

                iso = exif.getAttributeInt(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, -1).takeIf { it > 0 }
                    ?: exif.getAttribute(ExifInterface.TAG_ISO_SPEED_RATINGS)
                        ?.trim()?.substringBefore(',')?.toIntOrNull()?.takeIf { it > 0 }
                aperture = exif.getAttributeDouble(ExifInterface.TAG_F_NUMBER, -1.0).takeIf { it > 0.0 }
                shutterSeconds = exif.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, -1.0).takeIf { it > 0.0 }
                focalLengthMm = exif.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, -1.0).takeIf { it > 0.0 }
                focalLength35mm = exif.getAttributeInt(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, -1).takeIf { it > 0 }
                exposureBiasEv = exif.getAttributeDouble(ExifInterface.TAG_EXPOSURE_BIAS_VALUE, Double.NaN)
                    .takeIf { it.isFinite() }
                val flashRaw = exif.getAttributeInt(ExifInterface.TAG_FLASH, -1)
                flashFired = if (flashRaw >= 0) (flashRaw and 0x1) != 0 else null
                whiteBalance = exif.getAttributeInt(ExifInterface.TAG_WHITE_BALANCE, -1).takeIf { it >= 0 }
                colorSpace = when (exif.getAttributeInt(ExifInterface.TAG_COLOR_SPACE, -1)) {
                    1 -> "sRGB"
                    2 -> "Adobe RGB"
                    65535 -> "Uncalibrated"
                    else -> ""
                }
                meteringMode = formatMeteringMode(exif.getAttributeInt(ExifInterface.TAG_METERING_MODE, -1))
                exposureProgram = formatExposureProgram(exif.getAttributeInt(ExifInterface.TAG_EXPOSURE_PROGRAM, -1))

                exifTitle = exif.getAttribute("DocumentName")?.trim().orEmpty()
                exifDescription = exif.getAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION)?.trim().orEmpty()
                exifAuthor = exif.getAttribute(ExifInterface.TAG_ARTIST)?.trim().orEmpty()
                exifCopyright = exif.getAttribute(ExifInterface.TAG_COPYRIGHT)?.trim().orEmpty()

                exif.latLong?.let { coords ->
                    if (isValidCoordinate(coords[0], coords[1])) {
                        exifLat = coords[0]
                        exifLon = coords[1]
                    }
                }
                val alt = exif.getAltitude(Double.NaN)
                if (alt.isFinite()) exifAlt = alt
                exif.getAttributeDouble(ExifInterface.TAG_GPS_IMG_DIRECTION, Double.NaN)
                    .takeIf { it.isFinite() && it in 0.0..360.0 }
                    ?.let { exifDirection = it }

                val rawDateStr = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
                    ?: exif.getAttribute(ExifInterface.TAG_DATETIME_DIGITIZED)
                    ?: exif.getAttribute(ExifInterface.TAG_DATETIME)
                exifDateMillis = parseExifDateMillis(rawDateStr, offsetTimeOriginal)

                embeddedXmpBytes = exif.getAttributeBytes(ExifInterface.TAG_XMP)

                hasExif = make.isNotEmpty() || model.isNotEmpty() || lens.isNotEmpty() ||
                    iso != null || aperture != null || shutterSeconds != null ||
                    focalLengthMm != null || exifDateMillis != null || software.isNotEmpty()
            }
        }

        // 2. Drew Noakes metadata-extractor (complete EXIF, MakerNotes, IPTC, ICC, container tags)
        var iptcFromDrew = IptcMetadata()
        if (headerBytes.isNotEmpty()) {
            runCatching {
                val drewMeta = ImageMetadataReader.readMetadata(ByteArrayInputStream(headerBytes))
                val iptcRecords = LinkedHashMap<String, String>()
                val iptcKeywords = LinkedHashSet<String>()
                for (dir in drewMeta.directories) {
                    val dirName = dir.name.orEmpty()
                    val isMakerNote = dirName.contains("Makernote", ignoreCase = true)
                    if (isMakerNote && dir.tagCount > 0) {
                        hasMakerNotes = true
                    }
                    if (dir is ExifIFD0Directory) {
                        if (make.isBlank()) make = dir.getString(ExifIFD0Directory.TAG_MAKE)?.trim().orEmpty()
                        if (model.isBlank()) model = dir.getString(ExifIFD0Directory.TAG_MODEL)?.trim().orEmpty()
                        if (software.isBlank()) software = dir.getString(ExifIFD0Directory.TAG_SOFTWARE)?.trim().orEmpty()
                    }
                    if (dir is ExifSubIFDDirectory) {
                        if (lens.isBlank()) lens = dir.getString(ExifSubIFDDirectory.TAG_LENS_MODEL)?.trim().orEmpty()
                    }
                    if (dir is GpsDirectory && exifLat == null) {
                        dir.geoLocation?.let { geo ->
                            if (isValidCoordinate(geo.latitude, geo.longitude)) {
                                exifLat = geo.latitude
                                exifLon = geo.longitude
                            }
                        }
                    }
                    if (dir is IptcDirectory) {
                        for (tag in dir.tags) {
                            val v = tag.description?.trim().orEmpty()
                            if (v.isNotEmpty()) {
                                iptcRecords["IPTC:${tag.tagName}"] = v
                                if (tag.tagType == IptcDirectory.TAG_KEYWORDS) {
                                    v.split(';', ',').map { it.trim() }.filter { it.isNotEmpty() }.forEach {
                                        iptcKeywords.add(it)
                                    }
                                }
                            }
                        }
                        iptcFromDrew = IptcMetadata(
                            present = iptcRecords.isNotEmpty(),
                            objectName = dir.getString(IptcDirectory.TAG_OBJECT_NAME)?.trim().orEmpty(),
                            headline = dir.getString(IptcDirectory.TAG_HEADLINE)?.trim().orEmpty(),
                            caption = dir.getString(IptcDirectory.TAG_CAPTION)?.trim().orEmpty(),
                            byline = dir.getString(IptcDirectory.TAG_BY_LINE)?.trim().orEmpty(),
                            credit = dir.getString(IptcDirectory.TAG_CREDIT)?.trim().orEmpty(),
                            source = dir.getString(IptcDirectory.TAG_SOURCE)?.trim().orEmpty(),
                            copyrightNotice = dir.getString(IptcDirectory.TAG_COPYRIGHT_NOTICE)?.trim().orEmpty(),
                            keywords = iptcKeywords.toList(),
                            city = dir.getString(IptcDirectory.TAG_CITY)?.trim().orEmpty(),
                            provinceState = dir.getString(IptcDirectory.TAG_PROVINCE_OR_STATE)?.trim().orEmpty(),
                            country = dir.getString(IptcDirectory.TAG_COUNTRY_OR_PRIMARY_LOCATION_NAME)?.trim().orEmpty(),
                            sublocation = dir.getString(IptcDirectory.TAG_SUB_LOCATION)?.trim().orEmpty(),
                            dateCreated = dir.getString(IptcDirectory.TAG_DATE_CREATED)?.trim().orEmpty(),
                            timeCreated = dir.getString(IptcDirectory.TAG_TIME_CREATED)?.trim().orEmpty(),
                            rawRecords = iptcRecords
                        )
                    }

                    if (tags != null) {
                        val ns = classifyDirectoryNamespace(dirName)
                        for (tag in dir.tags) {
                            val desc = tag.description?.trim().orEmpty()
                            if (desc.isNotEmpty() && desc.length <= 512) {
                                tags.add(
                                    MetadataTagEntry(
                                        namespace = ns,
                                        key = "$dirName:${tag.tagName}",
                                        displayName = tag.tagName,
                                        rawValue = desc,
                                        formattedValue = desc,
                                        source = if (ns == MetadataNamespace.IPTC) MetadataSource.IPTC_IIM else MetadataSource.EXIF_ORIGINAL,
                                        editable = isEditableTagName(tag.tagName)
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }

        // 3. Pure-Kotlin IPTC fallback (in case metadata-extractor missed APP13)
        val iptc = if (iptcFromDrew.present) {
            iptcFromDrew
        } else if (!item.isVideo && headerBytes.isNotEmpty()) {
            IptcIimParser.parseFromJpegBytes(headerBytes)
        } else {
            IptcMetadata()
        }

        // 4. Embedded XMP packet
        val embeddedXmpXml = embeddedXmpBytes?.let { String(it, Charsets.UTF_8) }
            ?: XmpCodec.extractXmpPacket(headerBytes)
        val embeddedXmp = XmpCodec.parseXmp(embeddedXmpXml)

        // 5. Companion .xmp sidecar & Google Takeout .json sidecar
        val sidecarXmpPair = SidecarSyncManager.readSidecarXmp(context, item)
        val sidecarXmpPath = sidecarXmpPair?.first.orEmpty()
        val sidecarXmp = sidecarXmpPair?.second ?: XmpMetadata()
        val takeout = readTakeoutSidecar(context, item)

        // 6. C2PA Content Credentials
        val c2pa = if (headerBytes.isNotEmpty()) {
            C2paInspector.inspectBytes(headerBytes, item.mimeType.orEmpty())
        } else {
            C2paManifestInfo()
        }

        // 7. Advanced Video Metadata
        val videoMeta = if (item.isVideo) {
            AdvancedVideoMetadataExtractor.extract(context, item.uri)
        } else {
            null
        }
        if (videoMeta != null) {
            if (make.isBlank() && videoMeta.quickTimeMake.isNotBlank()) make = videoMeta.quickTimeMake
            if (model.isBlank() && videoMeta.quickTimeModel.isNotBlank()) model = videoMeta.quickTimeModel
            if (software.isBlank() && videoMeta.quickTimeSoftware.isNotBlank()) software = videoMeta.quickTimeSoftware
        }

        // 8. Computational photo flags
        val compFlags = XmpCodec.extractComputationalFlags(embeddedXmp).copy(
            hasRawCompanion = hasRawCompanionFile(item)
        )

        // 9. Merge fields with explicit provenance & conflict detection
        val sidecarDateMillis = parseIsoDateMillis(sidecarXmp.dateCreatedIso.ifBlank { sidecarXmp.createDateIso })
        val embeddedXmpDateMillis = parseIsoDateMillis(embeddedXmp.dateCreatedIso.ifBlank { embeddedXmp.createDateIso })
        val videoDateMillis = videoMeta?.creationTimeIso?.takeIf { it.isNotBlank() }?.let { parseIsoDateMillis(it) }
        val mediaStoreDateMillis = item.mediaStoreDateTakenMillis?.takeIf { it > 0L }
            ?: item.dateTakenMillis.takeIf { it > 0L }
        val fileMtimeMillis = item.dateModifiedSeconds.takeIf { it > 0L }?.times(1000L)

        val dateCandidates = listOfNotNull(
            sidecarDateMillis?.let { MetadataSource.XMP_SIDECAR to it },
            embeddedXmpDateMillis?.let { MetadataSource.EMBEDDED_XMP to it },
            exifDateMillis?.let { MetadataSource.EXIF_ORIGINAL to it },
            takeout?.photoTakenTimeMillis?.let { MetadataSource.TAKEOUT_JSON to it },
            videoDateMillis?.let { MetadataSource.CONTAINER_ATOM to it },
            mediaStoreDateMillis?.let { MetadataSource.MEDIASTORE to it },
            fileMtimeMillis?.let { MetadataSource.FILE_MTIME to it }
        )
        val primaryDate = dateCandidates.firstOrNull()
        val captureDateMillis = primaryDate?.second
        val captureDateSource = primaryDate?.first ?: MetadataSource.UNKNOWN

        // Flag conflict if two authoritative date sources differ by > 2 minutes (120_000 ms)
        if (primaryDate != null) {
            for (other in dateCandidates.drop(1)) {
                if (other.first == MetadataSource.FILE_MTIME || other.first == MetadataSource.FILE_ADDED) continue
                if (abs(primaryDate.second - other.second) > 120_000L) {
                    conflicts.add(
                        MetadataConflict(
                            fieldName = "Capture Date",
                            primarySource = primaryDate.first,
                            primaryValue = formatIsoUtc(primaryDate.second),
                            conflictingSource = other.first,
                            conflictingValue = formatIsoUtc(other.second)
                        )
                    )
                    break
                }
            }
        }

        // GPS provenance & conflicts
        val sidecarGps = parseXmpGpsFromRaw(sidecarXmp.rawProperties)
        val embeddedXmpGps = parseXmpGpsFromRaw(embeddedXmp.rawProperties)
        val gpsCandidates = listOfNotNull(
            sidecarGps?.let { MetadataSource.XMP_SIDECAR to it },
            embeddedXmpGps?.let { MetadataSource.EMBEDDED_XMP to it },
            if (exifLat != null && exifLon != null) MetadataSource.EXIF_ORIGINAL to Triple(exifLat!!, exifLon!!, exifAlt) else null,
            if (videoMeta?.iso6709Latitude != null && videoMeta.iso6709Longitude != null) {
                MetadataSource.CONTAINER_ATOM to Triple(
                    videoMeta.iso6709Latitude,
                    videoMeta.iso6709Longitude,
                    videoMeta.iso6709AltitudeMeters
                )
            } else null,
            if (takeout?.latitude != null && takeout.longitude != null) {
                MetadataSource.TAKEOUT_JSON to Triple(takeout.latitude, takeout.longitude, takeout.altitudeMeters)
            } else null
        )
        val primaryGps = gpsCandidates.firstOrNull()
        val finalLat = primaryGps?.second?.first
        val finalLon = primaryGps?.second?.second
        val finalAlt = primaryGps?.second?.third ?: exifAlt
        val gpsSource = primaryGps?.first ?: MetadataSource.UNKNOWN

        if (primaryGps != null) {
            for (other in gpsCandidates.drop(1)) {
                val dLat = abs(primaryGps.second.first - other.second.first)
                val dLon = abs(primaryGps.second.second - other.second.second)
                if (dLat > 0.005 || dLon > 0.005) {
                    conflicts.add(
                        MetadataConflict(
                            fieldName = "GPS Location",
                            primarySource = primaryGps.first,
                            primaryValue = String.format(Locale.US, "%.5f, %.5f", primaryGps.second.first, primaryGps.second.second),
                            conflictingSource = other.first,
                            conflictingValue = String.format(Locale.US, "%.5f, %.5f", other.second.first, other.second.second)
                        )
                    )
                    break
                }
            }
        }

        // Descriptive fields (XMP Sidecar > Embedded XMP > IPTC > EXIF > Takeout)
        val finalTitle = firstNonBlank(sidecarXmp.title, embeddedXmp.title, iptc.objectName, iptc.headline, exifTitle, takeout?.title)
        val finalDescription = firstNonBlank(sidecarXmp.description, embeddedXmp.description, iptc.caption, exifDescription, takeout?.description)
        val finalAuthor = firstNonBlank(sidecarXmp.creator, embeddedXmp.creator, iptc.byline, exifAuthor)
        val finalCopyright = firstNonBlank(sidecarXmp.copyright, embeddedXmp.copyright, iptc.copyrightNotice, exifCopyright)
        val finalRating = sidecarXmp.rating ?: embeddedXmp.rating
        val finalLabel = firstNonBlank(sidecarXmp.label, embeddedXmp.label)
        val finalCity = firstNonBlank(sidecarXmp.city, embeddedXmp.city, iptc.city)
        val finalState = firstNonBlank(sidecarXmp.state, embeddedXmp.state, iptc.provinceState)
        val finalCountry = firstNonBlank(sidecarXmp.country, embeddedXmp.country, iptc.country)
        val finalLens = firstNonBlank(lens, sidecarXmp.lens, embeddedXmp.lens)
        val finalSoftware = firstNonBlank(software, sidecarXmp.software, embeddedXmp.software)

        val mergedKeywords = LinkedHashSet<String>().apply {
            addAll(sidecarXmp.keywords)
            addAll(embeddedXmp.keywords)
            addAll(iptc.keywords)
        }.toList()

        // Populate structured explorer tags for XMP, Video, C2PA, Sidecar, Computational, Provenance
        if (tags != null) {
            appendStructuredTags(
                tags = tags,
                item = item,
                embeddedXmp = embeddedXmp,
                sidecarXmp = sidecarXmp,
                sidecarXmpPath = sidecarXmpPath,
                takeout = takeout,
                iptc = iptc,
                c2pa = c2pa,
                video = videoMeta,
                comp = compFlags,
                captureDateMillis = captureDateMillis,
                captureDateSource = captureDateSource,
                gpsSource = gpsSource,
                finalLat = finalLat,
                finalLon = finalLon,
                finalAlt = finalAlt,
                conflicts = conflicts
            )
        }

        return UnifiedMediaMetadata(
            mediaUri = item.uri,
            sizeBytes = item.sizeBytes,
            dateModifiedSeconds = item.dateModifiedSeconds,
            make = make,
            model = model,
            lens = finalLens,
            software = finalSoftware,
            iso = iso,
            aperture = aperture,
            shutterSeconds = shutterSeconds,
            focalLengthMm = focalLengthMm,
            focalLength35mm = focalLength35mm,
            exposureBiasEv = exposureBiasEv,
            meteringMode = meteringMode,
            exposureProgram = exposureProgram,
            flashFired = flashFired,
            whiteBalance = whiteBalance,
            colorSpace = colorSpace,
            orientation = orientation,
            hasExif = hasExif,
            hasMakerNotes = hasMakerNotes,
            captureDateMillis = captureDateMillis,
            captureDateSource = captureDateSource,
            offsetTimeOriginal = offsetTimeOriginal,
            latitude = finalLat,
            longitude = finalLon,
            altitudeMeters = finalAlt,
            gpsDirectionDegrees = exifDirection,
            gpsSource = gpsSource,
            city = finalCity,
            state = finalState,
            country = finalCountry,
            title = finalTitle,
            description = finalDescription,
            author = finalAuthor,
            copyright = finalCopyright,
            keywords = mergedKeywords,
            rating = finalRating,
            label = finalLabel,
            hasXmp = embeddedXmp.present || sidecarXmp.present,
            hasIptc = iptc.present,
            hasSidecarXmp = sidecarXmp.present,
            sidecarXmpPath = sidecarXmpPath,
            hasTakeoutJson = takeout != null,
            takeoutJsonPath = takeout?.sidecarPathOrUri.orEmpty(),
            c2pa = c2pa,
            video = videoMeta,
            computational = compFlags,
            conflicts = conflicts,
            allTags = tags?.distinctBy { "${it.namespace}|${it.key}|${it.rawValue}" } ?: emptyList()
        )
    }

    private fun appendStructuredTags(
        tags: MutableList<MetadataTagEntry>,
        item: MediaItem,
        embeddedXmp: XmpMetadata,
        sidecarXmp: XmpMetadata,
        sidecarXmpPath: String,
        takeout: TakeoutSidecarMetadata?,
        iptc: IptcMetadata,
        c2pa: C2paManifestInfo,
        video: VideoStreamMetadata?,
        comp: ComputationalPhotoFlags,
        captureDateMillis: Long?,
        captureDateSource: MetadataSource,
        gpsSource: MetadataSource,
        finalLat: Double?,
        finalLon: Double?,
        finalAlt: Double?,
        conflicts: List<MetadataConflict>
    ) {
        // File basics
        tags.add(MetadataTagEntry(MetadataNamespace.FILE, "File:Name", "File Name", item.name, source = MetadataSource.MEDIASTORE))
        if (item.relativePath.isNotBlank()) {
            tags.add(MetadataTagEntry(MetadataNamespace.FILE, "File:Path", "Folder Path", item.relativePath, source = MetadataSource.MEDIASTORE))
        }
        if (!item.mimeType.isNullOrBlank()) {
            tags.add(MetadataTagEntry(MetadataNamespace.FILE, "File:MimeType", "MIME Type", item.mimeType, source = MetadataSource.MEDIASTORE))
        }
        if (item.width > 0 && item.height > 0) {
            tags.add(MetadataTagEntry(MetadataNamespace.FILE, "File:Dimensions", "Dimensions", "${item.width} × ${item.height}", source = MetadataSource.MEDIASTORE))
        }

        // GPS summary
        if (finalLat != null && finalLon != null) {
            tags.add(
                MetadataTagEntry(
                    MetadataNamespace.GPS, "GPS:Coordinates", "Coordinates",
                    String.format(Locale.US, "%.6f, %.6f", finalLat, finalLon),
                    source = gpsSource, editable = true
                )
            )
            if (finalAlt != null) {
                tags.add(
                    MetadataTagEntry(
                        MetadataNamespace.GPS, "GPS:Altitude", "Altitude",
                        String.format(Locale.US, "%.1f m", finalAlt),
                        source = gpsSource, editable = true
                    )
                )
            }
        }

        // Embedded XMP
        embeddedXmp.rawProperties.forEach { (k, v) ->
            tags.add(MetadataTagEntry(MetadataNamespace.XMP, k, k, v, source = MetadataSource.EMBEDDED_XMP, editable = isEditableTagName(k)))
        }
        // Sidecar XMP
        if (sidecarXmp.present) {
            tags.add(MetadataTagEntry(MetadataNamespace.SIDECAR, "Sidecar:XMP", "XMP Sidecar", sidecarXmpPath.ifBlank { "Present" }, source = MetadataSource.XMP_SIDECAR))
            sidecarXmp.rawProperties.forEach { (k, v) ->
                tags.add(MetadataTagEntry(MetadataNamespace.SIDECAR, "Sidecar:$k", k, v, source = MetadataSource.XMP_SIDECAR, editable = true))
            }
        }
        if (takeout != null) {
            tags.add(MetadataTagEntry(MetadataNamespace.SIDECAR, "Sidecar:Takeout", "Google Takeout JSON", takeout.sidecarPathOrUri.ifBlank { "Present" }, source = MetadataSource.TAKEOUT_JSON))
            if (takeout.people.isNotEmpty()) {
                tags.add(MetadataTagEntry(MetadataNamespace.SIDECAR, "Takeout:People", "Takeout People", takeout.people.joinToString(", "), source = MetadataSource.TAKEOUT_JSON))
            }
        }
        // Pure-Kotlin IPTC fallback tags if not already added
        iptc.rawRecords.forEach { (k, v) ->
            tags.add(MetadataTagEntry(MetadataNamespace.IPTC, k, k.substringAfter(':'), v, source = MetadataSource.IPTC_IIM, editable = true))
        }
        // Video / Audio / Container
        if (video != null) {
            if (video.videoCodec.isNotBlank()) tags.add(MetadataTagEntry(MetadataNamespace.VIDEO, "Video:Codec", "Video Codec", video.videoCodec, source = MetadataSource.CONTAINER_ATOM))
            if (video.videoProfile.isNotBlank()) tags.add(MetadataTagEntry(MetadataNamespace.VIDEO, "Video:Profile", "Profile", video.videoProfile, source = MetadataSource.CONTAINER_ATOM))
            video.frameRate?.let { tags.add(MetadataTagEntry(MetadataNamespace.VIDEO, "Video:FPS", "Frame Rate", String.format(Locale.US, "%.2f fps", it), source = MetadataSource.CONTAINER_ATOM)) }
            video.captureFrameRate?.let { tags.add(MetadataTagEntry(MetadataNamespace.VIDEO, "Video:CaptureFPS", "Capture FPS", String.format(Locale.US, "%.1f fps", it), source = MetadataSource.CONTAINER_ATOM)) }
            video.bitrateBps?.let { tags.add(MetadataTagEntry(MetadataNamespace.VIDEO, "Video:Bitrate", "Bitrate", String.format(Locale.US, "%.2f Mbps", it / 1_000_000.0), source = MetadataSource.CONTAINER_ATOM)) }
            if (video.hdrFormat.isNotBlank()) tags.add(MetadataTagEntry(MetadataNamespace.VIDEO, "Video:HDR", "Dynamic Range", video.hdrFormat, source = MetadataSource.CONTAINER_ATOM))
            if (video.colorStandard.isNotBlank()) tags.add(MetadataTagEntry(MetadataNamespace.VIDEO, "Video:ColorStandard", "Color Standard", video.colorStandard, source = MetadataSource.CONTAINER_ATOM))
            if (video.colorTransfer.isNotBlank()) tags.add(MetadataTagEntry(MetadataNamespace.VIDEO, "Video:ColorTransfer", "Transfer Function", video.colorTransfer, source = MetadataSource.CONTAINER_ATOM))
            video.bitDepth?.let { tags.add(MetadataTagEntry(MetadataNamespace.VIDEO, "Video:BitDepth", "Bit Depth", "$it-bit", source = MetadataSource.CONTAINER_ATOM)) }
            video.rotationDegrees?.let { tags.add(MetadataTagEntry(MetadataNamespace.VIDEO, "Video:Rotation", "Rotation", "$it°", source = MetadataSource.CONTAINER_ATOM)) }

            if (video.audioCodec.isNotBlank()) tags.add(MetadataTagEntry(MetadataNamespace.AUDIO, "Audio:Codec", "Audio Codec", video.audioCodec, source = MetadataSource.CONTAINER_ATOM))
            video.audioChannels?.let { tags.add(MetadataTagEntry(MetadataNamespace.AUDIO, "Audio:Channels", "Channels", formatAudioChannels(it), source = MetadataSource.CONTAINER_ATOM)) }
            video.audioSampleRateHz?.let { tags.add(MetadataTagEntry(MetadataNamespace.AUDIO, "Audio:SampleRate", "Sample Rate", "${it / 1000.0} kHz", source = MetadataSource.CONTAINER_ATOM)) }
            video.audioBitrateBps?.let { tags.add(MetadataTagEntry(MetadataNamespace.AUDIO, "Audio:Bitrate", "Audio Bitrate", "${it / 1000} kbps", source = MetadataSource.CONTAINER_ATOM)) }
            if (video.audioLanguage.isNotBlank()) tags.add(MetadataTagEntry(MetadataNamespace.AUDIO, "Audio:Language", "Language", video.audioLanguage, source = MetadataSource.CONTAINER_ATOM))

            if (video.containerFormat.isNotBlank()) tags.add(MetadataTagEntry(MetadataNamespace.CONTAINER, "Container:Format", "Container", video.containerFormat, source = MetadataSource.CONTAINER_ATOM))
            video.trackCount?.let { tags.add(MetadataTagEntry(MetadataNamespace.CONTAINER, "Container:Tracks", "Track Count", it.toString(), source = MetadataSource.CONTAINER_ATOM)) }
        }
        // C2PA
        if (c2pa.present) {
            tags.add(MetadataTagEntry(MetadataNamespace.C2PA, "C2PA:Status", "Status", c2pa.verificationStatus.label, source = MetadataSource.EMBEDDED_XMP))
            if (c2pa.claimGenerator.isNotBlank()) tags.add(MetadataTagEntry(MetadataNamespace.C2PA, "C2PA:Generator", "Claim Generator", c2pa.claimGenerator))
            if (c2pa.signerName.isNotBlank()) tags.add(MetadataTagEntry(MetadataNamespace.C2PA, "C2PA:Signer", "Signed By", c2pa.signerName))
            if (c2pa.aiGenerated) tags.add(MetadataTagEntry(MetadataNamespace.C2PA, "C2PA:AI", "AI Disclosure", "AI-Generated / Algorithmic Media"))
            if (c2pa.aiTrainingDisallowed) tags.add(MetadataTagEntry(MetadataNamespace.C2PA, "C2PA:Training", "AI Training", "Not Allowed"))
            c2pa.actions.forEachIndexed { idx, act ->
                val detail = listOf(act.action, act.softwareAgent, act.whenTimestamp).filter { it.isNotBlank() }.joinToString(" · ")
                tags.add(MetadataTagEntry(MetadataNamespace.C2PA, "C2PA:Action:$idx", "Action ${idx + 1}", detail))
            }
        }
        // Computational flags
        if (comp.isMotionPhoto) tags.add(MetadataTagEntry(MetadataNamespace.COMPUTATIONAL, "Comp:MotionPhoto", "Motion Photo", "Yes"))
        if (comp.isUltraHdr) tags.add(MetadataTagEntry(MetadataNamespace.COMPUTATIONAL, "Comp:UltraHDR", "Ultra HDR Gainmap", "Yes"))
        if (comp.hasDepthMap) tags.add(MetadataTagEntry(MetadataNamespace.COMPUTATIONAL, "Comp:Depth", "Depth Map", "Embedded"))
        if (comp.isPanorama) tags.add(MetadataTagEntry(MetadataNamespace.COMPUTATIONAL, "Comp:Panorama", "360° Panorama", "Yes"))
        if (comp.isBurst) tags.add(MetadataTagEntry(MetadataNamespace.COMPUTATIONAL, "Comp:Burst", "Burst Group", comp.burstId.ifBlank { "Yes" }))
        if (comp.hasRawCompanion) tags.add(MetadataTagEntry(MetadataNamespace.COMPUTATIONAL, "Comp:RawPair", "RAW+JPEG Pair", "Companion RAW present"))

        // Provenance & conflicts
        if (captureDateMillis != null) {
            tags.add(
                MetadataTagEntry(
                    MetadataNamespace.PROVENANCE, "Provenance:CaptureDate", "Capture Date Source",
                    "${captureDateSource.displayName} (${formatIsoUtc(captureDateMillis)})",
                    source = captureDateSource, editable = true
                )
            )
        }
        if (gpsSource != MetadataSource.UNKNOWN) {
            tags.add(MetadataTagEntry(MetadataNamespace.PROVENANCE, "Provenance:GPS", "GPS Source", gpsSource.displayName, source = gpsSource))
        }
        conflicts.forEachIndexed { idx, c ->
            tags.add(
                MetadataTagEntry(
                    MetadataNamespace.PROVENANCE, "Conflict:$idx", "Conflict: ${c.fieldName}",
                    "${c.primarySource.displayName} (${c.primaryValue}) vs ${c.conflictingSource.displayName} (${c.conflictingValue})"
                )
            )
        }
    }

    private fun readTakeoutSidecar(context: Context, item: MediaItem): TakeoutSidecarMetadata? {
        if (item.relativePath.isBlank()) return null
        val candidates = MediaCaptureDateResolver.takeoutSidecarNames(item.name)
        val directDir = File("/storage/emulated/0/${item.relativePath}")
        for (name in candidates) {
            val file = File(directDir, name)
            if (file.isFile && file.canRead() && file.length() in 2L..(512 * 1024L)) {
                val jsonText = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: continue
                return parseTakeoutJson(jsonText, file.absolutePath)
            }
        }
        return null
    }

    internal fun parseTakeoutJson(jsonText: String, sourcePath: String = ""): TakeoutSidecarMetadata? = runCatching {
        val root = JSONObject(jsonText)
        val title = root.optString("title").trim()
        val description = root.optString("description").trim()
        val photoTakenSec = root.optJSONObject("photoTakenTime")?.optString("timestamp")?.toLongOrNull()
        val creationSec = root.optJSONObject("creationTime")?.optString("timestamp")?.toLongOrNull()
        val geo = root.optJSONObject("geoDataExif")?.takeIf {
            val lat = it.optDouble("latitude", 0.0)
            val lon = it.optDouble("longitude", 0.0)
            isValidCoordinate(lat, lon)
        } ?: root.optJSONObject("geoData")
        val lat = geo?.optDouble("latitude", Double.NaN)?.takeIf { it.isFinite() }
        val lon = geo?.optDouble("longitude", Double.NaN)?.takeIf { it.isFinite() }
        val validGeo = lat != null && lon != null && isValidCoordinate(lat, lon)
        val alt = if (validGeo) geo?.optDouble("altitude", Double.NaN)?.takeIf { it.isFinite() && it != 0.0 } else null

        val people = ArrayList<String>()
        val peopleArr = root.optJSONArray("people")
        if (peopleArr != null) {
            for (i in 0 until peopleArr.length()) {
                val n = peopleArr.optJSONObject(i)?.optString("name")?.trim().orEmpty()
                if (n.isNotEmpty()) people.add(n)
            }
        }
        val favorited = root.optBoolean("favorited", false)
        TakeoutSidecarMetadata(
            sidecarPathOrUri = sourcePath,
            title = title,
            description = description,
            photoTakenTimeMillis = photoTakenSec?.takeIf { it > 0L }?.times(1000L),
            creationTimeMillis = creationSec?.takeIf { it > 0L }?.times(1000L),
            latitude = if (validGeo) lat else null,
            longitude = if (validGeo) lon else null,
            altitudeMeters = alt,
            people = people,
            favorited = favorited
        )
    }.getOrNull()

    private fun hasRawCompanionFile(item: MediaItem): Boolean {
        if (item.isVideo || item.relativePath.isBlank()) return false
        val ext = item.name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (ext in RAW_EXTENSIONS) return false
        val base = item.name.substringBeforeLast('.', item.name)
        val dir = File("/storage/emulated/0/${item.relativePath}")
        if (!dir.isDirectory) return false
        return RAW_EXTENSIONS.any { rawExt ->
            File(dir, "$base.$rawExt").isFile || File(dir, "$base.${rawExt.uppercase(Locale.ROOT)}").isFile
        }
    }

    private fun resolveOriginalUri(uri: Uri): Uri =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && uri.scheme == ContentResolver.SCHEME_CONTENT) {
            runCatching { MediaStore.setRequireOriginal(uri) }.getOrDefault(uri)
        } else {
            uri
        }

    private fun readHeaderBytes(context: Context, primaryUri: Uri, fallbackUri: Uri): ByteArray {
        val stream = runCatching { context.contentResolver.openInputStream(primaryUri) }.getOrNull()
            ?: runCatching { context.contentResolver.openInputStream(fallbackUri) }.getOrNull()
            ?: return ByteArray(0)
        return stream.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0
            while (total < MAX_HEADER_BYTES) {
                val n = input.read(buf, 0, minOf(buf.size, MAX_HEADER_BYTES - total))
                if (n <= 0) break
                out.write(buf, 0, n)
                total += n
            }
            out.toByteArray()
        }
    }

    private fun parseExifDateMillis(raw: String?, offset: String?): Long? {
        val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val fmt = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).apply {
            isLenient = false
            timeZone = if (!offset.isNullOrBlank()) {
                TimeZone.getTimeZone("GMT$offset")
            } else {
                TimeZone.getDefault()
            }
        }
        return runCatching { fmt.parse(trimmed)?.time }.getOrNull()?.takeIf { it > 0L }
    }

    internal fun parseIsoDateMillis(raw: String?): Long? {
        val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val patterns = listOf(
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ss",
            "yyyyMMdd'T'HHmmss.SSS'Z'",
            "yyyyMMdd'T'HHmmss'Z'",
            "yyyy:MM:dd HH:mm:ss"
        )
        for (p in patterns) {
            val fmt = SimpleDateFormat(p, Locale.US).apply {
                isLenient = false
                if (p.endsWith("'Z'")) timeZone = TimeZone.getTimeZone("UTC")
            }
            val parsed = runCatching { fmt.parse(trimmed)?.time }.getOrNull()
            if (parsed != null && parsed > 0L) return parsed
        }
        return null
    }

    private fun parseXmpGpsFromRaw(raw: Map<String, String>): Triple<Double, Double, Double?>? {
        val latRaw = raw["exif:GPSLatitude"] ?: raw["GPSLatitude"] ?: return null
        val lonRaw = raw["exif:GPSLongitude"] ?: raw["GPSLongitude"] ?: return null
        val lat = parseXmpDms(latRaw) ?: return null
        val lon = parseXmpDms(lonRaw) ?: return null
        if (!isValidCoordinate(lat, lon)) return null
        val altRaw = raw["exif:GPSAltitude"] ?: raw["GPSAltitude"]
        val altRef = raw["exif:GPSAltitudeRef"] ?: raw["GPSAltitudeRef"]
        val alt = parseXmpAltitude(altRaw, altRef)
        return Triple(lat, lon, alt)
    }

    private fun parseXmpAltitude(rawAlt: String?, rawRef: String?): Double? {
        val trimmed = rawAlt?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val magnitude = if ('/' in trimmed) {
            val parts = trimmed.split('/')
            if (parts.size == 2) {
                val num = parts[0].trim().toDoubleOrNull()
                val den = parts[1].trim().toDoubleOrNull()
                if (num != null && den != null && den != 0.0) num / den else null
            } else {
                null
            }
        } else {
            trimmed.toDoubleOrNull()
        } ?: return null
        if (!magnitude.isFinite()) return null
        return if (rawRef?.trim() == "1") -abs(magnitude) else magnitude
    }

    internal fun parseXmpDms(raw: String): Double? {
        val trimmed = raw.trim()
        trimmed.toDoubleOrNull()?.let { return it }
        val hemi = trimmed.lastOrNull()?.uppercaseChar() ?: return null
        val sign = when (hemi) {
            'S', 'W' -> -1.0
            'N', 'E' -> 1.0
            else -> return null
        }
        val parts = trimmed.dropLast(1).split(',')
        if (parts.size < 2) return null
        val deg = parts[0].toDoubleOrNull() ?: return null
        val min = parts[1].toDoubleOrNull() ?: return null
        val sec = parts.getOrNull(2)?.toDoubleOrNull() ?: 0.0
        return sign * (deg + min / 60.0 + sec / 3600.0)
    }

    private fun isValidCoordinate(lat: Double, lon: Double): Boolean =
        lat.isFinite() && lon.isFinite() && lat in -90.0..90.0 && lon in -180.0..180.0 && !(lat == 0.0 && lon == 0.0)

    private fun firstNonBlank(vararg values: String?): String =
        values.firstOrNull { !it.isNullOrBlank() }?.trim().orEmpty()

    private fun classifyDirectoryNamespace(dirName: String): MetadataNamespace = when {
        dirName.contains("Makernote", ignoreCase = true) -> MetadataNamespace.MAKER_NOTES
        dirName.contains("GPS", ignoreCase = true) -> MetadataNamespace.GPS
        dirName.contains("IPTC", ignoreCase = true) -> MetadataNamespace.IPTC
        dirName.contains("XMP", ignoreCase = true) -> MetadataNamespace.XMP
        dirName.contains("QuickTime", ignoreCase = true) || dirName.contains("MP4", ignoreCase = true) -> MetadataNamespace.CONTAINER
        dirName.contains("Exif", ignoreCase = true) -> MetadataNamespace.EXIF
        else -> MetadataNamespace.FILE
    }

    private fun isEditableTagName(name: String): Boolean {
        val l = name.lowercase(Locale.ROOT)
        return l.contains("date") || l.contains("title") || l.contains("desc") ||
            l.contains("caption") || l.contains("artist") || l.contains("creator") ||
            l.contains("copyright") || l.contains("rights") || l.contains("rating") ||
            l.contains("label") || l.contains("keyword") || l.contains("subject") ||
            l.contains("gps") || l.contains("city") || l.contains("country")
    }

    private fun formatMeteringMode(code: Int): String = when (code) {
        1 -> "Average"
        2 -> "Center-weighted"
        3 -> "Spot"
        4 -> "Multi-spot"
        5 -> "Pattern / Matrix"
        6 -> "Partial"
        else -> ""
    }

    private fun formatExposureProgram(code: Int): String = when (code) {
        1 -> "Manual"
        2 -> "Program AE"
        3 -> "Aperture Priority"
        4 -> "Shutter Priority"
        5 -> "Creative"
        6 -> "Action"
        7 -> "Portrait"
        8 -> "Landscape"
        else -> ""
    }

    private fun formatAudioChannels(channels: Int): String = when (channels) {
        1 -> "Mono (1.0)"
        2 -> "Stereo (2.0)"
        6 -> "5.1 Surround"
        8 -> "7.1 Surround"
        else -> "$channels ch"
    }

    internal fun formatIsoUtc(millis: Long): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone("UTC")
        return fmt.format(Date(millis))
    }
}
