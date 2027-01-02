package com.amresalehin.emre.gallery.map
import com.amresalehin.emre.core.storage.PythonRuntimeBridge

import android.content.Context
import com.amresalehin.emre.metadata.MetadataEditPatch
import com.amresalehin.emre.metadata.MetadataUndoStore
import com.amresalehin.emre.metadata.MetadataWriteEngine
import com.amresalehin.emre.metadata.MetadataWriteMode
import com.amresalehin.emre.metadata.MetadataWriteOutcome
import com.amresalehin.emre.metadata.UnifiedMetadataExtractor
import com.amresalehin.emre.metadata.UnifiedMetadataStore
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.osmdroid.util.GeoPoint
import java.io.File
import com.amresalehin.emre.core.catalog.MediaItem

/**
 * Summary metadata returned when inspecting a Google Maps Timeline JSON or Takeout ZIP backup
 * (`Timeline.json`, iOS `location-history.json`, Takeout `Records.json`, or legacy Semantic History).
 */
data class TimelineBackupSummary(
    val success: Boolean,
    val format: String = "unknown",
    val rawObservationCount: Int = 0,
    val cleanObservationCount: Int = 0,
    val visitCount: Int = 0,
    val earliestTimestampMs: Long = 0L,
    val latestTimestampMs: Long = 0L,
    val deviceTags: List<String> = emptyList(),
    val error: String? = null
)

/**
 * Known GPS anchor observation (e.g. an already geotagged photo from [PhotoMapLocationCache])
 * fused alongside sparse Google Maps Timeline points during RTS Kalman smoothing.
 */
data class TrajectoryAnchor(
    val timestampMs: Long,
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Double = 15.0,
    val source: String = "exif_anchor"
)

/**
 * Timestamp query for an unlocated media item whose coordinates should be estimated.
 */
data class TrajectoryQuery(
    val id: String,
    val timestampMs: Long,
    val clockOffsetSeconds: Long? = null
)

/**
 * Tuning parameters for the 3-mode IMM-IRLS-RTS heteroscedastic Kalman smoother & GEOINT verifier.
 */
data class TrajectoryEstimationOptions(
    val maxGapSeconds: Double = 7200.0,
    val maxExtrapolationSeconds: Double = 1800.0,
    val allowBoundaryExtrapolation: Boolean = false,
    val processNoiseAccelVar: Double = 0.05,
    val maxAccuracyMeters: Double = 1500.0,
    val clockOffsetSeconds: Long? = null,
    val autoSolveClockOffset: Boolean = true,
    val deviceTag: String? = null,
    val includedFolders: Set<String>? = null,
    val allowFileTimeFallback: Boolean = false,
    val skipNonCameraMedia: Boolean = true,
    val enablePhysicsVerification: Boolean = true
)

/**
 * Estimated geographic coordinate for a single media item, enriched with military/GEOINT
 * 2D anisotropic error ellipse, CEP50/CEP95, MGRS grid, saved-place match, and verification grade.
 */
data class EstimatedPhotoLocation(
    val id: String,
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Double,
    val nearestGapSeconds: Double,
    val confidence: String,
    val source: String,
    val altitudeMeters: Double? = null,
    val cep50Meters: Double = accuracyMeters,
    val cep95Meters: Double = accuracyMeters * 2.08,
    val errorEllipse95: ErrorEllipse95? = null,
    val verificationGrade: VerificationGrade = VerificationGrade.B,
    val mgrsCoordinate: String? = null,
    val placeName: String? = null,
    val activityMode: String? = null,
    val kinematicConsistent: Boolean? = null,
    val reasoningSummary: String? = null
) {
    fun toGeoPoint(): GeoPoint = GeoPoint(latitude, longitude)

    /**
     * Converts this IMM-IRLS-RTS Timeline estimate into a TIER_1_SENSOR [LocationSignalCandidate]
     * preserving its true 2D anisotropic error ellipse for direct fusion in [AiLocationFusionEngine].
     */
    fun toLocationSignalCandidate(): LocationSignalCandidate {
        val score = when (verificationGrade) {
            VerificationGrade.A_PLUS -> 0.94f
            VerificationGrade.A -> 0.88f
            VerificationGrade.B -> 0.74f
            VerificationGrade.C -> 0.52f
            VerificationGrade.REJECTED -> 0.25f
        }
        val ell = errorEllipse95
        val clues = buildList {
            add("IMM-RTS Timeline ($source)")
            activityMode?.let { add(it) }
            placeName?.let { add(it) }
            if (nearestGapSeconds <= 15.0) add("Direct knot lock")
        }
        return LocationSignalCandidate(
            latitude = latitude,
            longitude = longitude,
            accuracyMeters = cep50Meters.coerceIn(8.0, 25_000.0),
            confidence = score,
            source = if (placeName != null && source in setOf("visit_lock", "building_dwell", "exif_anchor_near")) {
                LocationEvidenceSource.CUSTOM_PLACE_MATCH
            } else {
                LocationEvidenceSource.TEMPORAL_ANCHOR
            },
            placeName = placeName,
            reasoning = reasoningSummary ?: buildString {
                append("Google Timeline IMM-RTS ($source)")
                if (placeName != null) append(" · $placeName")
                if (activityMode != null) append(" · $activityMode")
                append(" · ±${accuracyMeters.toInt()}m")
            },
            clues = clues,
            anisotropicMajorMeters = ell?.let { it.semiMajorMeters / 2.08 },
            anisotropicMinorMeters = ell?.let { it.semiMinorMeters / 2.08 },
            anisotropicOrientationDeg = ell?.orientationDeg
        )
    }
}

/**
 * Result of running trajectory reconstruction & timestamp estimation over a set of queries.
 */
data class TrajectoryEstimationReport(
    val success: Boolean,
    val format: String = "unknown",
    val observationCount: Int = 0,
    val anchorCount: Int = 0,
    val visitCount: Int = 0,
    val segmentCount: Int = 0,
    val queryCount: Int = 0,
    val matchedCount: Int = 0,
    val appliedClockOffsetSeconds: Long = 0L,
    val solvedClockOffsetSeconds: Long? = null,
    val clockOffsetResidualMeters: Double? = null,
    val deviceTags: List<String> = emptyList(),
    val estimates: List<EstimatedPhotoLocation> = emptyList(),
    val error: String? = null,
    val skippedNonCameraCount: Int = 0,
    val rejectedByUserFeedbackCount: Int = 0
)

/**
 * Single point on a reconstructed, RDP-simplified trajectory polyline.
 */
data class ReconstructedTrajectoryPoint(
    val latitude: Double,
    val longitude: Double,
    val timestampMs: Long
) {
    fun toGeoPoint(): GeoPoint = GeoPoint(latitude, longitude)
}

