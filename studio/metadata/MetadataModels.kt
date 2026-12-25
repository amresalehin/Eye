package com.amresalehin.emregallery.studio.metadata

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Authoritative origin of a resolved metadata field, ordered by default trust precedence.
 */
enum class MetadataSource(val displayName: String, val priority: Int) {
    XMP_SIDECAR("XMP Sidecar", 1),
    EMBEDDED_XMP("Embedded XMP", 2),
    EXIF_ORIGINAL("EXIF", 3),
    IPTC_IIM("IPTC IIM", 4),
    TAKEOUT_JSON("Google Takeout JSON", 5),
    CONTAINER_ATOM("Video Container", 6),
    MEDIASTORE("Android MediaStore", 7),
    FILENAME("Filename", 8),
    FILE_MTIME("File Modified Time", 9),
    FILE_ADDED("Date Added", 10),
    APP_OVERRIDE("Emre App Override", 0),
    UNKNOWN("Unknown", 99);

    companion object {
        fun fromNameOrUnknown(name: String?): MetadataSource =
            entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: UNKNOWN
    }
}

enum class MetadataNamespace(val displayName: String) {
    FILE("File & Format"),
    EXIF("EXIF Camera"),
    GPS("GPS & Location"),
    XMP("XMP"),
    IPTC("IPTC IIM"),
    MAKER_NOTES("MakerNotes"),
    VIDEO("Video Stream"),
    AUDIO("Audio Stream"),
    CONTAINER("Container & Chapters"),
    C2PA("C2PA Content Credentials"),
    SIDECAR("Sidecars"),
    COMPUTATIONAL("Computational Photo"),
    PROVENANCE("Provenance & Conflicts")
}

data class MetadataConflict(
    val fieldName: String,
    val primarySource: MetadataSource,
    val primaryValue: String,
    val conflictingSource: MetadataSource,
    val conflictingValue: String
)

data class MetadataTagEntry(
    val namespace: MetadataNamespace,
    val key: String,
    val displayName: String,
    val rawValue: String,
    val formattedValue: String = rawValue,
    val source: MetadataSource = MetadataSource.UNKNOWN,
    val editable: Boolean = false
)

data class C2paAction(
    val action: String,
    val softwareAgent: String = "",
    val whenTimestamp: String = "",
    val digitalSourceType: String = ""
)

enum class C2paVerificationStatus(val label: String) {
    ABSENT("No C2PA"),
    PRESENT_UNVERIFIED("Credentials Present"),
    SIGNED_STRUCTURE_VALID("Manifest Intact"),
    TAMPER_WARNING("Modified After Signing"),
    PARSE_ERROR("Unreadable Manifest")
}

data class C2paManifestInfo(
    val present: Boolean = false,
    val claimGenerator: String = "",
    val title: String = "",
    val format: String = "",
    val instanceId: String = "",
    val actions: List<C2paAction> = emptyList(),
    val aiGenerated: Boolean = false,
    val aiTrainingDisallowed: Boolean = false,
    val digitalSourceType: String = "",
    val signerName: String = "",
    val issuerName: String = "",
    val manifestCount: Int = 0,
    val verificationStatus: C2paVerificationStatus = C2paVerificationStatus.ABSENT,
    val rawAssertions: List<String> = emptyList()
)

data class VideoChapter(
    val title: String,
    val startMs: Long,
    val endMs: Long? = null
)

data class VideoStreamMetadata(
    val videoCodec: String = "",
    val videoProfile: String = "",
    val width: Int = 0,
    val height: Int = 0,
    val frameRate: Double? = null,
    val captureFrameRate: Double? = null,
    val isVariableFrameRate: Boolean = false,
    val bitrateBps: Long? = null,
    val hdrFormat: String = "", // e.g. "HDR10", "HLG", "Dolby Vision", "SDR"
    val colorStandard: String = "",
    val colorTransfer: String = "",
    val colorRange: String = "",
    val bitDepth: Int? = null,
    val rotationDegrees: Int? = null,
    val audioCodec: String = "",
    val audioChannels: Int? = null,
    val audioSampleRateHz: Int? = null,
    val audioBitrateBps: Long? = null,
    val audioLanguage: String = "",
    val containerFormat: String = "",
    val trackCount: Int? = null,
    val durationMs: Long? = null,
    val chapters: List<VideoChapter> = emptyList(),
    val quickTimeMake: String = "",
    val quickTimeModel: String = "",
    val quickTimeSoftware: String = "",
    val creationTimeIso: String = "",
    val iso6709Latitude: Double? = null,
    val iso6709Longitude: Double? = null,
    val iso6709AltitudeMeters: Double? = null
) {
    val isHdr: Boolean
        get() = hdrFormat.isNotBlank() && !hdrFormat.equals("SDR", ignoreCase = true)
}

