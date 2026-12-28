package com.amresalehin.emre.metadata

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Selectable metadata groups for Aves-style selective Copy / Paste between photos.
 */
enum class MetadataCopyGroup(
    val label: String,
    val description: String,
    val defaultSelected: Boolean
) {
    LOCATION(
        label = "Location & GPS",
        description = "GPS coordinates, altitude, city, state, country",
        defaultSelected = true
    ),
    DATE_TIME(
        label = "Date & Time",
        description = "Capture date/time and timezone offset",
        defaultSelected = true
    ),
    DESCRIPTION(
        label = "Title & Description",
        description = "Title, caption/description, rating, label",
        defaultSelected = true
    ),
    KEYWORDS(
        label = "Keywords & Tags",
        description = "XMP and IPTC keywords",
        defaultSelected = true
    ),
    AUTHOR_COPYRIGHT(
        label = "Author & Copyright",
        description = "Creator/author and copyright notice",
        defaultSelected = true
    ),
    CAMERA_EXIF(
        label = "Camera & Exposure",
        description = "Camera make/model, lens, ISO, aperture, shutter, focal length",
        defaultSelected = false
    )
}

/**
 * Snapshot of a source photo's metadata stored on [MetadataClipboard].
 */
data class CopiedMetadataSnapshot(
    val sourceUri: String,
    val sourceName: String,
    val metadata: UnifiedMediaMetadata,
    val copiedAtMillis: Long = System.currentTimeMillis()
) {
    fun hasGroup(group: MetadataCopyGroup): Boolean = when (group) {
        MetadataCopyGroup.LOCATION ->
            metadata.hasGps ||
                metadata.city.isNotBlank() ||
                metadata.state.isNotBlank() ||
                metadata.country.isNotBlank()

        MetadataCopyGroup.DATE_TIME ->
            metadata.captureDateMillis != null || metadata.offsetTimeOriginal.isNotBlank()

        MetadataCopyGroup.DESCRIPTION ->
            metadata.title.isNotBlank() ||
                metadata.description.isNotBlank() ||
                metadata.rating != null ||
                metadata.label.isNotBlank()

        MetadataCopyGroup.KEYWORDS ->
            metadata.keywords.any { it.isNotBlank() }

        MetadataCopyGroup.AUTHOR_COPYRIGHT ->
            metadata.author.isNotBlank() || metadata.copyright.isNotBlank()

        MetadataCopyGroup.CAMERA_EXIF ->
            metadata.make.isNotBlank() ||
                metadata.model.isNotBlank() ||
                metadata.lens.isNotBlank() ||
                metadata.software.isNotBlank() ||
                metadata.iso != null ||
                metadata.aperture != null ||
                metadata.shutterSeconds != null ||
                metadata.focalLengthMm != null ||
                metadata.focalLength35mm != null ||
                metadata.exposureBiasEv != null
    }

    fun availableGroups(): List<MetadataCopyGroup> =
        MetadataCopyGroup.entries.filter(::hasGroup)

    fun defaultSelectedGroups(): Set<MetadataCopyGroup> {
        val available = availableGroups()
        val defaults = available.filter { it.defaultSelected }.toSet()
        return defaults.ifEmpty { available.toSet() }
    }

    fun groupPreview(group: MetadataCopyGroup): String = when (group) {
        MetadataCopyGroup.LOCATION -> {
            val parts = mutableListOf<String>()
            if (metadata.hasGps) {
                parts += String.format(Locale.US, "%.4f, %.4f", metadata.latitude, metadata.longitude)
            }
            val place = listOf(metadata.city, metadata.state, metadata.country)
                .filter { it.isNotBlank() }
                .joinToString(", ")
            if (place.isNotBlank()) parts += place
            parts.joinToString(" · ")
        }

        MetadataCopyGroup.DATE_TIME -> {
            val parts = mutableListOf<String>()
            metadata.captureDateMillis?.let { ms ->
                val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
                parts += fmt.format(Date(ms))
            }
            if (metadata.offsetTimeOriginal.isNotBlank()) {
                parts += metadata.offsetTimeOriginal.trim()
            }
            parts.joinToString(" ")
        }

        MetadataCopyGroup.DESCRIPTION -> {
            val parts = mutableListOf<String>()
            if (metadata.title.isNotBlank()) parts += metadata.title.trim()
            if (metadata.description.isNotBlank()) parts += metadata.description.trim().take(60)
            metadata.rating?.let { r -> parts += "${r}★" }
            if (metadata.label.isNotBlank()) parts += metadata.label.trim()
            parts.joinToString(" · ")
        }

        MetadataCopyGroup.KEYWORDS -> {
            val clean = metadata.keywords.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            val sample = clean.take(4).joinToString(", ")
            val extra = if (clean.size > 4) " (+${clean.size - 4})" else ""
            "$sample$extra"
        }

        MetadataCopyGroup.AUTHOR_COPYRIGHT -> {
            listOf(metadata.author.trim(), metadata.copyright.trim())
                .filter { it.isNotEmpty() }
                .joinToString(" · ")
        }

        MetadataCopyGroup.CAMERA_EXIF -> {
            val parts = mutableListOf<String>()
            if (metadata.cameraDisplayName.isNotBlank()) parts += metadata.cameraDisplayName.trim()
            if (metadata.lens.isNotBlank()) parts += metadata.lens.trim()
            metadata.focalLengthMm?.let { parts += "${it.toInt()}mm" }
            metadata.aperture?.let { parts += String.format(Locale.US, "f/%.1f", it) }
            metadata.iso?.let { parts += "ISO $it" }
            parts.joinToString(" · ")
        }
    }

    /**
     * Builds a selective [MetadataEditPatch] containing only the requested [selectedGroups].
     * Unselected groups remain `null` so target fields are left untouched.
     */
    fun toEditPatch(
        selectedGroups: Set<MetadataCopyGroup>,
        replaceKeywords: Boolean = false,
        writeMode: MetadataWriteMode = MetadataWriteMode.AUTO,
        allowC2paOverride: Boolean = false
    ): MetadataEditPatch {
        val copyLoc = MetadataCopyGroup.LOCATION in selectedGroups
        val copyDate = MetadataCopyGroup.DATE_TIME in selectedGroups
        val copyDesc = MetadataCopyGroup.DESCRIPTION in selectedGroups
        val copyKeywords = MetadataCopyGroup.KEYWORDS in selectedGroups
        val copyAuthor = MetadataCopyGroup.AUTHOR_COPYRIGHT in selectedGroups
        val copyCamera = MetadataCopyGroup.CAMERA_EXIF in selectedGroups

        val cleanKeywords = if (copyKeywords) {
            metadata.keywords.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        } else {
            emptyList()
        }

        return MetadataEditPatch(
            title = if (copyDesc && metadata.title.isNotBlank()) metadata.title else null,
            description = if (copyDesc && metadata.description.isNotBlank()) metadata.description else null,
            rating = if (copyDesc) metadata.rating else null,
            label = if (copyDesc && metadata.label.isNotBlank()) metadata.label else null,
            author = if (copyAuthor && metadata.author.isNotBlank()) metadata.author else null,
            copyright = if (copyAuthor && metadata.copyright.isNotBlank()) metadata.copyright else null,
            keywordsAdd = if (copyKeywords && !replaceKeywords) cleanKeywords else emptyList(),
            keywordsReplace = if (copyKeywords && replaceKeywords && cleanKeywords.isNotEmpty()) cleanKeywords else null,
            setCaptureDateMillis = if (copyDate) metadata.captureDateMillis else null,
            setTimezoneOffset = if (copyDate && metadata.offsetTimeOriginal.isNotBlank()) metadata.offsetTimeOriginal else null,
            setLatitude = if (copyLoc && metadata.hasGps) metadata.latitude else null,
            setLongitude = if (copyLoc && metadata.hasGps) metadata.longitude else null,
            setAltitudeMeters = if (copyLoc && metadata.hasGps) metadata.altitudeMeters else null,
            gpsSource = if (copyLoc && metadata.hasGps) "copied_from_photo" else null,
            city = if (copyLoc && metadata.city.isNotBlank()) metadata.city else null,
            state = if (copyLoc && metadata.state.isNotBlank()) metadata.state else null,
            country = if (copyLoc && metadata.country.isNotBlank()) metadata.country else null,
            make = if (copyCamera && metadata.make.isNotBlank()) metadata.make else null,
            model = if (copyCamera && metadata.model.isNotBlank()) metadata.model else null,
            lensModel = if (copyCamera && metadata.lens.isNotBlank()) metadata.lens else null,
            software = if (copyCamera && metadata.software.isNotBlank()) metadata.software else null,
            iso = if (copyCamera) metadata.iso else null,
            aperture = if (copyCamera) metadata.aperture else null,
            shutterSeconds = if (copyCamera) metadata.shutterSeconds else null,
            focalLengthMm = if (copyCamera) metadata.focalLengthMm else null,
            focalLength35mm = if (copyCamera) metadata.focalLength35mm else null,
            exposureBiasEv = if (copyCamera) metadata.exposureBiasEv else null,
            writeMode = writeMode,
            allowC2paOverride = allowC2paOverride
        )
    }
}

/**
 * In-memory reactive metadata clipboard for copying & selectively pasting EXIF/XMP/IPTC/GPS
 * metadata between photos (Aves Gallery style).
 */
object MetadataClipboard {
    private val _snapshot = MutableStateFlow<CopiedMetadataSnapshot?>(null)
    val snapshot: StateFlow<CopiedMetadataSnapshot?> = _snapshot.asStateFlow()

    fun copy(sourceUri: String, sourceName: String, metadata: UnifiedMediaMetadata): CopiedMetadataSnapshot {
        val next = CopiedMetadataSnapshot(
            sourceUri = sourceUri,
            sourceName = sourceName,
            metadata = metadata
        )
        _snapshot.value = next
        return next
    }

    fun clear() {
        _snapshot.value = null
    }

    fun hasClipboard(): Boolean = _snapshot.value != null
}