/**
 * Continuous smoothed trajectory segment suitable for rendering as an osmdroid Polyline.
 */
data class ReconstructedTrajectorySegment(
    val startTimestampMs: Long,
    val endTimestampMs: Long,
    val pointCount: Int,
    val points: List<ReconstructedTrajectoryPoint>,
    val distanceMeters: Double = 0.0,
    val activityMode: String? = null,
    val avgSpeedMps: Double? = null,
    val maxSpeedMps: Double? = null,
    val elevationGainMeters: Double? = null,
    val elevationLossMeters: Double? = null
) {
    val durationMs: Long get() = (endTimestampMs - startTimestampMs).coerceAtLeast(0L)
}

/**
 * Stationary visit / stop interval (from Google Timeline semantic visits or Zheng stay-point
 * detection) surfaced alongside reconstructed polylines for interactive Google Maps Timeline exploration.
 */
data class ReconstructedTimelineVisit(
    val startTimestampMs: Long,
    val endTimestampMs: Long,
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Double = 35.0,
    val isInferred: Boolean = false,
    val placeId: String? = null,
    val placeName: String? = null,
    val semanticType: String? = null
) {
    fun toGeoPoint(): GeoPoint = GeoPoint(latitude, longitude)
    val durationMs: Long get() = (endTimestampMs - startTimestampMs).coerceAtLeast(0L)
}

/**
 * Result of reconstructing simplified trajectory polylines and visits from a Timeline backup.
 */
data class TrajectoryPolylinesReport(
    val success: Boolean,
    val format: String = "unknown",
    val segmentCount: Int = 0,
    val visitCount: Int = 0,
    val appliedClockOffsetSeconds: Long = 0L,
    val segments: List<ReconstructedTrajectorySegment> = emptyList(),
    val visits: List<ReconstructedTimelineVisit> = emptyList(),
    val error: String? = null
)

/**
 * Aggregate result of writing estimated GPS coordinates back into media metadata via [MetadataWriteEngine].
 */
data class TrajectoryBatchApplySummary(
    val batchId: String,
    val appliedCount: Int,
    val appliedUris: List<String> = emptyList(),
    val skippedLowConfidenceCount: Int,
    val skippedMissingMediaCount: Int,
    val needsPermissionUris: List<String>,
    val needsC2paUris: List<String>,
    val failedReasons: Map<String, String>
)

/**
 * Chaquopy bridge + batch EXIF integration for `trajectory_reconstructor.py`.
 *
 * Combines Google Maps Timeline JSON/ZIP backups with existing geotagged media anchors from
 * [PhotoMapLocationCache] to reconstruct continuous trajectories via a pure-Python
 * heteroscedastic RTS Kalman smoother and backfill missing photo/video GPS metadata.
 */
object TrajectoryLocationEstimator {

    private const val PYTHON_MODULE = "trajectory_reconstructor"
    private const val MIN_VALID_EPOCH_MS = 946_684_800_000L // 2000-01-01T00:00:00Z

    /**
     * Resolves the best capture timestamp in epoch milliseconds for [item], or `null`
     * if no true capture timestamp is available.
     *
     * Never falls back to file modification time or MediaStore date-added unless
     * [allowFileTimeFallback] is explicitly enabled by the user.
     */
    fun resolveCaptureTimestampMs(
        item: MediaItem,
        allowFileTimeFallback: Boolean = false
    ): Long? {
        val captureCandidates = listOfNotNull(
            item.dateTakenMillis.takeIf { it >= MIN_VALID_EPOCH_MS },
            item.mediaStoreDateTakenMillis?.takeIf { it >= MIN_VALID_EPOCH_MS }
        )
        captureCandidates.firstOrNull()?.let { return it }
        if (!allowFileTimeFallback) return null
        val fileCandidates = listOfNotNull(
            (item.dateModifiedSeconds * 1000L).takeIf { it >= MIN_VALID_EPOCH_MS },
            (item.dateAddedSeconds * 1000L).takeIf { it >= MIN_VALID_EPOCH_MS }
        )
        return fileCandidates.firstOrNull()
    }

    /**
     * Resolves capture timestamp using [UnifiedMetadataExtractor] first (matching the GPX geotagger),
     * falling back to MediaStore capture date and only optionally to file time.
     */
    fun resolveCaptureTimestampMs(
        context: Context,
        item: MediaItem,
        allowFileTimeFallback: Boolean = false
    ): Long? {
        // Fast path: prefer already-indexed MediaStore/EXIF capture timestamp in memory so
        // large libraries don't trigger thousands of sequential disk header reads before Python runs.
        val fastCapture = resolveCaptureTimestampMs(item, allowFileTimeFallback = false)
        if (fastCapture != null) {
            return fastCapture
        }
        val extracted = runCatching {
            UnifiedMetadataExtractor.extract(context, item, includeAllTags = false).captureDateMillis
        }.getOrNull()
        if (extracted != null && extracted >= MIN_VALID_EPOCH_MS) {
            return extracted
        }
        return resolveCaptureTimestampMs(item, allowFileTimeFallback = allowFileTimeFallback)
    }

    /**
     * Extracts high-accuracy EXIF GPS anchors from media items that already have real (non-estimated)
     * cached coordinates. Previously estimated pins are excluded so estimates are never reused as truth.
     */
    fun buildAnchorsFromMediaAndCache(
        mediaItems: Collection<MediaItem>,
        cachedLocations: Map<String, PhotoMapLocationCache.CachedLocation>,
        defaultAccuracyMeters: Double = 15.0,
        confirmedAnchors: List<UserConfirmedAnchorStore.ConfirmedAnchorRecord> = emptyList()
    ): List<TrajectoryAnchor> {
        val anchors = ArrayList<TrajectoryAnchor>()
        val seenUris = HashSet<String>()
        val mediaByUri = if (confirmedAnchors.isNotEmpty()) mediaItems.associateBy { it.uri } else emptyMap()
        for (item in mediaItems) {
            val cached = cachedLocations[item.uri] ?: continue
            if (cached.isEstimated) continue
            val point = cached.point ?: continue
            val lat = point.latitude
            val lon = point.longitude
            if (!lat.isFinite() || !lon.isFinite()) continue
            if (lat == 0.0 && lon == 0.0) continue
            // Never use file mtime for an EXIF anchor
            val ts = resolveCaptureTimestampMs(item, allowFileTimeFallback = false) ?: continue
            val acc = cached.accuracyMeters?.takeIf { it.isFinite() && it > 0.0 } ?: defaultAccuracyMeters
            seenUris.add(item.uri)
            anchors.add(
                TrajectoryAnchor(
                    timestampMs = ts,
                    latitude = lat,
                    longitude = lon,
                    accuracyMeters = acc,
                    source = "exif_anchor"
                )
            )
        }
        // Promote human-confirmed ground-truth anchors (indoor & outdoor) into the verified anchor pool
        for (conf in confirmedAnchors) {
            if (conf.mediaUri in seenUris) continue
            if (!CustomMapPlace.isValidCoordinate(conf.latitude, conf.longitude)) continue
            if (conf.latitude == 0.0 && conf.longitude == 0.0) continue
            val item = mediaByUri[conf.mediaUri] ?: continue
            val ts = resolveCaptureTimestampMs(item, allowFileTimeFallback = false) ?: continue
            seenUris.add(conf.mediaUri)
            anchors.add(
                TrajectoryAnchor(
                    timestampMs = ts,
                    latitude = conf.latitude,
                    longitude = conf.longitude,
                    accuracyMeters = conf.accuracyMeters.coerceIn(12.0, 500.0),
                    source = "exif_anchor"
                )
            )
        }
        anchors.sortBy { it.timestampMs }
        return anchors
    }