data class ComputationalPhotoFlags(
    val isMotionPhoto: Boolean = false,
    val motionPhotoOffsetBytes: Long? = null,
    val isUltraHdr: Boolean = false,
    val hasDepthMap: Boolean = false,
    val isBurst: Boolean = false,
    val burstId: String = "",
    val isPanorama: Boolean = false,
    val isLivePhoto: Boolean = false,
    val hasRawCompanion: Boolean = false
)

data class XmpFaceRegion(
    val name: String,
    val centerX: Float,
    val centerY: Float,
    val width: Float,
    val height: Float
)

data class XmpMetadata(
    val present: Boolean = false,
    val title: String = "",
    val description: String = "",
    val creator: String = "",
    val copyright: String = "",
    val keywords: List<String> = emptyList(),
    val rating: Int? = null,
    val label: String = "",
    val dateCreatedIso: String = "",
    val createDateIso: String = "",
    val modifyDateIso: String = "",
    val city: String = "",
    val state: String = "",
    val country: String = "",
    val sublocation: String = "",
    val lens: String = "",
    val software: String = "",
    val faceRegions: List<XmpFaceRegion> = emptyList(),
    val rawProperties: Map<String, String> = emptyMap()
)

data class IptcMetadata(
    val present: Boolean = false,
    val objectName: String = "",
    val headline: String = "",
    val caption: String = "",
    val byline: String = "",
    val credit: String = "",
    val source: String = "",
    val copyrightNotice: String = "",
    val keywords: List<String> = emptyList(),
    val city: String = "",
    val provinceState: String = "",
    val country: String = "",
    val sublocation: String = "",
    val dateCreated: String = "",
    val timeCreated: String = "",
    val rawRecords: Map<String, String> = emptyMap()
)

data class TakeoutSidecarMetadata(
    val sidecarPathOrUri: String = "",
    val title: String = "",
    val description: String = "",
    val photoTakenTimeMillis: Long? = null,
    val creationTimeMillis: Long? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val altitudeMeters: Double? = null,
    val people: List<String> = emptyList(),
    val favorited: Boolean = false
)

/**
 * Unified, provenance-aware metadata record for any photo or video in Emre Gallery.
 */
data class UnifiedMediaMetadata(
    val mediaUri: String,
    val sizeBytes: Long = 0L,
    val dateModifiedSeconds: Long = 0L,
    // Camera & Exposure (EXIF)
    val make: String = "",
    val model: String = "",
    val lens: String = "",
    val software: String = "",
    val iso: Int? = null,
    val aperture: Double? = null,
    val shutterSeconds: Double? = null,
    val focalLengthMm: Double? = null,
    val focalLength35mm: Int? = null,
    val exposureBiasEv: Double? = null,
    val meteringMode: String = "",
    val exposureProgram: String = "",
    val flashFired: Boolean? = null,
    val whiteBalance: Int? = null,
    val colorSpace: String = "",
    val orientation: Int = 1,
    val hasExif: Boolean = false,
    val hasMakerNotes: Boolean = false,
    // Timestamps & Provenance
    val captureDateMillis: Long? = null,
    val captureDateSource: MetadataSource = MetadataSource.UNKNOWN,
    val offsetTimeOriginal: String = "",
    // GPS & Location
    val latitude: Double? = null,
    val longitude: Double? = null,
    val altitudeMeters: Double? = null,
    val gpsDirectionDegrees: Double? = null,
    val gpsSource: MetadataSource = MetadataSource.UNKNOWN,
    val city: String = "",
    val state: String = "",
    val country: String = "",
    // Descriptive / Editorial (merged XMP + IPTC + EXIF + Takeout)
    val title: String = "",
    val description: String = "",
    val author: String = "",
    val copyright: String = "",
    val keywords: List<String> = emptyList(),
    val rating: Int? = null,
    val label: String = "",
    // Structured sub-records
    val hasXmp: Boolean = false,
    val hasIptc: Boolean = false,
    val hasSidecarXmp: Boolean = false,
    val sidecarXmpPath: String = "",
    val hasTakeoutJson: Boolean = false,
    val takeoutJsonPath: String = "",
    val c2pa: C2paManifestInfo = C2paManifestInfo(),
    val video: VideoStreamMetadata? = null,
    val computational: ComputationalPhotoFlags = ComputationalPhotoFlags(),
    // Provenance & Full Explorer Tags
    val conflicts: List<MetadataConflict> = emptyList(),
    val allTags: List<MetadataTagEntry> = emptyList()
) {
    val cameraDisplayName: String
        get() = when {
            make.isBlank() -> model
            model.isBlank() -> make
            model.startsWith(make, ignoreCase = true) -> model
            else -> "$make $model"
        }

    val hasGps: Boolean
        get() = latitude != null && longitude != null &&
            latitude.isFinite() && longitude.isFinite() &&
            !(latitude == 0.0 && longitude == 0.0)

    val hasConflict: Boolean
        get() = conflicts.isNotEmpty()
}

