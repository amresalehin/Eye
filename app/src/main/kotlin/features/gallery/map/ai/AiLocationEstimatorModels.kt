package com.amresalehin.emre.gallery.map

import android.content.Context
import org.osmdroid.util.GeoPoint
import java.util.Locale

/**
 * Anti-contamination provenance tier for military/GEOINT integrity grading.
 * Lower tiers (priors) cannot self-promote to Verified (A+) without corroboration.
 */
enum class SignalProvenanceTier(val rank: Int, val label: String) {
    TIER_1_SENSOR(1, "Sensor / Timeline"),
    TIER_2_HUMAN_VERIFIED(2, "Human Verified"),
    TIER_3_CORROBORATED(3, "Visual / OSINT"),
    TIER_4_PRIOR_INFERENCE(4, "Statistical Prior")
}

/**
 * Distinct evidence modalities fused by the AI Location Estimation engine.
 */
enum class LocationEvidenceSource(
    val shortLabel: String,
    val storageKey: String,
    val baseReliability: Double,
    val provenanceTier: SignalProvenanceTier = SignalProvenanceTier.TIER_3_CORROBORATED
) {
    TEMPORAL_ANCHOR(
        shortLabel = "Nearby photo",
        storageKey = "temporal",
        baseReliability = 0.86,
        provenanceTier = SignalProvenanceTier.TIER_1_SENSOR
    ),
    TIMELINE_JOURNEY(
        shortLabel = "Timeline journey",
        storageKey = "timeline",
        baseReliability = 0.85,
        provenanceTier = SignalProvenanceTier.TIER_1_SENSOR
    ),
    VISUAL_SIMILARITY(
        shortLabel = "Visual match",
        storageKey = "vpr",
        baseReliability = 0.84,
        provenanceTier = SignalProvenanceTier.TIER_2_HUMAN_VERIFIED
    ),
    ZERO_SHOT_VISUAL(
        shortLabel = "Offline CLIP",
        storageKey = "zeroshot",
        baseReliability = 0.74,
        provenanceTier = SignalProvenanceTier.TIER_3_CORROBORATED
    ),
    VLM_GEOREASONING(
        shortLabel = "Vision AI",
        storageKey = "vlm",
        baseReliability = 0.82,
        provenanceTier = SignalProvenanceTier.TIER_3_CORROBORATED
    ),
    OCR_TEXT_CLUE(
        shortLabel = "Text clue",
        storageKey = "ocr",
        baseReliability = 0.72,
        provenanceTier = SignalProvenanceTier.TIER_3_CORROBORATED
    ),
    SOCIAL_COOCCURRENCE(
        shortLabel = "People",
        storageKey = "people",
        baseReliability = 0.65,
        provenanceTier = SignalProvenanceTier.TIER_4_PRIOR_INFERENCE
    ),
    FILENAME_FOLDER_CLUE(
        shortLabel = "Folder name",
        storageKey = "folder",
        baseReliability = 0.55,
        provenanceTier = SignalProvenanceTier.TIER_4_PRIOR_INFERENCE
    ),
    CUSTOM_PLACE_MATCH(
        shortLabel = "Saved place",
        storageKey = "custom_place",
        baseReliability = 0.88,
        provenanceTier = SignalProvenanceTier.TIER_2_HUMAN_VERIFIED
    ),
    CALENDAR_EVENT(
        shortLabel = "Calendar",
        storageKey = "calendar",
        baseReliability = 0.80,
        provenanceTier = SignalProvenanceTier.TIER_3_CORROBORATED
    ),
    ROUTINE_PRIOR(
        shortLabel = "Routine",
        storageKey = "routine",
        baseReliability = 0.62,
        provenanceTier = SignalProvenanceTier.TIER_4_PRIOR_INFERENCE
    )
}

/**
 * Precision verification grade assigned after 2D ENU covariance fusion, RAIM chi-squared FDE,
 * and physical verification.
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
 * True 2D anisotropic 95% confidence error ellipse derived from eigen-decomposition
 * of the fused ENU covariance matrix P = I^-1.
 *
 * @property semiMajorMeters 95% semi-major axis length (meters).
 * @property semiMinorMeters 95% semi-minor axis length (meters).
 * @property orientationDeg Azimuth of semi-major axis in degrees clockwise from True North [0, 180).
 */