    /**
     * Builds timestamp queries for media items that do not currently have a cached GPS location.
     */
    fun buildQueriesForUnlocatedMedia(
        mediaItems: Collection<MediaItem>,
        cachedLocations: Map<String, PhotoMapLocationCache.CachedLocation>,
        allowFileTimeFallback: Boolean = false,
        context: Context? = null,
        skipNonCameraMedia: Boolean = false,
        cameraClockOffsetsSecByUri: Map<String, Long> = emptyMap(),
        includedFolders: Set<String>? = null
    ): List<TrajectoryQuery> {
        val queries = ArrayList<TrajectoryQuery>()
        for (item in mediaItems) {
            if (includedFolders != null) {
                val folderKey = item.relativePath.trim().trimEnd('/').ifBlank { "Root" }
                if (folderKey !in includedFolders) continue
            }
            val existing = cachedLocations[item.uri]?.point
            if (existing != null && !(existing.latitude == 0.0 && existing.longitude == 0.0)) {
                continue
            }
            if (skipNonCameraMedia && !AiLocationSignalExtractors.classifyEligibility(item).eligibleForTemporalAndSocial) {
                continue
            }
            val ts = if (context != null) {
                resolveCaptureTimestampMs(context, item, allowFileTimeFallback = allowFileTimeFallback)
            } else {
                resolveCaptureTimestampMs(item, allowFileTimeFallback = allowFileTimeFallback)
            } ?: continue
            queries.add(
                TrajectoryQuery(
                    id = item.uri,
                    timestampMs = ts,
                    clockOffsetSeconds = cameraClockOffsetsSecByUri[item.uri]
                )
            )
        }
        queries.sortBy { it.timestampMs }
        return queries
    }

    /**
     * Filters estimated locations by [maxAccuracyMeters] and optional [allowedConfidenceLevels].
     */
    fun filterApplicableEstimates(
        estimates: List<EstimatedPhotoLocation>,
        maxAccuracyMeters: Double = 250.0,
        allowedConfidenceLevels: Set<String> = setOf("high", "medium", "low")
    ): List<EstimatedPhotoLocation> =
        estimates.filter { est ->
            est.accuracyMeters.isFinite() &&
                est.accuracyMeters <= maxAccuracyMeters &&
                est.confidence in allowedConfidenceLevels
        }

    fun buildQueriesJson(queries: List<TrajectoryQuery>): String {
        val array = JSONArray()
        for (q in queries) {
            val obj = JSONObject()
                .put("id", q.id)
                .put("timestampMs", q.timestampMs)
            if (q.clockOffsetSeconds != null) {
                obj.put("clockOffsetSeconds", q.clockOffsetSeconds)
            }
            array.put(obj)
        }
        return array.toString()
    }

    fun buildAnchorsJson(anchors: List<TrajectoryAnchor>): String {
        val array = JSONArray()
        for (a in anchors) {
            array.put(
                JSONObject()
                    .put("timestampMs", a.timestampMs)
                    .put("lat", a.latitude)
                    .put("lon", a.longitude)
                    .put("accuracyMeters", a.accuracyMeters)
                    .put("source", a.source)
            )
        }
        return array.toString()
    }

    fun buildOptionsJson(options: TrajectoryEstimationOptions): String {
        val obj = JSONObject()
            .put("maxGapSeconds", options.maxGapSeconds)
            .put("maxExtrapolationSeconds", options.maxExtrapolationSeconds)
            .put("allowBoundaryExtrapolation", options.allowBoundaryExtrapolation)
            .put("processNoiseAccelVar", options.processNoiseAccelVar)
            .put("maxAccuracyMeters", options.maxAccuracyMeters)
            .put("autoSolveClockOffset", options.autoSolveClockOffset)
        if (options.clockOffsetSeconds != null) {
            obj.put("clockOffsetSeconds", options.clockOffsetSeconds)
        }
        if (!options.deviceTag.isNullOrBlank()) {
            obj.put("deviceTag", options.deviceTag)
        }
        return obj.toString()
    }

    private fun parseStringArray(arr: JSONArray?): List<String> {
        if (arr == null || arr.length() == 0) return emptyList()
        val out = ArrayList<String>(arr.length())
        for (i in 0 until arr.length()) {
            val s = arr.optString(i, "")
            if (s.isNotEmpty()) out.add(s)
        }
        return out
    }

    fun parseBackupSummary(rawJson: String): TimelineBackupSummary {
        return runCatching {
            val obj = JSONObject(rawJson)
            TimelineBackupSummary(
                success = obj.optBoolean("success", false),
                format = obj.optString("format", "unknown"),
                rawObservationCount = obj.optInt("rawObservationCount", 0),
                cleanObservationCount = obj.optInt("cleanObservationCount", 0),
                visitCount = obj.optInt("visitCount", 0),
                earliestTimestampMs = obj.optLong("earliestTimestampMs", 0L),
                latestTimestampMs = obj.optLong("latestTimestampMs", 0L),
                deviceTags = parseStringArray(obj.optJSONArray("deviceTags")),
                error = obj.optString("error", "").takeIf { it.isNotEmpty() }
            )
        }.getOrElse { err ->
            TimelineBackupSummary(
                success = false,
                error = err.message ?: "Failed to parse backup summary JSON."
            )
        }
    }

