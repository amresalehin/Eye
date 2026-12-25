package com.amresalehin.emregallery.studio.metadata

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import com.amresalehin.emregallery.core.media.ExifMetadataCache
import com.amresalehin.emregallery.core.catalog.MediaItem
import com.amresalehin.emregallery.gallery.map.PhotoMapLocationCache
import org.osmdroid.util.GeoPoint
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs

/**
 * Result of applying a metadata edit or undo operation to a single item.
 */
sealed class MetadataWriteOutcome {
    data class Success(
        val mediaUri: String,
        val wroteEmbedded: Boolean,
        val wroteSidecar: Boolean,
        val updatedMetadata: UnifiedMediaMetadata
    ) : MetadataWriteOutcome()

    data class NeedsC2paConfirmation(
        val mediaUri: String,
        val c2pa: C2paManifestInfo
    ) : MetadataWriteOutcome()

    data class NeedsScopedStoragePermission(
        val mediaUris: List<String>
    ) : MetadataWriteOutcome()

    data class Failure(
        val mediaUri: String,
        val reason: String
    ) : MetadataWriteOutcome()
}

/**
 * Lossless metadata writer supporting:
 * - Date/Time correction (exact set, offset shift, timezone offset, filename parse)
 * - GPS editing (set lat/lon/altitude, copy from another photo, strip GPS)
 * - Descriptive fields (title, description, author, copyright, rating, label, keywords, city/state/country)
 * - C2PA tamper guard (warns before mutating signed embedded bytes; recommends sidecar mode)
 * - Transactional undo snapshots via [MetadataUndoStore]
 * - Automatic synchronization across `UnifiedMetadataStore`, `ExifMetadataCache`,
 *   `PhotoMapLocationCache`, `MediaStore`, and `MetadataSyncEvents`.
 */
object MetadataWriteEngine {

    private val EMBEDDED_EXIF_WRITABLE_EXTS = setOf("jpg", "jpeg", "png", "webp", "dng")

    fun supportsLosslessEmbeddedWrite(item: MediaItem): Boolean {
        if (item.isVideo) return false
        val ext = item.name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return ext in EMBEDDED_EXIF_WRITABLE_EXTS
    }