data class ErrorEllipse95(
    val semiMajorMeters: Double,
    val semiMinorMeters: Double,
    val orientationDeg: Double
) {
    val eccentricityRatio: Double
        get() = if (semiMajorMeters > 0.0) (semiMinorMeters / semiMajorMeters).coerceIn(0.0, 1.0) else 1.0

    fun formatCompact(): String {
        fun fmt(m: Double): String = if (m >= 1000.0) {
            String.format(Locale.US, "%.1fkm", m / 1000.0)
        } else {
            "${m.toInt()}m"
        }
        return "${fmt(semiMajorMeters)}×${fmt(semiMinorMeters)} @ ${orientationDeg.toInt()}°"
    }
}

/**
 * Runner-up spatial cluster preserved by Multi-Hypothesis Tracking (MHT) with Bayes factor.
 */
data class AlternateLocationHypothesis(
    val latitude: Double,
    val longitude: Double,
    val placeName: String? = null,
    val confidenceScore: Float,
    val bayesFactorVsPrimary: Double,
    val distanceFromPrimaryMeters: Double,
    val primarySource: LocationEvidenceSource
)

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
    val sceneLighting: SceneLighting = SceneLighting.INDOOR_OR_UNKNOWN,
    val anisotropicMajorMeters: Double? = null,
    val anisotropicMinorMeters: Double? = null,
    val anisotropicOrientationDeg: Double? = null,
    val observedShadowAzimuthDeg: Double? = null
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
    val physicsAuditNotes: List<String> = emptyList(),
    val errorEllipse95: ErrorEllipse95? = null,
    val raimIntegrityPass: Boolean = true,
    val raimChiSquared: Double? = null,
    val raimExcludedCount: Int = 0,
    val mgrsCoordinate: String? = null,
    val alternateHypotheses: List<AlternateLocationHypothesis> = emptyList(),
    val appliedClockOffsetMs: Long = 0L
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

    fun formatErrorEllipse(): String? = errorEllipse95?.formatCompact()

    fun formatMgrs(): String = mgrsCoordinate ?: GeoPhysicsVerifier.formatMgrs(latitude, longitude)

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
    val skipScreenshotsAndDownloads: Boolean = false,
    val maxTemporalGapMinutes: Int = 360,
    val enableTemporalAnchors: Boolean = true,
    val enableTimelineSignal: Boolean = true,
    val enableCameraAwarePairing: Boolean = true,
    val enableVisualVpr: Boolean = true,
    val enableOfflineZeroShot: Boolean = true,
    val enableOcrClues: Boolean = true,
    val enableSocialCooccurrence: Boolean = true,
    val enableRoutinePrior: Boolean = true,
    val enableCalendarCrossCheck: Boolean = false,
    val enableVlmReasoning: Boolean = true,
    val vlmOnlyWhenLowConfidence: Boolean = true,
    val enablePhysicsVerification: Boolean = true,
    val strictPrecisionMode: Boolean = false,
    val minConfidenceToKeep: Float = 0.35f,
    val allowFileTimeFallback: Boolean = true,
    val enableAutoBackgroundEstimation: Boolean = true,
    val autoSyncTimelineJournalsToVault: Boolean = true,
    val pruneStaleTimelineJournalsOnReplace: Boolean = false
)

/**
 * SharedPreferences-backed persistence for [AiLocationEstimationOptions] so settings configured
 * in AI Settings -> AI Location and the Map AI Location drawer stay synchronized across restarts.
 */
object AiLocationSettingsStore {
    private const val PREFS_NAME = "emre_ai_location_settings"