    fun parseEstimationReport(rawJson: String): TrajectoryEstimationReport {
        return runCatching {
            val obj = JSONObject(rawJson)
            val estArr = obj.optJSONArray("estimates")
            val estimates = ArrayList<EstimatedPhotoLocation>(estArr?.length() ?: 0)
            if (estArr != null) {
                for (i in 0 until estArr.length()) {
                    val item = estArr.optJSONObject(i) ?: continue
                    val id = item.optString("id", "")
                    if (id.isEmpty()) continue
                    val lat = item.optDouble("latitude", Double.NaN)
                    val lon = item.optDouble("longitude", Double.NaN)
                    if (!lat.isFinite() || !lon.isFinite()) continue
                    val alt = if (item.has("altitudeMeters") && !item.isNull("altitudeMeters")) {
                        item.optDouble("altitudeMeters", Double.NaN).takeIf { it.isFinite() }
                    } else null
                    val accM = item.optDouble("accuracyMeters", 9999.0)
                    val cep50 = item.optDouble("cep50Meters", accM).takeIf { it.isFinite() && it > 0.0 } ?: accM
                    val cep95 = item.optDouble("cep95Meters", accM * 2.08).takeIf { it.isFinite() && it > 0.0 } ?: (accM * 2.08)
                    val ellObj = item.optJSONObject("errorEllipse95")
                    val ellipse95 = if (ellObj != null) {
                        val maj = ellObj.optDouble("semiMajorMeters", Double.NaN)
                        val min = ellObj.optDouble("semiMinorMeters", Double.NaN)
                        val ori = ellObj.optDouble("orientationDeg", 0.0)
                        if (maj.isFinite() && min.isFinite() && maj > 0.0 && min > 0.0) {
                            ErrorEllipse95(maj, min, if (ori.isFinite()) ori else 0.0)
                        } else null
                    } else null
                    val actMode = item.optString("activityMode", "").takeIf { it.isNotBlank() }
                    val srcKey = item.optString("source", "rts_interpolated")
                    val gapSec = item.optDouble("nearestGapSeconds", 0.0)
                    val initGrade = classifyTimelineGrade(
                        accuracyMeters = accM,
                        source = srcKey,
                        kinematicConsistent = null,
                        matchedCustomPlace = false
                    )
                    estimates.add(
                        EstimatedPhotoLocation(
                            id = id,
                            latitude = lat,
                            longitude = lon,
                            accuracyMeters = accM,
                            nearestGapSeconds = gapSec,
                            confidence = item.optString("confidence", "low"),
                            source = srcKey,
                            altitudeMeters = alt,
                            cep50Meters = cep50,
                            cep95Meters = cep95,
                            errorEllipse95 = ellipse95,
                            verificationGrade = initGrade,
                            mgrsCoordinate = GeoPhysicsVerifier.formatMgrs(lat, lon),
                            activityMode = actMode
                        )
                    )
                }
            }
            val solvedOffset = if (obj.has("solvedClockOffsetSeconds") && !obj.isNull("solvedClockOffsetSeconds")) {
                obj.optLong("solvedClockOffsetSeconds")
            } else null
            val residual = if (obj.has("clockOffsetResidualMeters") && !obj.isNull("clockOffsetResidualMeters")) {
                obj.optDouble("clockOffsetResidualMeters", Double.NaN).takeIf { it.isFinite() }
            } else null
            TrajectoryEstimationReport(
                success = obj.optBoolean("success", false),
                format = obj.optString("format", "unknown"),
                observationCount = obj.optInt("observationCount", 0),
                anchorCount = obj.optInt("anchorCount", 0),
                visitCount = obj.optInt("visitCount", 0),
                segmentCount = obj.optInt("segmentCount", 0),
                queryCount = obj.optInt("queryCount", 0),
                matchedCount = obj.optInt("matchedCount", estimates.size),
                appliedClockOffsetSeconds = obj.optLong("appliedClockOffsetSeconds", 0L),
                solvedClockOffsetSeconds = solvedOffset,
                clockOffsetResidualMeters = residual,
                deviceTags = parseStringArray(obj.optJSONArray("deviceTags")),
                estimates = estimates,
                error = obj.optString("error", "").takeIf { it.isNotEmpty() }
            )
        }.getOrElse { err ->
            TrajectoryEstimationReport(
                success = false,
                error = err.message ?: "Failed to parse estimation report JSON."
            )
        }
    }

    fun parsePolylinesReport(rawJson: String): TrajectoryPolylinesReport {
        return runCatching {
            val obj = JSONObject(rawJson)
            val segArr = obj.optJSONArray("segments")
            val segments = ArrayList<ReconstructedTrajectorySegment>(segArr?.length() ?: 0)
            if (segArr != null) {
                for (i in 0 until segArr.length()) {
                    val segObj = segArr.optJSONObject(i) ?: continue
                    val ptsArr = segObj.optJSONArray("points")
                    val points = ArrayList<ReconstructedTrajectoryPoint>(ptsArr?.length() ?: 0)
                    if (ptsArr != null) {
                        for (j in 0 until ptsArr.length()) {
                            val pt = ptsArr.optJSONObject(j) ?: continue
                            val lat = pt.optDouble("lat", Double.NaN)
                            val lon = pt.optDouble("lon", Double.NaN)
                            if (!lat.isFinite() || !lon.isFinite()) continue
                            points.add(
                                ReconstructedTrajectoryPoint(
                                    latitude = lat,
                                    longitude = lon,
                                    timestampMs = pt.optLong("timestampMs", 0L)
                                )
                            )
                        }
                    }
                    val distM = segObj.optDouble("distanceMeters", 0.0).takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
                    val actMode = segObj.optString("activityMode", "").takeIf { it.isNotBlank() }
                    val avgSpeed = if (segObj.has("avgSpeedMps") && !segObj.isNull("avgSpeedMps")) {
                        segObj.optDouble("avgSpeedMps", Double.NaN).takeIf { it.isFinite() && it >= 0.0 }
                    } else null
                    val maxSpeed = if (segObj.has("maxSpeedMps") && !segObj.isNull("maxSpeedMps")) {
                        segObj.optDouble("maxSpeedMps", Double.NaN).takeIf { it.isFinite() && it >= 0.0 }
                    } else null
                    val elevGain = if (segObj.has("elevationGainMeters") && !segObj.isNull("elevationGainMeters")) {
                        segObj.optDouble("elevationGainMeters", Double.NaN).takeIf { it.isFinite() && it >= 0.0 }
                    } else null
                    val elevLoss = if (segObj.has("elevationLossMeters") && !segObj.isNull("elevationLossMeters")) {
                        segObj.optDouble("elevationLossMeters", Double.NaN).takeIf { it.isFinite() && it >= 0.0 }
                    } else null
                    segments.add(
                        ReconstructedTrajectorySegment(
                            startTimestampMs = segObj.optLong("startTimestampMs", 0L),
                            endTimestampMs = segObj.optLong("endTimestampMs", 0L),
                            pointCount = segObj.optInt("pointCount", points.size),
                            points = points,
                            distanceMeters = distM,
                            activityMode = actMode,
                            avgSpeedMps = avgSpeed,
                            maxSpeedMps = maxSpeed,
                            elevationGainMeters = elevGain,
                            elevationLossMeters = elevLoss
                        )
                    )
                }
            }
            val visitsArr = obj.optJSONArray("visits")
            val visits = ArrayList<ReconstructedTimelineVisit>(visitsArr?.length() ?: 0)
            if (visitsArr != null) {
                for (i in 0 until visitsArr.length()) {
                    val vObj = visitsArr.optJSONObject(i) ?: continue
                    val lat = vObj.optDouble("latitude", Double.NaN)
                    val lon = vObj.optDouble("longitude", Double.NaN)
                    if (!lat.isFinite() || !lon.isFinite()) continue
                    val startMs = vObj.optLong("startTimestampMs", 0L)
                    val endMs = vObj.optLong("endTimestampMs", 0L)
                    if (endMs <= startMs) continue
                    val accM = vObj.optDouble("accuracyMeters", 35.0).takeIf { it.isFinite() && it > 0.0 } ?: 35.0
                    visits.add(
                        ReconstructedTimelineVisit(
                            startTimestampMs = startMs,
                            endTimestampMs = endMs,
                            latitude = lat,
                            longitude = lon,
                            accuracyMeters = accM,
                            isInferred = vObj.optBoolean("isInferred", false),
                            placeId = vObj.optString("placeId", "").takeIf { it.isNotBlank() },
                            placeName = vObj.optString("placeName", "").takeIf { it.isNotBlank() },
                            semanticType = vObj.optString("semanticType", "").takeIf { it.isNotBlank() }
                        )
                    )
                }
            }
            TrajectoryPolylinesReport(
                success = obj.optBoolean("success", false),
                format = obj.optString("format", "unknown"),
                segmentCount = obj.optInt("segmentCount", segments.size),
                visitCount = obj.optInt("visitCount", visits.size),
                appliedClockOffsetSeconds = obj.optLong("appliedClockOffsetSeconds", 0L),
                segments = segments,
                visits = visits,
                error = obj.optString("error", "").takeIf { it.isNotEmpty() }
            )
        }.getOrElse { err ->
            TrajectoryPolylinesReport(
                success = false,
                error = err.message ?: "Failed to parse trajectory polylines JSON."
            )
        }
    }