    /**
     * Applies [patch] to [item], recording an undo snapshot under [batchId] (unless [recordUndo] is false).
     */
    fun applyEdit(
        context: Context,
        item: MediaItem,
        patch: MetadataEditPatch,
        batchId: String = MetadataUndoStore.getInstance(context).newBatchId(),
        batchSummary: String = summarizePatch(patch),
        recordUndo: Boolean = true,
        skipSidecarWrite: Boolean = false
    ): MetadataWriteOutcome {
        if (!patch.hasAnyChange) {
            val current = UnifiedMetadataExtractor.extract(context, item, includeAllTags = false)
            return MetadataWriteOutcome.Success(item.uri, false, false, current)
        }

        val current = UnifiedMetadataExtractor.extract(context, item, includeAllTags = false)
        val effectiveMode = resolveEffectiveWriteMode(context, item, patch.writeMode, current)

        val willWriteEmbedded = effectiveMode == MetadataWriteMode.EMBEDDED_ONLY ||
            effectiveMode == MetadataWriteMode.BOTH
        val willWriteSidecar = effectiveMode == MetadataWriteMode.SIDECAR_ONLY ||
            effectiveMode == MetadataWriteMode.BOTH ||
            SidecarSyncManager.isAutoSidecarEnabled(context)

        // C2PA cryptographic tamper guard
        if (willWriteEmbedded && current.c2pa.present && !patch.allowC2paOverride) {
            return MetadataWriteOutcome.NeedsC2paConfirmation(item.uri, current.c2pa)
        }

        // Compute target merged values (respecting strip directives first, then explicit overrides)
        val stripAll = patch.stripAllMetadata
        val stripCam = stripAll || patch.stripCameraIdentifiers
        val stripDates = stripAll || patch.stripDates
        val clearGpsEffective = stripAll || patch.clearGps

        val newTitle = patch.title ?: if (stripAll) "" else current.title
        val newDescription = patch.description ?: if (stripAll) "" else current.description
        val newAuthor = patch.author ?: if (stripCam) "" else current.author
        val newCopyright = patch.copyright ?: if (stripAll && !patch.preserveCopyrightOnStrip) "" else current.copyright
        val newRating = when {
            patch.clearRating || stripAll -> null
            patch.rating != null -> patch.rating.coerceIn(0, 5)
            else -> current.rating
        }
        val newLabel = patch.label ?: if (stripAll) "" else current.label
        val newKeywords = when {
            patch.keywordsReplace != null -> patch.keywordsReplace.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            stripAll -> emptyList()
            else -> {
                val set = LinkedHashSet(current.keywords)
                patch.keywordsRemove.forEach { rem -> set.removeAll { it.equals(rem.trim(), ignoreCase = true) } }
                patch.keywordsAdd.map { it.trim() }.filter { it.isNotEmpty() }.forEach { set.add(it) }
                set.toList()
            }
        }
        val newCity = patch.city ?: if (stripAll) "" else current.city
        val newState = patch.state ?: if (stripAll) "" else current.state
        val newCountry = patch.country ?: if (stripAll) "" else current.country

        val newMake = patch.make ?: if (stripCam) "" else current.make
        val newModel = patch.model ?: if (stripCam) "" else current.model
        val newLens = patch.lensModel ?: if (stripCam) "" else current.lens
        val newSoftware = patch.software ?: if (stripCam) "" else current.software
        val newOrientation = patch.orientation ?: if (stripAll && !patch.preserveOrientationOnStrip) 1 else current.orientation
        val newIso = patch.iso ?: if (stripAll) null else current.iso
        val newAperture = patch.aperture ?: if (stripAll) null else current.aperture
        val newShutter = patch.shutterSeconds ?: if (stripAll) null else current.shutterSeconds
        val newFocalLength = patch.focalLengthMm ?: if (stripAll) null else current.focalLengthMm
        val newFocalLength35 = patch.focalLength35mm ?: if (stripAll) null else current.focalLength35mm
        val newExposureBias = patch.exposureBiasEv ?: if (stripAll) null else current.exposureBiasEv

        val fileMtimeMillis = resolveDirectWritableFile(item)?.lastModified()?.takeIf { it > 0L }
            ?: (item.dateModifiedSeconds * 1000L).takeIf { it > 0L }
        val baseDate = current.captureDateMillis
            ?: item.dateTakenMillis.takeIf { it > 0L }
            ?: fileMtimeMillis
        val newDateMillis: Long? = when {
            patch.setCaptureDateMillis != null -> patch.setCaptureDateMillis
            patch.syncExifFromFileMtime && fileMtimeMillis != null -> fileMtimeMillis
            patch.shiftCaptureDateMillis != null && patch.shiftCaptureDateMillis != 0L ->
                baseDate?.plus(patch.shiftCaptureDateMillis)
            stripDates -> null
            else -> current.captureDateMillis
        }
        val newOffset = patch.setTimezoneOffset ?: if (stripDates) "" else current.offsetTimeOriginal

        val newLat: Double? = when {
            clearGpsEffective -> null
            patch.setLatitude != null && patch.setLongitude != null -> patch.setLatitude
            else -> current.latitude
        }
        val newLon: Double? = when {
            clearGpsEffective -> null
            patch.setLatitude != null && patch.setLongitude != null -> patch.setLongitude
            else -> current.longitude
        }
        val newAlt: Double? = when {
            clearGpsEffective -> null
            patch.setAltitudeMeters != null -> patch.setAltitudeMeters
            else -> current.altitudeMeters
        }

        // Capture pre-edit snapshot before mutating disk; record it only after a write succeeds
        val pendingUndoSnapshot = if (recordUndo) {
            val existingSidecarFile = SidecarSyncManager.findExistingSidecarFile(item)
            val prevSidecarXml = existingSidecarFile?.let { runCatching { it.readText(Charsets.UTF_8) }.getOrNull() }
            MetadataUndoSnapshot(
                batchId = batchId,
                batchSummary = batchSummary,
                createdAtMillis = System.currentTimeMillis(),
                mediaUri = item.uri,
                mediaName = item.name,
                title = current.title,
                description = current.description,
                author = current.author,
                copyright = current.copyright,
                rating = current.rating,
                label = current.label,
                keywords = current.keywords,
                captureDateMillis = current.captureDateMillis,
                offsetTimeOriginal = current.offsetTimeOriginal,
                latitude = current.latitude,
                longitude = current.longitude,
                altitudeMeters = current.altitudeMeters,
                city = current.city,
                state = current.state,
                country = current.country,
                hadSidecarXmp = existingSidecarFile != null,
                sidecarXmpPath = existingSidecarFile?.absolutePath.orEmpty(),
                previousSidecarXml = prevSidecarXml,
                writeMode = effectiveMode
            )
        } else null

        var wroteEmbedded = false
        var wroteSidecar = false

        // 1. Embedded EXIF write (lossless via ExifInterface)
        val onlySyncFileMtime = patch.syncFileMtimeToExif && !patch.syncExifFromFileMtime &&
            patch.title == null && patch.description == null && patch.author == null &&
            patch.copyright == null && patch.rating == null && !patch.clearRating &&
            patch.label == null && patch.keywordsAdd.isEmpty() && patch.keywordsRemove.isEmpty() &&
            patch.keywordsReplace == null && patch.setCaptureDateMillis == null &&
            (patch.shiftCaptureDateMillis == null || patch.shiftCaptureDateMillis == 0L) &&
            patch.setTimezoneOffset == null && patch.setLatitude == null && !patch.clearGps &&
            patch.make == null && patch.model == null && patch.lensMake == null &&
            patch.lensModel == null && patch.software == null && patch.userComment == null &&
            patch.cameraOwner == null && patch.orientation == null && patch.iso == null &&
            patch.aperture == null && patch.shutterSeconds == null && patch.focalLengthMm == null &&
            patch.focalLength35mm == null && patch.exposureBiasEv == null &&
            patch.rawExifTags.isEmpty() && patch.rawXmpProperties.isEmpty() &&
            !stripAll && !patch.stripCameraIdentifiers && !patch.stripDates && !patch.stripNonExifSegments

        if (!onlySyncFileMtime && willWriteEmbedded && supportsLosslessEmbeddedWrite(item)) {
            val embeddedResult = writeEmbeddedExif(
                context = context,
                item = item,
                title = newTitle,
                description = newDescription,
                author = newAuthor,
                copyright = newCopyright,
                captureDateMillis = newDateMillis,
                offsetTime = newOffset,
                latitude = newLat,
                longitude = newLon,
                altitudeMeters = newAlt,
                clearGps = clearGpsEffective,
                patch = patch
            )
            if (embeddedResult.isFailure) {
                val err = embeddedResult.exceptionOrNull()
                if (err is SecurityException && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !hasAllFilesAccess()) {
                    return MetadataWriteOutcome.NeedsScopedStoragePermission(listOf(item.uri))
                }
                if (!willWriteSidecar) {
                    return MetadataWriteOutcome.Failure(item.uri, err?.message ?: "Failed to write embedded EXIF")
                }
            } else {
                wroteEmbedded = true
            }
        }

        // 2. Companion .xmp sidecar write (for XMP-only fields like rating/label/keywords/city/state/country, videos, RAW, HEIC, or sidecar mode)
        val needsXmpSidecarForFields = newRating != current.rating || newLabel != current.label ||
            newKeywords != current.keywords || newCity != current.city ||
            newState != current.state || newCountry != current.country ||
            (patch.clearRating && current.rating != null) ||
            patch.rawXmpProperties.isNotEmpty()
        if (!onlySyncFileMtime && !skipSidecarWrite && !stripAll && (willWriteSidecar || needsXmpSidecarForFields || !wroteEmbedded)) {
            val dateIso = newDateMillis?.let { UnifiedMetadataExtractor.formatIsoUtc(it) }.orEmpty()
            val mergedCustomXmp = LinkedHashMap<String, String>()
            SidecarSyncManager.readSidecarXmp(context, item)?.second?.rawProperties?.let { existing ->
                existing.forEach { (k, v) ->
                    val lk = k.lowercase(Locale.ROOT)
                    if (lk.startsWith("emre:") || lk.startsWith("aux:") || lk.startsWith("photoshop:headline") ||
                        lk.startsWith("photoshop:credit") || lk.startsWith("photoshop:source")
                    ) {
                        mergedCustomXmp[k] = v
                    }
                }
            }
            patch.rawXmpProperties.forEach { (k, v) ->
                if (v.isNullOrBlank()) mergedCustomXmp.remove(k) else mergedCustomXmp[k] = v
            }
            val xmpXml = XmpCodec.serializeXmp(
                title = newTitle,
                description = newDescription,
                creator = newAuthor,
                copyright = newCopyright,
                keywords = newKeywords,
                rating = newRating,
                label = newLabel,
                dateCreatedIso = dateIso,
                latitude = newLat,
                longitude = newLon,
                altitudeMeters = newAlt,
                city = newCity,
                state = newState,
                country = newCountry,
                customProperties = mergedCustomXmp
            )
            val sidecarRes = SidecarSyncManager.writeSidecarXmp(context, item, xmpXml)
            if (sidecarRes.isSuccess) {
                wroteSidecar = true
            } else if (!wroteEmbedded) {
                return MetadataWriteOutcome.Failure(
                    item.uri,
                    sidecarRes.exceptionOrNull()?.message ?: "Could not write metadata or .xmp sidecar"
                )
            }
        }

        if (pendingUndoSnapshot != null && (wroteEmbedded || wroteSidecar)) {
            MetadataUndoStore.getInstance(context).recordSnapshots(
                listOf(pendingUndoSnapshot.copy(wroteEmbedded = wroteEmbedded))
            )
        }

        // 3. Sync MediaStore DATE_TAKEN & file mtime when capture date changed, stripped, or explicitly requested
        if (stripDates && newDateMillis == null) {
            syncMediaStoreDate(context, item, null)
        } else if (newDateMillis != null && (newDateMillis != current.captureDateMillis || patch.syncFileMtimeToExif)) {
            syncMediaStoreDate(context, item, newDateMillis)
        }

        // 4. Refresh caches (UnifiedMetadataStore, PhotoMapLocationCache, ExifMetadataCache) & notify UI
        val updated = current.copy(
            make = newMake,
            model = newModel,
            lens = newLens,
            software = newSoftware,
            orientation = newOrientation,
            iso = newIso,
            aperture = newAperture,
            shutterSeconds = newShutter,
            focalLengthMm = newFocalLength,
            focalLength35mm = newFocalLength35,
            exposureBiasEv = newExposureBias,
            title = newTitle,
            description = newDescription,
            author = newAuthor,
            copyright = newCopyright,
            rating = newRating,
            label = newLabel,
            keywords = newKeywords,
            captureDateMillis = newDateMillis,
            captureDateSource = when {
                newDateMillis == null -> MetadataSource.UNKNOWN
                wroteSidecar -> MetadataSource.XMP_SIDECAR
                else -> MetadataSource.EXIF_ORIGINAL
            },
            offsetTimeOriginal = newOffset,
            latitude = newLat,
            longitude = newLon,
            altitudeMeters = newAlt,
            gpsSource = if (newLat != null && newLon != null) {
                if (wroteEmbedded) MetadataSource.EXIF_ORIGINAL else MetadataSource.XMP_SIDECAR
            } else MetadataSource.UNKNOWN,
            city = newCity,
            state = newState,
            country = newCountry,
            hasSidecarXmp = current.hasSidecarXmp || wroteSidecar,
            hasXmp = if (stripAll || patch.stripNonExifSegments) false else (current.hasXmp || wroteSidecar)
        )
        UnifiedMetadataStore.getInstance(context).save(updated)
        PhotoMapLocationCache.getInstance(context).save(
            uri = item.uri,
            point = if (newLat != null && newLon != null) GeoPoint(newLat, newLon) else null,
            source = patch.gpsSource ?: PhotoMapLocationCache.SOURCE_EXIF,
            accuracyMeters = patch.gpsAccuracyMeters
        )
        ExifMetadataCache.getInstance(context).saveEntry(
            ExifMetadataCache.CachedExif(
                mediaUri = item.uri,
                make = updated.make,
                model = updated.model,
                lens = updated.lens,
                iso = updated.iso,
                aperture = updated.aperture,
                shutterSeconds = updated.shutterSeconds,
                focalLengthMm = updated.focalLengthMm,
                focalLength35mm = updated.focalLength35mm,
                flashFired = updated.flashFired,
                software = updated.software,
                whiteBalance = updated.whiteBalance,
                hasExif = updated.hasExif
            ),
            sizeBytes = item.sizeBytes,
            dateModifiedSeconds = System.currentTimeMillis() / 1000L
        )
        MetadataSyncEvents.notifyMutated(item.uri)

        return MetadataWriteOutcome.Success(
            mediaUri = item.uri,
            wroteEmbedded = wroteEmbedded,
            wroteSidecar = wroteSidecar,
            updatedMetadata = updated
        )
    }