enum class MetadataWriteMode(val displayName: String) {
    AUTO("Smart (Embedded when lossless, XMP sidecar otherwise)"),
    EMBEDDED_ONLY("Embedded in media file"),
    SIDECAR_ONLY("Companion .xmp sidecar only"),
    BOTH("Embedded + .xmp sidecar")
}

/**
 * Patch describing metadata edits to apply to one or more media items.
 * Null fields mean "leave untouched"; explicit empty string / clear flags remove the value.
 */
data class MetadataEditPatch(
    val title: String? = null,
    val description: String? = null,
    val author: String? = null,
    val copyright: String? = null,
    val rating: Int? = null,
    val clearRating: Boolean = false,
    val label: String? = null,
    val keywordsAdd: List<String> = emptyList(),
    val keywordsRemove: List<String> = emptyList(),
    val keywordsReplace: List<String>? = null,
    val setCaptureDateMillis: Long? = null,
    val shiftCaptureDateMillis: Long? = null,
    val setTimezoneOffset: String? = null, // e.g. "+05:30", "-08:00", "Z"
    val setLatitude: Double? = null,
    val setLongitude: Double? = null,
    val setAltitudeMeters: Double? = null,
    val gpsAccuracyMeters: Double? = null,
    val gpsSource: String? = null,
    val clearGps: Boolean = false,
    val city: String? = null,
    val state: String? = null,
    val country: String? = null,
    // Camera, exposure & technical EXIF fields
    val make: String? = null,
    val model: String? = null,
    val lensMake: String? = null,
    val lensModel: String? = null,
    val software: String? = null,
    val userComment: String? = null,
    val cameraOwner: String? = null,
    val orientation: Int? = null,
    val iso: Int? = null,
    val aperture: Double? = null,
    val shutterSeconds: Double? = null,
    val focalLengthMm: Double? = null,
    val focalLength35mm: Int? = null,
    val exposureBiasEv: Double? = null,
    // Arbitrary ExifTool-style tag overrides (null/empty value deletes the tag)
    val rawExifTags: Map<String, String?> = emptyMap(),
    val rawXmpProperties: Map<String, String?> = emptyMap(),
    // ExifTool strip / scrub directives
    val stripAllMetadata: Boolean = false,
    val stripCameraIdentifiers: Boolean = false,
    val stripDates: Boolean = false,
    val stripNonExifSegments: Boolean = false,
    val preserveCopyrightOnStrip: Boolean = true,
    val preserveOrientationOnStrip: Boolean = true,
    // File timestamp synchronization
    val syncFileMtimeToExif: Boolean = false,
    val syncExifFromFileMtime: Boolean = false,
    val writeMode: MetadataWriteMode = MetadataWriteMode.AUTO,
    val allowC2paOverride: Boolean = false
) {
    val hasAnyChange: Boolean
        get() = title != null || description != null || author != null || copyright != null ||
            rating != null || clearRating || label != null ||
            keywordsAdd.isNotEmpty() || keywordsRemove.isNotEmpty() || keywordsReplace != null ||
            setCaptureDateMillis != null || (shiftCaptureDateMillis != null && shiftCaptureDateMillis != 0L) ||
            setTimezoneOffset != null ||
            (setLatitude != null && setLongitude != null) || clearGps ||
            city != null || state != null || country != null ||
            make != null || model != null || lensMake != null || lensModel != null ||
            software != null || userComment != null || cameraOwner != null ||
            orientation != null || iso != null || aperture != null || shutterSeconds != null ||
            focalLengthMm != null || focalLength35mm != null || exposureBiasEv != null ||
            rawExifTags.isNotEmpty() || rawXmpProperties.isNotEmpty() ||
            stripAllMetadata || stripCameraIdentifiers || stripDates || stripNonExifSegments ||
            syncFileMtimeToExif || syncExifFromFileMtime
}

/**
 * Reactive cross-screen sync bus for metadata mutations, edits, undo, and sidecar sync.
 */
object MetadataSyncEvents {
    private val _mutatedUris = MutableSharedFlow<String?>(extraBufferCapacity = 64)
    val mutatedUris: SharedFlow<String?> = _mutatedUris.asSharedFlow()

    private val _version = MutableStateFlow(0L)
    val version: StateFlow<Long> = _version.asStateFlow()

    fun notifyMutated(mediaUri: String? = null) {
        _version.update { it + 1L }
        _mutatedUris.tryEmit(mediaUri)
    }

    fun notifyBatchMutated(mediaUris: Collection<String>) {
        _version.update { it + 1L }
        if (mediaUris.size <= 16) {
            mediaUris.forEach { _mutatedUris.tryEmit(it) }
        } else {
            _mutatedUris.tryEmit(null)
        }
    }
}