    /**
     * Sweeps any orphaned `timeline_import_*` temp files left in cacheDir after a crash or process kill.
     */
    fun cleanupOrphanedCacheFiles(context: Context, keepPath: String? = null) {
        runCatching {
            val keepFile = keepPath?.let { File(it).canonicalFile }
            context.cacheDir.listFiles()?.forEach { file ->
                if (file.isFile && file.name.startsWith("timeline_import_")) {
                    val isKept = keepFile != null && runCatching { file.canonicalFile == keepFile }.getOrDefault(false)
                    if (!isKept) {
                        runCatching { file.delete() }
                    }
                }
            }
        }
    }

    /**
     * Clears the in-memory Python parsed timeline cache when closing/cleaning up an import.
     */
    fun clearPythonParseCache(context: Context) {
        runCatching {
            if (PythonRuntimeBridge.start(context)) {
                PythonRuntimeBridge.callModule(PYTHON_MODULE, "clear_parse_cache")
            }
        }
    }

    private fun ensurePythonStarted(context: Context): String? {
        return runCatching {
            if (!PythonRuntimeBridge.start(context)) {
                "Embedded Python runtime is unavailable in this build."
            } else {
                null
            }
        }.getOrElse { err ->
            err.message ?: "Failed to initialize embedded Python runtime."
        }
    }

    /**
     * Inspects a local Google Maps Timeline JSON/ZIP backup file without running smoothing.
     */
    suspend fun inspectBackup(
        context: Context,
        timelineFilePath: String,
        deviceTag: String? = null
    ): TimelineBackupSummary = withContext(Dispatchers.IO) {
        val file = File(timelineFilePath)
        if (!file.exists() || !file.canRead()) {
            return@withContext TimelineBackupSummary(
                success = false,
                error = "Timeline backup is missing or unreadable: $timelineFilePath"
            )
        }
        if (GpxTrajectoryAdapter.isGpxFile(file)) {
            return@withContext GpxTrajectoryAdapter.inspectGpxBackup(file)
        }
        val pyError = ensurePythonStarted(context)
        if (pyError != null) {
            return@withContext TimelineBackupSummary(success = false, error = pyError)
        }
        runCatching {
            val raw = if (deviceTag.isNullOrBlank()) {
                PythonRuntimeBridge.callModule(
                    PYTHON_MODULE,
                    "inspect_timeline_json",
                    file.absolutePath
                )
            } else {
                PythonRuntimeBridge.callModule(
                    PYTHON_MODULE,
                    "inspect_timeline_json",
                    file.absolutePath,
                    deviceTag
                )
            }
            parseBackupSummary(raw)
        }.getOrElse { err ->
            TimelineBackupSummary(
                success = false,
                error = err.message ?: "Failed to inspect Timeline backup."
            )
        }
    }

    /**
     * Estimates locations for arbitrary [queries] using [timelineFilePath] and optional [anchors].
     */
    suspend fun estimateLocationsForQueries(
        context: Context,
        timelineFilePath: String,
        queries: List<TrajectoryQuery>,
        anchors: List<TrajectoryAnchor> = emptyList(),
        options: TrajectoryEstimationOptions = TrajectoryEstimationOptions()
    ): TrajectoryEstimationReport = withContext(Dispatchers.IO) {
        if (queries.isEmpty()) {
            return@withContext TrajectoryEstimationReport(
                success = true,
                queryCount = 0,
                matchedCount = 0,
                anchorCount = anchors.size,
                estimates = emptyList()
            )
        }
        val file = File(timelineFilePath)
        if (!file.exists() || !file.canRead()) {
            return@withContext TrajectoryEstimationReport(
                success = false,
                queryCount = queries.size,
                error = "Timeline backup is missing or unreadable: $timelineFilePath"
            )
        }
        if (GpxTrajectoryAdapter.isGpxFile(file)) {
            return@withContext GpxTrajectoryAdapter.estimateLocationsFromGpx(
                file = file,
                queries = queries,
                anchors = anchors,
                options = options
            )
        }
        val pyError = ensurePythonStarted(context)
        if (pyError != null) {
            return@withContext TrajectoryEstimationReport(
                success = false,
                queryCount = queries.size,
                error = pyError
            )
        }
        runCatching {
            val raw = PythonRuntimeBridge.callModule(
                PYTHON_MODULE,
                "estimate_locations_for_timestamps",
                file.absolutePath,
                buildQueriesJson(queries),
                buildAnchorsJson(anchors),
                buildOptionsJson(options)
            )
            parseEstimationReport(raw)
        }.getOrElse { err ->
            TrajectoryEstimationReport(
                success = false,
                queryCount = queries.size,
                error = err.message ?: "Failed to estimate locations from Timeline backup."
            )
        }
    }