    /**
     * Reverts all edits recorded under [batchId] in [MetadataUndoStore].
     */
    fun revertBatch(
        context: Context,
        batchId: String,
        mediaByUri: Map<String, MediaItem>
    ): Int {
        val undoStore = MetadataUndoStore.getInstance(context)
        val snapshots = undoStore.getSnapshotsForBatch(batchId)
        if (snapshots.isEmpty()) return 0

        var revertedCount = 0
        for (snap in snapshots) {
            val item = mediaByUri[snap.mediaUri] ?: continue
            // Restore or remove sidecar
            if (snap.hadSidecarXmp && snap.sidecarXmpPath.isNotBlank() && snap.previousSidecarXml != null) {
                runCatching { File(snap.sidecarXmpPath).writeText(snap.previousSidecarXml, Charsets.UTF_8) }
            } else if (!snap.hadSidecarXmp) {
                SidecarSyncManager.findExistingSidecarFile(item)?.let { runCatching { it.delete() } }
            }

            // If the original edit only wrote a sidecar (or never modified embedded bytes),
            // do not touch embedded JPEG bytes or override C2PA signatures on revert:
            // re-extract directly into UnifiedMetadataStore and dependent caches.
            val isSidecarOnlyRevert = !snap.wroteEmbedded || snap.writeMode == MetadataWriteMode.SIDECAR_ONLY
            if (isSidecarOnlyRevert) {
                val restored = UnifiedMetadataExtractor.extract(context, item, includeAllTags = false)
                UnifiedMetadataStore.getInstance(context).save(restored)
                PhotoMapLocationCache.getInstance(context).save(
                    item.uri,
                    if (restored.latitude != null && restored.longitude != null) {
                        GeoPoint(restored.latitude, restored.longitude)
                    } else null
                )
                ExifMetadataCache.getInstance(context).saveEntry(
                    ExifMetadataCache.CachedExif(
                        mediaUri = item.uri,
                        make = restored.make,
                        model = restored.model,
                        lens = restored.lens,
                        iso = restored.iso,
                        aperture = restored.aperture,
                        shutterSeconds = restored.shutterSeconds,
                        focalLengthMm = restored.focalLengthMm,
                        focalLength35mm = restored.focalLength35mm,
                        flashFired = restored.flashFired,
                        software = restored.software,
                        whiteBalance = restored.whiteBalance,
                        hasExif = restored.hasExif
                    ),
                    sizeBytes = item.sizeBytes,
                    dateModifiedSeconds = item.dateModifiedSeconds
                )
                MetadataSyncEvents.notifyMutated(item.uri)
                revertedCount++
                continue
            }

            val restorePatch = MetadataEditPatch(
                title = snap.title,
                description = snap.description,
                author = snap.author,
                copyright = snap.copyright,
                rating = snap.rating,
                clearRating = snap.rating == null,
                label = snap.label,
                keywordsReplace = snap.keywords,
                setCaptureDateMillis = snap.captureDateMillis,
                setTimezoneOffset = snap.offsetTimeOriginal,
                setLatitude = snap.latitude,
                setLongitude = snap.longitude,
                setAltitudeMeters = snap.altitudeMeters,
                clearGps = snap.latitude == null || snap.longitude == null,
                city = snap.city,
                state = snap.state,
                country = snap.country,
                writeMode = MetadataWriteMode.EMBEDDED_ONLY,
                allowC2paOverride = true
            )
            val outcome = applyEdit(context, item, restorePatch, recordUndo = false, skipSidecarWrite = true)
            if (outcome is MetadataWriteOutcome.Success) {
                revertedCount++
            }
        }
        if (revertedCount > 0) {
            undoStore.markBatchReverted(batchId)
        }
        return revertedCount
    }