    fun load(context: Context): AiLocationEstimationOptions {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val d = AiLocationEstimationOptions()
        return AiLocationEstimationOptions(
            skipScreenshotsAndDownloads = prefs.getBoolean("skip_screenshots_downloads", d.skipScreenshotsAndDownloads),
            maxTemporalGapMinutes = prefs.getInt("max_temporal_gap_min", d.maxTemporalGapMinutes).coerceIn(30, 720),
            enableTemporalAnchors = prefs.getBoolean("enable_temporal_anchors", d.enableTemporalAnchors),
            enableTimelineSignal = prefs.getBoolean("enable_timeline_signal", d.enableTimelineSignal),
            enableCameraAwarePairing = prefs.getBoolean("enable_camera_aware_pairing", d.enableCameraAwarePairing),
            enableVisualVpr = prefs.getBoolean("enable_visual_vpr", d.enableVisualVpr),
            enableOfflineZeroShot = prefs.getBoolean("enable_offline_zero_shot", d.enableOfflineZeroShot),
            enableOcrClues = prefs.getBoolean("enable_ocr_clues", d.enableOcrClues),
            enableSocialCooccurrence = prefs.getBoolean("enable_social_cooccurrence", d.enableSocialCooccurrence),
            enableRoutinePrior = prefs.getBoolean("enable_routine_prior", d.enableRoutinePrior),
            enableCalendarCrossCheck = prefs.getBoolean("enable_calendar_cross_check", d.enableCalendarCrossCheck),
            enableVlmReasoning = prefs.getBoolean("enable_vlm_reasoning", d.enableVlmReasoning),
            vlmOnlyWhenLowConfidence = prefs.getBoolean("vlm_only_low_conf", d.vlmOnlyWhenLowConfidence),
            enablePhysicsVerification = prefs.getBoolean("enable_physics_verification", d.enablePhysicsVerification),
            strictPrecisionMode = prefs.getBoolean("strict_precision_mode", d.strictPrecisionMode),
            minConfidenceToKeep = prefs.getFloat("min_confidence_to_keep", d.minConfidenceToKeep).coerceIn(0.15f, 0.90f),
            allowFileTimeFallback = prefs.getBoolean("allow_file_time_fallback", d.allowFileTimeFallback),
            enableAutoBackgroundEstimation = prefs.getBoolean("enable_auto_background_estimation", d.enableAutoBackgroundEstimation),
            autoSyncTimelineJournalsToVault = prefs.getBoolean("auto_sync_timeline_journals_vault", d.autoSyncTimelineJournalsToVault),
            pruneStaleTimelineJournalsOnReplace = prefs.getBoolean("prune_stale_timeline_journals", d.pruneStaleTimelineJournalsOnReplace)
        )
    }

    fun save(context: Context, options: AiLocationEstimationOptions) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putBoolean("skip_screenshots_downloads", options.skipScreenshotsAndDownloads)
            .putInt("max_temporal_gap_min", options.maxTemporalGapMinutes.coerceIn(30, 720))
            .putBoolean("enable_temporal_anchors", options.enableTemporalAnchors)
            .putBoolean("enable_timeline_signal", options.enableTimelineSignal)
            .putBoolean("enable_camera_aware_pairing", options.enableCameraAwarePairing)
            .putBoolean("enable_visual_vpr", options.enableVisualVpr)
            .putBoolean("enable_offline_zero_shot", options.enableOfflineZeroShot)
            .putBoolean("enable_ocr_clues", options.enableOcrClues)
            .putBoolean("enable_social_cooccurrence", options.enableSocialCooccurrence)
            .putBoolean("enable_routine_prior", options.enableRoutinePrior)
            .putBoolean("enable_calendar_cross_check", options.enableCalendarCrossCheck)
            .putBoolean("enable_vlm_reasoning", options.enableVlmReasoning)
            .putBoolean("vlm_only_low_conf", options.vlmOnlyWhenLowConfidence)
            .putBoolean("enable_physics_verification", options.enablePhysicsVerification)
            .putBoolean("strict_precision_mode", options.strictPrecisionMode)
            .putFloat("min_confidence_to_keep", options.minConfidenceToKeep.coerceIn(0.15f, 0.90f))
            .putBoolean("allow_file_time_fallback", options.allowFileTimeFallback)
            .putBoolean("enable_auto_background_estimation", options.enableAutoBackgroundEstimation)
            .putBoolean("auto_sync_timeline_journals_vault", options.autoSyncTimelineJournalsToVault)
            .putBoolean("prune_stale_timeline_journals", options.pruneStaleTimelineJournalsOnReplace)
            .apply()
    }

    fun isAutoBackgroundEstimationEnabled(context: Context): Boolean {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean("enable_auto_background_estimation", true)
    }

    fun setAutoBackgroundEstimationEnabled(context: Context, enabled: Boolean) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean("enable_auto_background_estimation", enabled).commit()
    }

    fun loadApplyTargetKey(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString("apply_target_key", "MAP_ONLY") ?: "MAP_ONLY"
    }

    fun saveApplyTargetKey(context: Context, key: String) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString("apply_target_key", key).apply()
    }
}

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