    /**
     * Automatically loads [PhotoMapLocationCache], treats existing real geotagged media in [mediaItems]
     * as high-precision EXIF anchors, and estimates locations for all unlocated items in [mediaItems].
     */
    internal fun classifyTimelineGrade(
        accuracyMeters: Double,
        source: String,
        kinematicConsistent: Boolean?,
        matchedCustomPlace: Boolean
    ): VerificationGrade {
        if (kinematicConsistent == false) return VerificationGrade.REJECTED
        return when {
            accuracyMeters <= 35.0 && (source in setOf("visit_lock", "exif_anchor_near", "rts_knot") || matchedCustomPlace) ->
                VerificationGrade.A_PLUS
            accuracyMeters <= 80.0 -> VerificationGrade.A
            accuracyMeters <= 250.0 -> VerificationGrade.B
            else -> VerificationGrade.C
        }
    }

    /**
     * Automatically loads [PhotoMapLocationCache], [UserConfirmedAnchorStore], [CustomPlaceStore],
     * and camera signatures; skips screenshots/downloads when enabled; promotes confirmed anchors;
     * suppresses user-rejected coordinates; enriches with Saved Places, MGRS, and [GeoPhysicsVerifier]
     * kinematic travel-cone verification.
     */
    suspend fun estimateMissingMediaLocations(
        context: Context,
        timelineFilePath: String,
        mediaItems: Collection<MediaItem>,
        options: TrajectoryEstimationOptions = TrajectoryEstimationOptions(),
        extraAnchors: List<TrajectoryAnchor> = emptyList()
    ): TrajectoryEstimationReport = withContext(Dispatchers.IO) {
        val cached = PhotoMapLocationCache.getInstance(context).loadAll()
        val anchorStore = UserConfirmedAnchorStore.getInstance(context)
        val confirmedAnchors = runCatching { anchorStore.loadAllConfirmed() }.getOrDefault(emptyList())
        val rejectionsByUri = runCatching { anchorStore.loadAllRejectionsByUri() }.getOrDefault(emptyMap())
        val customPlaces = runCatching { CustomPlaceStore.getInstance(context).getPlaces() }.getOrDefault(emptyList())

        val exifAnchors = buildAnchorsFromMediaAndCache(
            mediaItems = mediaItems,
            cachedLocations = cached,
            confirmedAnchors = confirmedAnchors
        )

        // Count non-camera items skipped by eligibility guard (screenshots, WhatsApp/Telegram forwards, downloads)
        var skippedNonCamera = 0
        if (options.skipNonCameraMedia) {
            for (item in mediaItems) {
                val existing = cached[item.uri]?.point
                if (existing != null && !(existing.latitude == 0.0 && existing.longitude == 0.0)) continue
                if (!AiLocationSignalExtractors.classifyEligibility(item).eligibleForTemporalAndSocial) {
                    skippedNonCamera++
                }
            }
        }

        // Per-camera clock offset calibration when secondary cameras (DSLR/mirrorless) exist alongside phone GPS
        val cameraOffsetsSecByUri: Map<String, Long> = if (options.clockOffsetSeconds == null && options.autoSolveClockOffset) {
            runCatching {
                val allMeta = UnifiedMetadataStore.getInstance(context).loadAll()
                val camSigs = HashMap<String, String>(allMeta.size)
                for ((uri, meta) in allMeta) {
                    AiLocationSignalExtractors.normalizeCameraSignature(meta.make, meta.model)?.let { camSigs[uri] = it }
                }
                val distinctCams = camSigs.values.toSet()
                if (distinctCams.size >= 2) {
                    val timelineSegs = TimelineImportManager.state.value.trajectorySegments
                    val refAnchors = AiLocationSignalExtractors.buildTimelineTrackAnchors(timelineSegs)
                    if (refAnchors.size >= 3) {
                        val realAnchors = AiLocationSignalExtractors.buildRealAnchors(
                            mediaItems = mediaItems,
                            cachedLocations = cached,
                            filterMultipathSpikes = true,
                            cameraSignatureByUri = camSigs,
                            confirmedAnchors = confirmedAnchors
                        )
                        val offsetsByCam = HashMap<String, Long>()
                        for ((cam, anchorsForCam) in realAnchors.filter { !it.cameraSignature.isNullOrBlank() }.groupBy { it.cameraSignature!! }) {
                            val offMs = GeoPhysicsVerifier.detectCameraClockOffsetMs(anchorsForCam, refAnchors)
                            if (offMs != 0L) offsetsByCam[cam] = offMs / 1000L
                        }
                        if (offsetsByCam.isNotEmpty()) {
                            camSigs.mapNotNull { (uri, cam) -> offsetsByCam[cam]?.let { uri to it } }.toMap()
                        } else emptyMap()
                    } else emptyMap()
                } else emptyMap()
            }.getOrDefault(emptyMap())
        } else emptyMap()

        val queries = buildQueriesForUnlocatedMedia(
            mediaItems = mediaItems,
            cachedLocations = cached,
            allowFileTimeFallback = options.allowFileTimeFallback,
            context = context,
            skipNonCameraMedia = options.skipNonCameraMedia,
            cameraClockOffsetsSecByUri = cameraOffsetsSecByUri,
            includedFolders = options.includedFolders
        )
        if (queries.isEmpty()) {
            return@withContext TrajectoryEstimationReport(
                success = true,
                queryCount = 0,
                matchedCount = 0,
                anchorCount = exifAnchors.size + extraAnchors.size,
                estimates = emptyList(),
                skippedNonCameraCount = skippedNonCamera
            )
        }
        val combinedAnchors = if (extraAnchors.isEmpty()) {
            exifAnchors
        } else {
            (exifAnchors + extraAnchors).sortedBy { it.timestampMs }
        }
        val rawReport = estimateLocationsForQueries(
            context = context,
            timelineFilePath = timelineFilePath,
            queries = queries,
            anchors = combinedAnchors,
            options = options
        )
        if (!rawReport.success || rawReport.estimates.isEmpty()) {
            return@withContext rawReport.copy(skippedNonCameraCount = skippedNonCamera)
        }

        // Enrich with Saved Places, User Rejection Suppression, and GeoPhysicsVerifier Kinematic Travel Cone
        val queryTsById = queries.associate { it.id to (it.timestampMs + (it.clockOffsetSeconds ?: rawReport.appliedClockOffsetSeconds) * 1000L) }
        val sortedRealAnchors = if (options.enablePhysicsVerification && combinedAnchors.isNotEmpty()) {
            combinedAnchors.map { a ->
                AiLocationSignalExtractors.RealAnchorRecord(
                    mediaUri = "anchor:${a.timestampMs}",
                    timestampMs = a.timestampMs,
                    latitude = a.latitude,
                    longitude = a.longitude,
                    accuracyMeters = a.accuracyMeters
                )
            }.sortedBy { it.timestampMs }
        } else emptyList()

        val enriched = ArrayList<EstimatedPhotoLocation>(rawReport.estimates.size)
        var rejectedCount = 0
        for (est in rawReport.estimates) {
            val rejections = rejectionsByUri[est.id].orEmpty()
            if (rejections.isNotEmpty() && UserConfirmedAnchorStore.isLocationRejected(est.latitude, est.longitude, rejections)) {
                rejectedCount++
                continue
            }
            val matchedPlace = customPlaces
                .filter { it.contains(est.latitude, est.longitude) }
                .minByOrNull { it.estimatedAreaSquareMeters() }
            val targetTs = queryTsById[est.id]
            val physics = if (options.enablePhysicsVerification && targetTs != null && sortedRealAnchors.isNotEmpty()) {
                GeoPhysicsVerifier.verifyCandidatePhysics(
                    latitude = est.latitude,
                    longitude = est.longitude,
                    targetTimestampMs = targetTs,
                    sceneLighting = SceneLighting.INDOOR_OR_UNKNOWN,
                    sortedAnchors = sortedRealAnchors
                )
            } else null

            val kinOk = physics?.kinematicConsistent
            val grade = classifyTimelineGrade(
                accuracyMeters = est.accuracyMeters,
                source = est.source,
                kinematicConsistent = kinOk,
                matchedCustomPlace = matchedPlace != null
            )
            val confBucket = when (grade) {
                VerificationGrade.A_PLUS, VerificationGrade.A -> "high"
                VerificationGrade.B -> "medium"
                VerificationGrade.C, VerificationGrade.REJECTED -> "low"
            }
            val summary = buildString {
                append(
                    when (est.source) {
                        "visit_lock" -> "Google Timeline stay lock"
                        "building_dwell" -> "Building entry–exit dwell"
                        "exif_anchor_near" -> "Stay-interior EXIF anchor"
                        "rts_knot" -> "IMM-RTS GPS lock"
                        "rts_boundary" -> "Timeline boundary extrapolation"
                        else -> "IMM-RTS smoothed trajectory"
                    }
                )
                matchedPlace?.let { append(" · ${it.name}") }
                est.activityMode?.let { append(" · $it") }
                append(" · CEP95 ±${est.cep95Meters.toInt()}m")
                if (kinOk == false) append(" · Kinematic conflict")
            }
            enriched.add(
                est.copy(
                    confidence = confBucket,
                    verificationGrade = grade,
                    placeName = matchedPlace?.name ?: est.placeName,
                    kinematicConsistent = kinOk,
                    reasoningSummary = summary
                )
            )
        }
        rawReport.copy(
            matchedCount = enriched.size,
            estimates = enriched,
            skippedNonCameraCount = skippedNonCamera,
            rejectedByUserFeedbackCount = rejectedCount
        )
    }

