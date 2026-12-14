package com.amresalehin.emregallery.metadata

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import com.amresalehin.emregallery.data.ExifMetadataCache
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.data.PhotoMapLocationCache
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

        // Compute target merged values
        val newTitle = patch.title ?: current.title
        val newDescription = patch.description ?: current.description
        val newAuthor = patch.author ?: current.author
        val newCopyright = patch.copyright ?: current.copyright
        val newRating = when {
            patch.clearRating -> null
            patch.rating != null -> patch.rating.coerceIn(0, 5)
            else -> current.rating
        }
        val newLabel = patch.label ?: current.label
        val newKeywords = when {
            patch.keywordsReplace != null -> patch.keywordsReplace.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            else -> {
                val set = LinkedHashSet(current.keywords)
                patch.keywordsRemove.forEach { rem -> set.removeAll { it.equals(rem.trim(), ignoreCase = true) } }
                patch.keywordsAdd.map { it.trim() }.filter { it.isNotEmpty() }.forEach { set.add(it) }
                set.toList()
            }
        }
        val newCity = patch.city ?: current.city
        val newState = patch.state ?: current.state
        val newCountry = patch.country ?: current.country

        val baseDate = current.captureDateMillis
            ?: item.dateTakenMillis.takeIf { it > 0L }
            ?: (item.dateModifiedSeconds * 1000L).takeIf { it > 0L }
        val newDateMillis: Long? = when {
            patch.setCaptureDateMillis != null -> patch.setCaptureDateMillis
            patch.shiftCaptureDateMillis != null && patch.shiftCaptureDateMillis != 0L ->
                baseDate?.plus(patch.shiftCaptureDateMillis)
            else -> current.captureDateMillis
        }
        val newOffset = patch.setTimezoneOffset ?: current.offsetTimeOriginal

        val newLat: Double? = when {
            patch.clearGps -> null
            patch.setLatitude != null && patch.setLongitude != null -> patch.setLatitude
            else -> current.latitude
        }
        val newLon: Double? = when {
            patch.clearGps -> null
            patch.setLatitude != null && patch.setLongitude != null -> patch.setLongitude
            else -> current.longitude
        }
        val newAlt: Double? = when {
            patch.clearGps -> null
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
        if (willWriteEmbedded && supportsLosslessEmbeddedWrite(item)) {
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
                clearGps = patch.clearGps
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
            (patch.clearRating && current.rating != null)
        if (!skipSidecarWrite && (willWriteSidecar || needsXmpSidecarForFields || !wroteEmbedded)) {
            val dateIso = newDateMillis?.let { UnifiedMetadataExtractor.formatIsoUtc(it) }.orEmpty()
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
                country = newCountry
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

        // 3. Sync MediaStore DATE_TAKEN & file mtime when capture date changed
        if (newDateMillis != null && newDateMillis != current.captureDateMillis) {
            syncMediaStoreDate(context, item, newDateMillis)
        }

        // 4. Refresh caches (UnifiedMetadataStore, PhotoMapLocationCache, ExifMetadataCache) & notify UI
        val updated = current.copy(
            title = newTitle,
            description = newDescription,
            author = newAuthor,
            copyright = newCopyright,
            rating = newRating,
            label = newLabel,
            keywords = newKeywords,
            captureDateMillis = newDateMillis,
            captureDateSource = if (wroteSidecar) MetadataSource.XMP_SIDECAR else MetadataSource.EXIF_ORIGINAL,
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
            hasXmp = current.hasXmp || wroteSidecar
        )
        UnifiedMetadataStore.getInstance(context).save(updated)
        PhotoMapLocationCache.getInstance(context).save(
            item.uri,
            if (newLat != null && newLon != null) GeoPoint(newLat, newLon) else null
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
        clearGps: Boolean
    ): Result<Unit> = runCatching {
        val uri = Uri.parse(item.uri)
        val directFile = resolveDirectWritableFile(item)
        val exif = if (directFile != null && directFile.canWrite()) {
            ExifInterface(directFile.absolutePath)
        } else {
            val pfd = context.contentResolver.openFileDescriptor(uri, "rw")
                ?: throw SecurityException("Cannot open writable descriptor for ${item.name}")
            pfd.use {
                val e = ExifInterface(it.fileDescriptor)
                applyExifAttributes(
                    e, title, description, author, copyright,
                    captureDateMillis, offsetTime, latitude, longitude, altitudeMeters, clearGps
                )
                e.saveAttributes()
                return@runCatching
            }
        }
        applyExifAttributes(
            exif, title, description, author, copyright,
            captureDateMillis, offsetTime, latitude, longitude, altitudeMeters, clearGps
        )
        exif.saveAttributes()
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
        clearGps: Boolean
    ) {
        exif.setAttribute("DocumentName", title.takeIf { it.isNotBlank() })
        exif.setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, description.takeIf { it.isNotBlank() })
        exif.setAttribute(ExifInterface.TAG_ARTIST, author.takeIf { it.isNotBlank() })
        exif.setAttribute(ExifInterface.TAG_COPYRIGHT, copyright.takeIf { it.isNotBlank() })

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
            exif.setAttribute(ExifInterface.TAG_GPS_LATITUDE, null)
            exif.setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, null)
            exif.setAttribute(ExifInterface.TAG_GPS_LONGITUDE, null)
            exif.setAttribute(ExifInterface.TAG_GPS_LONGITUDE_REF, null)
            exif.setAttribute(ExifInterface.TAG_GPS_ALTITUDE, null)
            exif.setAttribute(ExifInterface.TAG_GPS_ALTITUDE_REF, null)
        } else if (latitude != null && longitude != null) {
            exif.setLatLong(latitude, longitude)
            if (altitudeMeters != null && altitudeMeters.isFinite()) {
                exif.setAltitude(altitudeMeters)
            }
        }
    }

    private fun syncMediaStoreDate(context: Context, item: MediaItem, captureDateMillis: Long) {
        runCatching {
            val cv = ContentValues().apply {
                put(MediaStore.MediaColumns.DATE_TAKEN, captureDateMillis)
            }
            context.contentResolver.update(Uri.parse(item.uri), cv, null, null)
        }
        runCatching {
            resolveDirectWritableFile(item)?.setLastModified(captureDateMillis)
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
        if (patch.setCaptureDateMillis != null) parts.add("Set date")
        if (patch.shiftCaptureDateMillis != null && patch.shiftCaptureDateMillis != 0L) {
            val mins = abs(patch.shiftCaptureDateMillis) / 60_000L
            val sign = if (patch.shiftCaptureDateMillis > 0) "+" else "-"
            parts.add("Shift time $sign${mins}m")
        }
        if (patch.setTimezoneOffset != null) parts.add("Timezone ${patch.setTimezoneOffset}")
        if (patch.clearGps) parts.add("Strip GPS")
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
        return parts.joinToString(", ").ifBlank { "Metadata edit" }
    }
}