    private fun resolveEffectiveWriteMode(
        context: Context,
        item: MediaItem,
        requested: MetadataWriteMode,
        current: UnifiedMediaMetadata
    ): MetadataWriteMode {
        val mode = if (requested == MetadataWriteMode.AUTO) {
            SidecarSyncManager.getDefaultWriteMode(context)
        } else {
            requested
        }
        if (mode != MetadataWriteMode.AUTO) return mode
        return when {
            item.isVideo -> MetadataWriteMode.SIDECAR_ONLY
            !supportsLosslessEmbeddedWrite(item) -> MetadataWriteMode.SIDECAR_ONLY
            current.c2pa.present -> MetadataWriteMode.SIDECAR_ONLY
            SidecarSyncManager.isAutoSidecarEnabled(context) -> MetadataWriteMode.BOTH
            else -> MetadataWriteMode.EMBEDDED_ONLY
        }
    }

    private val STRIP_GPS_TAGS = listOf(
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

    private val STRIP_CAMERA_TAGS = listOf(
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

    private val STRIP_DATE_TAGS = listOf(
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

    private val STRIP_EXPOSURE_TAGS = listOf(
        ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
        ExifInterface.TAG_F_NUMBER,
        ExifInterface.TAG_EXPOSURE_TIME,
        ExifInterface.TAG_FOCAL_LENGTH,
        ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM,
        ExifInterface.TAG_EXPOSURE_BIAS_VALUE,
        ExifInterface.TAG_METERING_MODE,
        ExifInterface.TAG_EXPOSURE_PROGRAM,
        ExifInterface.TAG_FLASH,
        ExifInterface.TAG_WHITE_BALANCE,
        ExifInterface.TAG_JPEG_INTERCHANGE_FORMAT,
        ExifInterface.TAG_JPEG_INTERCHANGE_FORMAT_LENGTH,
        ExifInterface.TAG_THUMBNAIL_IMAGE_LENGTH,
        ExifInterface.TAG_THUMBNAIL_IMAGE_WIDTH,
        ExifInterface.TAG_THUMBNAIL_ORIENTATION,
        ExifInterface.TAG_XMP
    )

    private fun writeEmbeddedExif(
        context: Context,
        item: MediaItem,
        title: String,
        description: String,
        author: String,
        copyright: String,
        captureDateMillis: Long?,
        offsetTime: String,
        latitude: Double?,
        longitude: Double?,
        altitudeMeters: Double?,
        clearGps: Boolean,
        patch: MetadataEditPatch
    ): Result<Unit> = runCatching {
        val uri = Uri.parse(item.uri)
        val directFile = resolveDirectWritableFile(item)
        if (directFile != null && directFile.canWrite()) {
            val exif = ExifInterface(directFile.absolutePath)
            applyExifAttributes(
                exif, title, description, author, copyright,
                captureDateMillis, offsetTime, latitude, longitude, altitudeMeters, clearGps, patch
            )
            exif.saveAttributes()
            if (patch.stripAllMetadata || patch.stripNonExifSegments) {
                stripNonExifSegmentsInPlace(directFile, item.name, patch.preserveCopyrightOnStrip)
            }
        } else {
            val pfd = context.contentResolver.openFileDescriptor(uri, "rw")
                ?: throw SecurityException("Cannot open writable descriptor for ${item.name}")
            pfd.use {
                val e = ExifInterface(it.fileDescriptor)
                applyExifAttributes(
                    e, title, description, author, copyright,
                    captureDateMillis, offsetTime, latitude, longitude, altitudeMeters, clearGps, patch
                )
                e.saveAttributes()
            }
        }
    }

    private fun stripNonExifSegmentsInPlace(file: File, fileName: String, preserveCopyright: Boolean) {
        runCatching {
            val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
            val original = file.readBytes()
            val stripped = when (ext) {
                "jpg", "jpeg" -> MetadataPrivacyScrubber.stripJpegNonExifMetadataBytes(original)
                "png" -> MetadataPrivacyScrubber.stripPngTextMetadataBytes(original, preserveCopyright)
                "webp" -> MetadataPrivacyScrubber.stripWebpXmpChunkBytes(original)
                else -> null
            }
            if (stripped != null) {
                file.writeBytes(stripped)
            }
        }
    }

    private fun applyExifAttributes(
        exif: ExifInterface,
        title: String,
        description: String,
        author: String,
        copyright: String,
        captureDateMillis: Long?,
        offsetTime: String,
        latitude: Double?,
        longitude: Double?,
        altitudeMeters: Double?,
        clearGps: Boolean,
        patch: MetadataEditPatch
    ) {
        val preservedOrientation = if (patch.stripAllMetadata && patch.preserveOrientationOnStrip) {
            exif.getAttribute(ExifInterface.TAG_ORIENTATION)
        } else null
        val preservedCopyright = if (patch.stripAllMetadata && patch.preserveCopyrightOnStrip) {
            exif.getAttribute(ExifInterface.TAG_COPYRIGHT)
        } else null

        if (patch.stripAllMetadata) {
            STRIP_GPS_TAGS.forEach { exif.setAttribute(it, null) }
            STRIP_CAMERA_TAGS.forEach { exif.setAttribute(it, null) }
            STRIP_DATE_TAGS.forEach { exif.setAttribute(it, null) }
            STRIP_EXPOSURE_TAGS.forEach { exif.setAttribute(it, null) }
            exif.setAttribute("DocumentName", null)
            exif.setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, null)
            exif.setAttribute(ExifInterface.TAG_COPYRIGHT, null)
            if (!preservedOrientation.isNullOrBlank()) {
                exif.setAttribute(ExifInterface.TAG_ORIENTATION, preservedOrientation)
            }
            if (!preservedCopyright.isNullOrBlank()) {
                exif.setAttribute(ExifInterface.TAG_COPYRIGHT, preservedCopyright)
            }
        } else {
            if (patch.stripCameraIdentifiers) {
                STRIP_CAMERA_TAGS.forEach { exif.setAttribute(it, null) }
            }
            if (patch.stripDates) {
                STRIP_DATE_TAGS.forEach { exif.setAttribute(it, null) }
            }
        }

        if (!patch.stripAllMetadata || patch.title != null) {
            exif.setAttribute("DocumentName", title.takeIf { it.isNotBlank() })
        }
        if (!patch.stripAllMetadata || patch.description != null) {
            exif.setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, description.takeIf { it.isNotBlank() })
        }
        if ((!patch.stripAllMetadata && !patch.stripCameraIdentifiers) || patch.author != null) {
            exif.setAttribute(ExifInterface.TAG_ARTIST, author.takeIf { it.isNotBlank() })
        }
        if (!patch.stripAllMetadata || patch.copyright != null) {
            exif.setAttribute(ExifInterface.TAG_COPYRIGHT, copyright.takeIf { it.isNotBlank() })
        }

        // Camera, lens, exposure & technical fields
        patch.make?.let { exif.setAttribute(ExifInterface.TAG_MAKE, it.takeIf { s -> s.isNotBlank() }) }
        patch.model?.let { exif.setAttribute(ExifInterface.TAG_MODEL, it.takeIf { s -> s.isNotBlank() }) }
        patch.lensMake?.let { exif.setAttribute(ExifInterface.TAG_LENS_MAKE, it.takeIf { s -> s.isNotBlank() }) }
        patch.lensModel?.let { exif.setAttribute(ExifInterface.TAG_LENS_MODEL, it.takeIf { s -> s.isNotBlank() }) }
        patch.software?.let { exif.setAttribute(ExifInterface.TAG_SOFTWARE, it.takeIf { s -> s.isNotBlank() }) }
        patch.userComment?.let { exif.setAttribute(ExifInterface.TAG_USER_COMMENT, it.takeIf { s -> s.isNotBlank() }) }
        patch.cameraOwner?.let { exif.setAttribute(ExifInterface.TAG_CAMERA_OWNER_NAME, it.takeIf { s -> s.isNotBlank() }) }
        patch.orientation?.let { exif.setAttribute(ExifInterface.TAG_ORIENTATION, it.coerceIn(1, 8).toString()) }
        patch.iso?.let { exif.setAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, it.coerceAtLeast(1).toString()) }
        patch.aperture?.let {
            if (it.isFinite() && it > 0.0) {
                exif.setAttribute(ExifInterface.TAG_F_NUMBER, String.format(Locale.US, "%.2f", it))
            }
        }
        patch.shutterSeconds?.let {
            if (it.isFinite() && it > 0.0) {
                exif.setAttribute(ExifInterface.TAG_EXPOSURE_TIME, String.format(Locale.US, "%.6f", it))
            }
        }
        patch.focalLengthMm?.let {
            if (it.isFinite() && it > 0.0) {
                exif.setAttribute(ExifInterface.TAG_FOCAL_LENGTH, "${(it * 100.0).toLong()}/100")
            }
        }
        patch.focalLength35mm?.let {
            if (it > 0) {
                exif.setAttribute(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, it.toString())
            }
        }
        patch.exposureBiasEv?.let {
            if (it.isFinite()) {
                exif.setAttribute(ExifInterface.TAG_EXPOSURE_BIAS_VALUE, String.format(Locale.US, "%.2f", it))
            }
        }

        if (captureDateMillis != null && captureDateMillis > 0L) {
            val fmt = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).apply {
                timeZone = if (offsetTime.isNotBlank()) TimeZone.getTimeZone("GMT$offsetTime") else TimeZone.getDefault()
            }
            val formatted = fmt.format(Date(captureDateMillis))
            exif.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, formatted)
            exif.setAttribute(ExifInterface.TAG_DATETIME_DIGITIZED, formatted)
            exif.setAttribute(ExifInterface.TAG_DATETIME, formatted)
        }
        if (offsetTime.isNotBlank()) {
            exif.setAttribute("OffsetTimeOriginal", offsetTime)
            exif.setAttribute("OffsetTimeDigitized", offsetTime)
            exif.setAttribute("OffsetTime", offsetTime)
        }

        if (clearGps) {
            STRIP_GPS_TAGS.forEach { exif.setAttribute(it, null) }
        } else if (latitude != null && longitude != null) {
            exif.setLatLong(latitude, longitude)
            if (altitudeMeters != null && altitudeMeters.isFinite()) {
                exif.setAltitude(altitudeMeters)
            }
            patch.gpsAccuracyMeters?.takeIf { it.isFinite() && it > 0.0 }?.let { acc ->
                val num = kotlin.math.round(acc * 10.0).toLong().coerceAtLeast(1L)
                exif.setAttribute(ExifInterface.TAG_GPS_H_POSITIONING_ERROR, "$num/10")
            }
            patch.gpsSource?.takeIf { it.isNotBlank() }?.let { srcTag ->
                val procMethod = if (srcTag.startsWith("estimated")) "ESTIMATED" else srcTag.uppercase(Locale.US)
                exif.setAttribute(ExifInterface.TAG_GPS_PROCESSING_METHOD, procMethod)
            }
        }

        // Apply arbitrary ExifTool raw EXIF tag overrides last so explicit raw tags win
        for ((tagKey, rawValue) in patch.rawExifTags) {
            val cleanKey = tagKey.trim()
            if (cleanKey.isNotEmpty()) {
                exif.setAttribute(cleanKey, rawValue?.takeIf { it.isNotEmpty() })
            }
        }
    }

    private fun syncMediaStoreDate(context: Context, item: MediaItem, captureDateMillis: Long?) {
        runCatching {
            val cv = ContentValues().apply {
                if (captureDateMillis != null) {
                    put(MediaStore.MediaColumns.DATE_TAKEN, captureDateMillis)
                } else {
                    putNull(MediaStore.MediaColumns.DATE_TAKEN)
                }
            }
            context.contentResolver.update(Uri.parse(item.uri), cv, null, null)
        }
        if (captureDateMillis != null) {
            runCatching {
                resolveDirectWritableFile(item)?.setLastModified(captureDateMillis)
            }
        }
    }

    private fun resolveDirectWritableFile(item: MediaItem): File? {
        if (!hasAllFilesAccess() || item.relativePath.isBlank() || item.name.isBlank()) return null
        val root = runCatching { Environment.getExternalStorageDirectory() }.getOrNull() ?: File("/storage/emulated/0")
        val f = File(File(root, item.relativePath.trim().trimStart('/')), item.name)
        return f.takeIf { it.isFile && it.canWrite() }
    }

    private fun hasAllFilesAccess(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager()

    fun summarizePatch(patch: MetadataEditPatch): String {
        val parts = ArrayList<String>()
        if (patch.stripAllMetadata) parts.add("Strip all metadata")
        if (patch.stripCameraIdentifiers && !patch.stripAllMetadata) parts.add("Strip camera IDs")
        if (patch.stripDates && !patch.stripAllMetadata) parts.add("Strip dates")
        if (patch.stripNonExifSegments && !patch.stripAllMetadata) parts.add("Strip XMP/IPTC")
        if (patch.setCaptureDateMillis != null) parts.add("Set date")
        if (patch.syncExifFromFileMtime) parts.add("EXIF date ← file time")
        if (patch.syncFileMtimeToExif) parts.add("File time ← EXIF date")
        if (patch.shiftCaptureDateMillis != null && patch.shiftCaptureDateMillis != 0L) {
            val mins = abs(patch.shiftCaptureDateMillis) / 60_000L
            val sign = if (patch.shiftCaptureDateMillis > 0) "+" else "-"
            parts.add("Shift time $sign${mins}m")
        }
        if (patch.setTimezoneOffset != null) parts.add("Timezone ${patch.setTimezoneOffset}")
        if (patch.clearGps && !patch.stripAllMetadata) parts.add("Strip GPS")
        else if (patch.setLatitude != null && patch.setLongitude != null) parts.add("Set GPS")
        if (patch.title != null) parts.add("Title")
        if (patch.description != null) parts.add("Description")
        if (patch.author != null) parts.add("Author")
        if (patch.copyright != null) parts.add("Copyright")
        if (patch.rating != null || patch.clearRating) parts.add("Rating")
        if (patch.label != null) parts.add("Label")
        if (patch.keywordsAdd.isNotEmpty() || patch.keywordsRemove.isNotEmpty() || patch.keywordsReplace != null) {
            parts.add("Keywords")
        }
        if (patch.make != null || patch.model != null || patch.lensModel != null) parts.add("Camera/Lens")
        if (patch.iso != null || patch.aperture != null || patch.shutterSeconds != null || patch.focalLengthMm != null) {
            parts.add("Exposure")
        }
        if (patch.orientation != null) parts.add("Orientation")
        if (patch.software != null) parts.add("Software")
        if (patch.rawExifTags.isNotEmpty()) parts.add("${patch.rawExifTags.size} EXIF tag(s)")
        if (patch.rawXmpProperties.isNotEmpty()) parts.add("${patch.rawXmpProperties.size} XMP tag(s)")
        return parts.joinToString(", ").ifBlank { "Metadata edit" }
    }
}