    /**
     * Direct bridge for [AiLocationEstimationManager]: queries the active imported Google Timeline / GPX
     * backup via the IMM-IRLS-RTS engine for [targetMedia] and returns anisotropic [LocationSignalCandidate]s
     * ready for 2D ENU Information-Filter IRLS + RAIM fusion alongside VPR, CLIP, OCR, and Calendar signals.
     */
    suspend fun queryActiveTimelineSignalsForMedia(
        context: Context,
        timelineFilePath: String,
        targetMedia: Collection<MediaItem>,
        realAnchors: List<AiLocationSignalExtractors.RealAnchorRecord>,
        customPlaces: List<CustomMapPlace> = emptyList(),
        allowFileTimeFallback: Boolean = false,
        deviceTag: String? = null,
        clockOffsetSeconds: Long? = null
    ): Map<String, LocationSignalCandidate> = withContext(Dispatchers.IO) {
        if (targetMedia.isEmpty() || timelineFilePath.isBlank()) return@withContext emptyMap()
        val queries = ArrayList<TrajectoryQuery>(targetMedia.size)
        for (item in targetMedia) {
            val ts = resolveCaptureTimestampMs(item, allowFileTimeFallback = allowFileTimeFallback) ?: continue
            queries.add(TrajectoryQuery(id = item.uri, timestampMs = ts))
        }
        if (queries.isEmpty()) return@withContext emptyMap()

        val anchors = realAnchors
            .filter { !it.mediaUri.startsWith("timeline_track:") }
            .map { a ->
                TrajectoryAnchor(
                    timestampMs = a.timestampMs,
                    latitude = a.latitude,
                    longitude = a.longitude,
                    accuracyMeters = a.accuracyMeters,
                    source = "exif_anchor"
                )
            }
        val report = estimateLocationsForQueries(
            context = context,
            timelineFilePath = timelineFilePath,
            queries = queries,
            anchors = anchors,
            options = TrajectoryEstimationOptions(
                maxGapSeconds = 7200.0,
                allowBoundaryExtrapolation = false,
                maxAccuracyMeters = 2500.0,
                clockOffsetSeconds = clockOffsetSeconds,
                autoSolveClockOffset = clockOffsetSeconds == null,
                deviceTag = deviceTag,
                allowFileTimeFallback = allowFileTimeFallback
            )
        )
        if (!report.success || report.estimates.isEmpty()) return@withContext emptyMap()

        val out = HashMap<String, LocationSignalCandidate>(report.estimates.size)
        for (est in report.estimates) {
            val matchedPlace = customPlaces
                .filter { it.contains(est.latitude, est.longitude) }
                .minByOrNull { it.estimatedAreaSquareMeters() }
            val enrichedEst = if (matchedPlace != null) est.copy(placeName = matchedPlace.name) else est
            out[est.id] = enrichedEst.toLocationSignalCandidate()
        }
        out
    }

