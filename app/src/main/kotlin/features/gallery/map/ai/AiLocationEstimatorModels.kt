package com.amresalehin.emre.gallery.map

import org.osmdroid.util.GeoPoint
import java.util.Locale

/**
 * Distinct evidence modalities fused by the AI Location Estimation engine.
 */
enum class LocationEvidenceSource(
    val shortLabel: String,
    val storageKey: String,
    val baseReliability: Double
) {
    TEMPORAL_ANCHOR(
        shortLabel = "Nearby photo",
        storageKey = "temporal",
        baseReliability = 0.86
    ),
    VISUAL_SIMILARITY(
        shortLabel = "Visual match",
        storageKey = "vpr",
        baseReliability = 0.84
    ),
    ZERO_SHOT_VISUAL(
        shortLabel = "Offline CLIP",
        storageKey = "zeroshot",
        baseReliability = 0.74
    ),
    VLM_GEOREASONING(
        shortLabel = "Vision AI",
        storageKey = "vlm",
        baseReliability = 0.82
    ),
    OCR_TEXT_CLUE(
        shortLabel = "Text clue",
        storageKey = "ocr",
        baseReliability = 0.72
    ),
    SOCIAL_COOCCURRENCE(
        shortLabel = "People",
        storageKey = "people",
        baseReliability = 0.65
    ),
    FILENAME_FOLDER_CLUE(
        shortLabel = "Folder name",
        storageKey = "folder",
        baseReliability = 0.55
    ),
    CUSTOM_PLACE_MATCH(
        shortLabel = "Saved place",
        storageKey = "custom_place",
        baseReliability = 0.88
    )
}

/**
 * Precision verification grade assigned after multi-modal IRLS fusion and physical verification.
 */
enum class VerificationGrade(
    val badge: String,
    val label: String
) {
    A_PLUS(badge = "A+", label = "Verified"),
    A(badge = "A", label = "High"),
    B(badge = "B", label = "Good"),
    C(badge = "C", label = "Coarse"),
    REJECTED(badge = "X", label = "Conflict")
}

/**
 * A single location hypothesis emitted by one signal extractor before multi-modal fusion.
 */
data class LocationSignalCandidate(
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Double,
    val confidence: Float,
    val source: LocationEvidenceSource,
    val placeName: String? = null,
    val reasoning: String = "",
    val clues: List<String> = emptyList(),
    val supportingMediaUris: List<String> = emptyList(),
    val sceneLighting: SceneLighting = SceneLighting.INDOOR_OR_UNKNOWN
) {
    val isValid: Boolean
        get() = latitude.isFinite() &&
            longitude.isFinite() &&
            latitude in -90.0..90.0 &&
            longitude in -180.0..180.0 &&
            !(latitude == 0.0 && longitude == 0.0) &&
            accuracyMeters.isFinite() &&
            accuracyMeters > 0.0 &&
            confidence.isFinite() &&
            confidence > 0f
}

/**
 * Fused AI location estimate for a single unlocated media item.
 */
data class AiLocationEstimate(
    val mediaUri: String,
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Double,
    val confidenceScore: Float,
    val primarySource: LocationEvidenceSource,
    val placeName: String? = null,
    val subtitle: String? = null,
    val reasoningSummary: String = "",
    val clues: List<String> = emptyList(),
    val signals: List<LocationSignalCandidate> = emptyList(),
    val estimatedAtMillis: Long = System.currentTimeMillis(),
    val cep50Meters: Double = accuracyMeters,
    val cep95Meters: Double = accuracyMeters * 2.08,
    val verificationGrade: VerificationGrade = VerificationGrade.B,
    val solarConsistent: Boolean? = null,
    val kinematicConsistent: Boolean? = null,
    val physicsAuditNotes: List<String> = emptyList()
) {
    val confidenceLabel: String
        get() = when (verificationGrade) {
            VerificationGrade.A_PLUS -> "Verified"
            VerificationGrade.A -> "High"
            VerificationGrade.B -> "Medium"
            VerificationGrade.C -> "Low"
            VerificationGrade.REJECTED -> "Conflict"
        }

    val distinctSources: List<LocationEvidenceSource>
        get() = signals.map { it.source }.distinct()

    fun toGeoPoint(): GeoPoint = GeoPoint(latitude, longitude)

    fun toEstimatedPhotoLocation(): EstimatedPhotoLocation = EstimatedPhotoLocation(
        id = mediaUri,
        latitude = latitude,
        longitude = longitude,
        accuracyMeters = cep50Meters,
        nearestGapSeconds = 0.0,
        confidence = confidenceLabel.lowercase(Locale.ROOT),
        source = "ai_${primarySource.storageKey}"
    )

    fun formatAccuracy(): String = formatMeters(cep50Meters)

    fun formatCep95(): String = "CEP95 ${formatMeters(cep95Meters)}"

    private fun formatMeters(meters: Double): String {
        val m = meters.coerceAtLeast(1.0)
        return if (m >= 1000.0) {
            String.format(Locale.US, "±%.1f km", m / 1000.0)
        } else {
            "±${m.toInt()} m"
        }
    }
}

/**
 * Configuration controlling which signals run, physics verification, and strictness.
 */
data class AiLocationEstimationOptions(
    val skipScreenshotsAndDownloads: Boolean = true,
    val maxTemporalGapMinutes: Int = 120,
    val enableTemporalAnchors: Boolean = true,
    val enableCameraAwarePairing: Boolean = true,
    val enableVisualVpr: Boolean = true,
    val enableOfflineZeroShot: Boolean = true,
    val enableOcrClues: Boolean = true,
    val enableSocialCooccurrence: Boolean = true,
    val enableVlmReasoning: Boolean = true,
    val vlmOnlyWhenLowConfidence: Boolean = true,
    val enablePhysicsVerification: Boolean = true,
    val strictPrecisionMode: Boolean = false,
    val minConfidenceToKeep: Float = 0.35f,
    val allowFileTimeFallback: Boolean = false
)

/**
 * Eligibility verdict preventing screenshots, memes, and messaging downloads from
 * falsely inheriting nearby camera GPS coordinates during batch estimation.
 */
data class MediaGeolocationEligibility(
    val eligibleForTemporalAndSocial: Boolean,
    val eligibleForVisualAndVlm: Boolean,
    val skipReason: String? = null
)

/**
 * Live session state for process-scoped batch AI location estimation.
 */
data class AiLocationBatchState(
    val isRunning: Boolean = false,
    val isApplying: Boolean = false,
    val processedCount: Int = 0,
    val totalCandidates: Int = 0,
    val skippedNonCameraCount: Int = 0,
    val vlmCallsUsed: Int = 0,
    val statusMessage: String? = null,
    val error: String? = null,
    val estimates: List<AiLocationEstimate> = emptyList(),
    val options: AiLocationEstimationOptions = AiLocationEstimationOptions(),
    val lastAppliedSummary: String? = null
) {
    val hasResults: Boolean get() = estimates.isNotEmpty()
    val progressFraction: Float
        get() = if (totalCandidates <= 0) 0f else (processedCount.toFloat() / totalCandidates.toFloat()).coerceIn(0f, 1f)
}