    /**
     * Reconstructs smoothed, RDP-simplified trajectory polylines for Map View rendering.
     */
    suspend fun reconstructPolylines(
        context: Context,
        timelineFilePath: String,
        startTimestampMs: Long = 0L,
        endTimestampMs: Long = 0L,
        anchors: List<TrajectoryAnchor> = emptyList(),
        simplifyEpsilonMeters: Double = 15.0,
        maxGapSeconds: Double = 7200.0,
        deviceTag: String? = null,
        clockOffsetSeconds: Long? = null,
        autoSolveClockOffset: Boolean = true
    ): TrajectoryPolylinesReport = withContext(Dispatchers.IO) {
        val file = File(timelineFilePath)
        if (!file.exists() || !file.canRead()) {
            return@withContext TrajectoryPolylinesReport(
                success = false,
                error = "Timeline backup is missing or unreadable: $timelineFilePath"
            )
        }
        if (GpxTrajectoryAdapter.isGpxFile(file)) {
            return@withContext GpxTrajectoryAdapter.reconstructGpxPolylines(
                file = file,
                startTimestampMs = startTimestampMs,
                endTimestampMs = endTimestampMs,
                maxGapSeconds = maxGapSeconds
            )
        }
        val pyError = ensurePythonStarted(context)
        if (pyError != null) {
            return@withContext TrajectoryPolylinesReport(success = false, error = pyError)
        }
        runCatching {
            val anchorsJson = buildAnchorsJson(anchors)
            val raw = when {
                clockOffsetSeconds != null -> PythonRuntimeBridge.callModule(
                    PYTHON_MODULE,
                    "reconstruct_trajectory_polylines",
                    file.absolutePath,
                    startTimestampMs,
                    endTimestampMs,
                    anchorsJson,
                    simplifyEpsilonMeters,
                    maxGapSeconds,
                    deviceTag.orEmpty(),
                    clockOffsetSeconds,
                    autoSolveClockOffset
                )
                !deviceTag.isNullOrBlank() -> PythonRuntimeBridge.callModule(
                    PYTHON_MODULE,
                    "reconstruct_trajectory_polylines",
                    file.absolutePath,
                    startTimestampMs,
                    endTimestampMs,
                    anchorsJson,
                    simplifyEpsilonMeters,
                    maxGapSeconds,
                    deviceTag
                )
                else -> PythonRuntimeBridge.callModule(
                    PYTHON_MODULE,
                    "reconstruct_trajectory_polylines",
                    file.absolutePath,
                    startTimestampMs,
                    endTimestampMs,
                    anchorsJson,
                    simplifyEpsilonMeters,
                    maxGapSeconds
                )
            }
            parsePolylinesReport(raw)
        }.getOrElse { err ->
            TrajectoryPolylinesReport(
                success = false,
                error = err.message ?: "Failed to reconstruct trajectory polylines."
            )
        }
    }

    /**
     * Writes estimated coordinates back into media files/sidecars via [MetadataWriteEngine],
     * tagging them with `GPSHPositioningError`, `GPSProcessingMethod = ESTIMATED`, and
     * grouping the entire batch under a single [MetadataUndoStore] `batchId`.
     */
    suspend fun applyEstimatesToMedia(
        context: Context,
        mediaByUri: Map<String, MediaItem>,
        estimates: List<EstimatedPhotoLocation>,
        maxAccuracyMeters: Double = 250.0,
        writeMode: MetadataWriteMode = MetadataWriteMode.AUTO,
        batchSummary: String = "Apply Timeline trajectory GPS estimates"
    ): TrajectoryBatchApplySummary = withContext(Dispatchers.IO) {
        val batchId = MetadataUndoStore.getInstance(context).newBatchId()
        var appliedCount = 0
        val appliedUris = ArrayList<String>()
        var skippedLowConfidenceCount = 0
        var skippedMissingMediaCount = 0
        val needsPermissionUris = ArrayList<String>()
        val needsC2paUris = ArrayList<String>()
        val failedReasons = LinkedHashMap<String, String>()

        val writesEmbedded = writeMode != MetadataWriteMode.SIDECAR_ONLY
        if (writesEmbedded && !PhotoMapLocationCache.hasMediaLocationPermission(context)) {
            for (estimate in estimates) {
                failedReasons[estimate.id] = "Grant media-location permission before writing embedded GPS."
            }
            return@withContext TrajectoryBatchApplySummary(
                batchId = batchId,
                appliedCount = 0,
                skippedLowConfidenceCount = 0,
                skippedMissingMediaCount = 0,
                needsPermissionUris = emptyList(),
                needsC2paUris = emptyList(),
                failedReasons = failedReasons
            )
        }

        for (estimate in estimates) {
            if (!estimate.accuracyMeters.isFinite() || estimate.accuracyMeters > maxAccuracyMeters) {
                skippedLowConfidenceCount++
                continue
            }
            val item = mediaByUri[estimate.id]
            if (item == null) {
                skippedMissingMediaCount++
                continue
            }
            // Guard against overwriting real EXIF GPS that wasn't yet in the map cache
            if (writesEmbedded) {
                val existingReal = PhotoMapLocationCache.extractLocationWithMeta(context, item.uri, isVideo = item.isVideo)
                if (existingReal?.point != null && !existingReal.isEstimated) {
                    PhotoMapLocationCache.getInstance(context).save(
                        uri = item.uri,
                        point = existingReal.point,
                        source = existingReal.source,
                        accuracyMeters = existingReal.accuracyMeters
                    )
                    failedReasons[item.uri] = "Skipped: file already has real camera GPS."
                    continue
                }
            }
            val patch = MetadataEditPatch(
                setLatitude = estimate.latitude,
                setLongitude = estimate.longitude,
                setAltitudeMeters = estimate.altitudeMeters,
                gpsAccuracyMeters = estimate.accuracyMeters,
                gpsSource = "estimated_${estimate.source}",
                writeMode = writeMode
            )
            when (
                val outcome = MetadataWriteEngine.applyEdit(
                    context = context,
                    item = item,
                    patch = patch,
                    batchId = batchId,
                    batchSummary = batchSummary,
                    recordUndo = true
                )
            ) {
                is MetadataWriteOutcome.Success -> {
                    appliedCount++
                    appliedUris.add(item.uri)
                }
                is MetadataWriteOutcome.NeedsScopedStoragePermission -> {
                    needsPermissionUris.addAll(outcome.mediaUris)
                }
                is MetadataWriteOutcome.NeedsC2paConfirmation -> {
                    needsC2paUris.add(outcome.mediaUri)
                }
                is MetadataWriteOutcome.Failure -> {
                    failedReasons[outcome.mediaUri] = outcome.reason
                }
            }
        }

        TrajectoryBatchApplySummary(
            batchId = batchId,
            appliedCount = appliedCount,
            appliedUris = appliedUris,
            skippedLowConfidenceCount = skippedLowConfidenceCount,
            skippedMissingMediaCount = skippedMissingMediaCount,
            needsPermissionUris = needsPermissionUris.distinct(),
            needsC2paUris = needsC2paUris.distinct(),
            failedReasons = failedReasons
        )
    }
}
