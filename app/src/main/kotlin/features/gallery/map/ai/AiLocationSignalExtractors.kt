package com.amresalehin.emre.gallery.map

import android.content.Context
import android.Manifest
import android.content.pm.PackageManager
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import java.util.Calendar
import java.util.TimeZone
import android.location.Geocoder
import android.net.Uri
import com.amresalehin.emre.ai.embeddings.QuantizedVector
import com.amresalehin.emre.ai.embeddings.SemanticVectorMath
import com.amresalehin.emre.ai.ocr.TesseractOcr
import com.amresalehin.emre.ai.settings.AiMetadataStore
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.people.data.FaceClusterStore
import com.amresalehin.emre.people.data.FaceRecognitionSettings
import com.amresalehin.emre.search.PlaceLocationResolver
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure, deterministic, on-device signal extractors for precision-grade photo location estimation.
 *
 * Implements modern best practices across open-source photo libraries, VPR research, and physical verification:
 * 1. Screenshot / download / messaging-app eligibility filtering (prevents GPS pollution).
 * 2. Multipath GPS spike stripping + camera-aware velocity-constrained temporal anchor estimation.
 * 3. Visual Place Recognition (VPR) via CLIP/SigLIP2 embeddings + spatial consensus + Lowe's Ratio Test + kinematic reranking.
 * 4. Offline GeoNames gazetteer + OCR / AI-description / folder-name place-clue matching with regional bounded geocoding.
 * 5. Social co-occurrence prior from FaceClusterStore within the same event window.
 */
object AiLocationSignalExtractors {

    private const val MIN_VALID_EPOCH_MS = 946_684_800_000L // 2000-01-01T00:00:00Z
    private const val MAX_PLAUSIBLE_GROUND_SPEED_MPS = 45.0 // ~162 km/h (car / fast train)
    private const val TELEPORT_SPEED_MPS = 250.0 // flight / different camera
    private const val STATIONARY_RADIUS_METERS = 500.0
    private const val VPR_MIN_SIMILARITY = 0.72f
    private const val VPR_HIGH_SIMILARITY = 0.86f
    private const val VPR_CLUSTER_RADIUS_METERS = 750.0
    private const val VPR_LOWE_RATIO_THRESHOLD = 1.35
    private const val SOCIAL_WINDOW_MS = 4L * 60L * 60L * 1000L // ±4 hours

    private val NON_CAMERA_PATH_MARKERS = listOf(
        "/screenshots", "screenshots/", "screenshot",
        "/screenrecordings", "screenrecord",
        "/whatsapp", "whatsapp images", "whatsapp video",
        "/telegram", "telegram images", "telegram video",
        "/download", "downloads/",
        "/reddit", "/twitter", "/instagram", "/facebook", "/messenger",
        "/snapchat", "/pinterest", "/memes", "/stickers", "/saved pictures",
        "/webclips", "/clips"
    )

    private val NON_CAMERA_NAME_PREFIXES = listOf(
        "screenshot", "screen_", "screen-", "scr_", "img-wa", "vid-wa",
        "wa0", "fb_img_", "received_", "saved_", "meme", "sticker"
    )

    private val GENERIC_FOLDER_WORDS = setOf(
        "dcim", "camera", "pictures", "photos", "images", "movies", "videos",
        "downloads", "download", "screenshots", "storage", "emulated", "0",
        "internal", "external", "emre", "backup", "media", "private", "albums",
        "favorites", "favourites", "misc", "other", "new", "temp", "tmp", "whatsapp",
        "telegram", "instagram", "facebook", "restored", "edited", "exports"
    )

    private val OCR_PLACE_PATTERNS = listOf(
        Regex("""\b(?:Welcome\s+to|Visit|Airport|Station|Junction|University|Hospital|Museum|Temple|Mosque|Church|Fort|Palace|Park|Mall|Hotel|Resort|Cafe|Café|Market|Bazar|Bazaar)\s+[A-Z][A-Za-z0-9'&\- ]{2,34}"""),
        Regex("""\b[A-Z][A-Za-z'&\-]{2,24}(?:\s+[A-Z][A-Za-z'&\-]{2,24}){0,2}\s+(?:Road|Rd|Street|St|Avenue|Ave|Boulevard|Blvd|Lane|Ln|Square|Sq|Plaza|Bridge|Airport|Station|Junction|Metro|University|College|Hospital|Museum|Temple|Fort|Palace|Beach|Lake|Hill|Hills|Park|Garden|Gardens|Market|Bazar|Bazaar|Nagar|Pur|Ganj|Marg|Chowk)\b""")
    )

    /**
     * Indexed snapshot of real (non-estimated) geotagged photos for fast batch estimation.
     */
    data class RealAnchorRecord(
        val mediaUri: String,
        val timestampMs: Long,
        val latitude: Double,
        val longitude: Double,
        val accuracyMeters: Double,
        val cameraSignature: String? = null
    )

    /**
     * Normalizes EXIF camera make & model into a stable comparison signature (e.g. `"samsung|sm-s928b"`).
     */
    fun normalizeCameraSignature(make: String?, model: String?): String? {
        val m1 = make?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val m2 = model?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (m1.isEmpty() && m2.isEmpty()) return null
        return if (m2.startsWith(m1) && m1.isNotEmpty()) m2 else "$m1|$m2".trim('|')
    }

    /**
     * Determines whether [item] is eligible for temporal/social GPS transfer vs. visual/VLM estimation.
     * Screenshots, messaging-app forwards, and downloads are blocked from temporal transfer so they
     * never inherit the user's current GPS coordinates by accident.
     */
    fun classifyEligibility(item: MediaItem): MediaGeolocationEligibility {
        val pathLower = item.relativePath.lowercase(Locale.ROOT)
        val nameLower = item.name.lowercase(Locale.ROOT)

        val isScreenshot = pathLower.contains("screenshot") ||
            nameLower.startsWith("screenshot") ||
            nameLower.startsWith("screen_") ||
            nameLower.startsWith("screen-") ||
            pathLower.contains("screenrecord")
        if (isScreenshot) {
            return MediaGeolocationEligibility(
                eligibleForTemporalAndSocial = false,
                eligibleForVisualAndVlm = false,
                skipReason = "Screenshot or screen recording"
            )
        }

        val isMessagingOrDownload = NON_CAMERA_PATH_MARKERS.any { pathLower.contains(it) } ||
            NON_CAMERA_NAME_PREFIXES.any { nameLower.startsWith(it) } ||
            nameLower.contains("-wa")
        if (isMessagingOrDownload) {
            return MediaGeolocationEligibility(
                eligibleForTemporalAndSocial = false,
                eligibleForVisualAndVlm = true,
                skipReason = "Downloaded or shared media (skipping temporal transfer)"
            )
        }

        return MediaGeolocationEligibility(
            eligibleForTemporalAndSocial = true,
            eligibleForVisualAndVlm = true,
            skipReason = null
        )
    }

    /**
     * Builds a sorted, multipath-filtered list of verified real-GPS anchor records from the user's library.
     * Previously estimated coordinates and single-point GPS teleport glitches are strictly excluded.
     */

    /**
     * Converts Emre's existing imported Google Timeline / GPX [ReconstructedTrajectorySegment]s
     * into downsampled [RealAnchorRecord]s so Timeline history directly powers temporal bracketing,
     * 6-hour building dwell envelopes, kinematic travel-cone verification, and the Routine Prior.
     */
    fun buildTimelineTrackAnchors(
        segments: List<ReconstructedTrajectorySegment>,
        minSpacingMillis: Long = 5L * 60_000L
    ): List<RealAnchorRecord> {
        if (segments.isEmpty()) return emptyList()
        val raw = ArrayList<RealAnchorRecord>()
        var lastKeptTs = Long.MIN_VALUE
        for (seg in segments) {
            for (pt in seg.points) {
                if (pt.timestampMs < MIN_VALID_EPOCH_MS) continue
                if (!CustomMapPlace.isValidCoordinate(pt.latitude, pt.longitude)) continue
                if (pt.latitude == 0.0 && pt.longitude == 0.0) continue
                if (lastKeptTs != Long.MIN_VALUE && kotlin.math.abs(pt.timestampMs - lastKeptTs) < minSpacingMillis) {
                    continue
                }
                raw.add(
                    RealAnchorRecord(
                        mediaUri = "timeline_track:${pt.timestampMs}",
                        timestampMs = pt.timestampMs,
                        latitude = pt.latitude,
                        longitude = pt.longitude,
                        accuracyMeters = 35.0,
                        cameraSignature = null
                    )
                )
                lastKeptTs = pt.timestampMs
            }
        }
        return raw.sortedBy { it.timestampMs }
    }

    fun buildRealAnchors(
        mediaItems: Collection<MediaItem>,
        cachedLocations: Map<String, PhotoMapLocationCache.CachedLocation>,
        filterMultipathSpikes: Boolean = true,
        cameraSignatureByUri: Map<String, String> = emptyMap(),
        confirmedAnchors: List<UserConfirmedAnchorStore.ConfirmedAnchorRecord> = emptyList()
    ): List<RealAnchorRecord> {
        val anchorsByUri = LinkedHashMap<String, RealAnchorRecord>()
        val mediaByUri = mediaItems.associateBy { it.uri }

        for (item in mediaItems) {
            val cached = cachedLocations[item.uri] ?: continue
            if (cached.isEstimated) continue
            val point = cached.point ?: continue
            if (!CustomMapPlace.isValidCoordinate(point.latitude, point.longitude)) continue
            if (point.latitude == 0.0 && point.longitude == 0.0) continue
            val ts = TrajectoryLocationEstimator.resolveCaptureTimestampMs(item, allowFileTimeFallback = false)
                ?: continue
            anchorsByUri[item.uri] = RealAnchorRecord(
                mediaUri = item.uri,
                timestampMs = ts,
                latitude = point.latitude,
                longitude = point.longitude,
                accuracyMeters = cached.accuracyMeters?.takeIf { it.isFinite() && it > 0.0 } ?: 18.0,
                cameraSignature = cameraSignatureByUri[item.uri]
            )
        }

        // Promote user-confirmed ground-truth anchors (indoor & outdoor) into the verified anchor pool
        for (conf in confirmedAnchors) {
            if (anchorsByUri.containsKey(conf.mediaUri)) continue
            if (!CustomMapPlace.isValidCoordinate(conf.latitude, conf.longitude)) continue
            if (conf.latitude == 0.0 && conf.longitude == 0.0) continue
            val item = mediaByUri[conf.mediaUri]
            val ts = item?.let { TrajectoryLocationEstimator.resolveCaptureTimestampMs(it, allowFileTimeFallback = true) }
                ?: conf.confirmedAtMillis
            anchorsByUri[conf.mediaUri] = RealAnchorRecord(
                mediaUri = conf.mediaUri,
                timestampMs = ts,
                latitude = conf.latitude,
                longitude = conf.longitude,
                accuracyMeters = conf.accuracyMeters.coerceIn(12.0, 1_500.0),
                cameraSignature = cameraSignatureByUri[conf.mediaUri]
            )
        }

        val anchors = anchorsByUri.values.sortedBy { it.timestampMs }
        return if (filterMultipathSpikes) {
            GeoPhysicsVerifier.filterMultipathSpikes(anchors)
        } else {
            anchors
        }
    }

    /**
     * Finds unlocated photos in [unlocatedItems] that visually match a newly confirmed photo [seedUri]
     * above [minSimilarity] cosine similarity (indoor or outdoor), enabling one-tap propagation.
     */
    fun findVisuallyMatchingUnlocatedPhotos(
        seedUri: String,
        allVectors: Map<String, QuantizedVector>,
        unlocatedItems: List<MediaItem>,
        minSimilarity: Float = 0.82f,
        maxResults: Int = Int.MAX_VALUE
    ): List<Pair<MediaItem, Float>> {
        val seedVec = allVectors[seedUri] ?: return emptyList()
        val hits = ArrayList<Pair<MediaItem, Float>>()
        for (item in unlocatedItems) {
            if (item.uri == seedUri) continue
            val elig = classifyEligibility(item)
            if (!elig.eligibleForVisualAndVlm) continue
            val vec = allVectors[item.uri] ?: continue
            if (vec.dim != seedVec.dim) continue
            val sim = SemanticVectorMath.dotProductQuantized(seedVec, vec)
            if (sim >= minSimilarity) {
                hits.add(item to sim)
            }
        }
        hits.sortByDescending { it.second }
        return if (maxResults == Int.MAX_VALUE || hits.size <= maxResults) hits else hits.subList(0, maxResults)
    }

    /**
     * Finds the nearest real GPS anchor within [maxGapHours] to serve as a coarse regional prior
     * for disambiguating geocoding queries (e.g. duplicate street/city names).
     */
    fun findCoarseRegionalPrior(
        targetTimestampMs: Long?,
        sortedAnchors: List<RealAnchorRecord>,
        maxGapHours: Int = 24
    ): Pair<Double, Double>? {
        if (targetTimestampMs == null || targetTimestampMs < MIN_VALID_EPOCH_MS || sortedAnchors.isEmpty()) return null
        val maxGapMs = maxGapHours * 3_600_000L
        var lo = 0
        var hi = sortedAnchors.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (sortedAnchors[mid].timestampMs < targetTimestampMs) lo = mid + 1 else hi = mid
        }
        val candidates = listOfNotNull(
            if (lo > 0) sortedAnchors[lo - 1] else null,
            if (lo < sortedAnchors.size) sortedAnchors[lo] else null
        )
        val best = candidates
            .map { it to abs(it.timestampMs - targetTimestampMs) }
            .filter { it.second <= maxGapMs }
            .minByOrNull { it.second }
            ?.first
        return best?.let { it.latitude to it.longitude }
    }

    /**
     * Signal 1: Camera-aware, velocity-constrained temporal anchor estimation.
     *
     * Handles stationary stays, plausible movement interpolation, high-speed jumps/flights,
     * and camera-device pairing (preventing a DSLR or second device from falsely inheriting
     * distant route interpolation or long one-sided extrapolation from a different camera).
     */
    fun estimateFromTemporalAnchors(
        targetTimestampMs: Long,
        sortedAnchors: List<RealAnchorRecord>,
        customPlaces: List<CustomMapPlace> = emptyList(),
        maxGapMinutes: Int = 120,
        targetCameraSignature: String? = null
    ): LocationSignalCandidate? {
        if (sortedAnchors.isEmpty() || targetTimestampMs < MIN_VALID_EPOCH_MS) return null
        val maxGapMs = maxGapMinutes.coerceIn(5, 720) * 60_000L

        // Binary search for insertion index
        var lo = 0
        var hi = sortedAnchors.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (sortedAnchors[mid].timestampMs < targetTimestampMs) lo = mid + 1 else hi = mid
        }

        val prev = if (lo > 0) sortedAnchors[lo - 1] else null
        val next = if (lo < sortedAnchors.size) sortedAnchors[lo] else null

        val prevGapMs = prev?.let { targetTimestampMs - it.timestampMs }?.takeIf { it in 0..maxGapMs }
        val nextGapMs = next?.let { it.timestampMs - targetTimestampMs }?.takeIf { it in 0..maxGapMs }

        // Extended Building Entry-Exit Dwell Envelope: if GPS dies upon entering a building and resumes
        // at the same footprint (<= 250 m) up to 6 hours later, bracket the entire indoor dwell accurately.
        val maxDwellMs = max(maxGapMs, 360L * 60_000L)
        if (prev != null && next != null && (prevGapMs == null || nextGapMs == null)) {
            val dwellPrevMs = targetTimestampMs - prev.timestampMs
            val dwellNextMs = next.timestampMs - targetTimestampMs
            if (dwellPrevMs in 0..maxDwellMs && dwellNextMs in 0..maxDwellMs && (dwellPrevMs + dwellNextMs) <= maxDwellMs) {
                val dwellDistM = CustomMapPlace.haversineMeters(
                    prev.latitude, prev.longitude, next.latitude, next.longitude
                )
                if (dwellDistM <= 250.0) {
                    val alpha = (dwellPrevMs.toDouble() / (dwellPrevMs + dwellNextMs).coerceAtLeast(1L).toDouble())
                        .coerceIn(0.0, 1.0)
                    val lat = prev.latitude + alpha * (next.latitude - prev.latitude)
                    val lon = interpolateLongitude(prev.longitude, next.longitude, alpha)
                    val sameCam = !targetCameraSignature.isNullOrBlank() &&
                        (prev.cameraSignature == targetCameraSignature || next.cameraSignature == targetCameraSignature)
                    val diffCam = !targetCameraSignature.isNullOrBlank() &&
                        !prev.cameraSignature.isNullOrBlank() && prev.cameraSignature != targetCameraSignature &&
                        !next.cameraSignature.isNullOrBlank() && next.cameraSignature != targetCameraSignature
                    val acc = ((max(prev.accuracyMeters, next.accuracyMeters) + dwellDistM * 0.35 + 35.0) *
                        (if (sameCam) 0.9 else if (diffCam) 1.35 else 1.0)).coerceIn(25.0, 300.0)
                    val totalHours = (dwellPrevMs + dwellNextMs) / 3_600_000.0
                    val conf = (0.86 * exp(-totalHours / 14.0) + (if (sameCam) 0.04 else if (diffCam) -0.10 else 0.0))
                        .toFloat()
                        .coerceIn(0.55f, 0.90f)
                    val matchedPlace = customPlaces.firstOrNull { it.contains(lat, lon) }
                    return LocationSignalCandidate(
                        latitude = lat,
                        longitude = lon,
                        accuracyMeters = acc,
                        confidence = if (matchedPlace != null) min(0.94f, conf + 0.04f) else conf,
                        source = if (matchedPlace != null) LocationEvidenceSource.CUSTOM_PLACE_MATCH else LocationEvidenceSource.TEMPORAL_ANCHOR,
                        placeName = matchedPlace?.name,
                        reasoning = buildString {
                            append("Inside building dwell between entry & exit photos (")
                            append(String.format(Locale.US, "%.1f hr", totalHours))
                            append(" stay, ")
                            append(formatDistance(dwellDistM))
                            append(" apart)")
                            if (matchedPlace != null) append(" · ${matchedPlace.name}")
                        },
                        clues = listOfNotNull("Building dwell", if (sameCam) "Same camera" else null, matchedPlace?.name),
                        supportingMediaUris = listOf(prev.mediaUri, next.mediaUri)
                    )
                }
            }
        }

        if (prevGapMs == null && nextGapMs == null) return null

        fun cameraMatchState(anchor: RealAnchorRecord): Boolean? {
            if (targetCameraSignature.isNullOrBlank() || anchor.cameraSignature.isNullOrBlank()) return null
            return targetCameraSignature == anchor.cameraSignature
        }

        // Case A: Bracketed on both sides within maxGapMs
        if (prev != null && next != null && prevGapMs != null && nextGapMs != null) {
            val totalGapSec = max(1.0, (next.timestampMs - prev.timestampMs) / 1000.0)
            val distMeters = CustomMapPlace.haversineMeters(
                prev.latitude, prev.longitude, next.latitude, next.longitude
            )
            val impliedSpeedMps = distMeters / totalGapSec
            val alpha = (prevGapMs.toDouble() / (prevGapMs + nextGapMs).coerceAtLeast(1L).toDouble())
                .coerceIn(0.0, 1.0)

            val prevCam = cameraMatchState(prev)
            val nextCam = cameraMatchState(next)
            val sameCamera = prevCam == true || nextCam == true
            val bothDifferentCamera = prevCam == false && nextCam == false

            // Subcase A1: Stationary stay (both anchors within 500 m)
            if (distMeters <= STATIONARY_RADIUS_METERS) {
                val lat = prev.latitude + alpha * (next.latitude - prev.latitude)
                val lon = interpolateLongitude(prev.longitude, next.longitude, alpha)
                val nearestGapSec = min(prevGapMs, nextGapMs) / 1000.0
                val camAccMult = when {
                    sameCamera -> 0.90
                    bothDifferentCamera -> 1.35
                    else -> 1.0
                }
                val camConfDelta = when {
                    sameCamera -> 0.03f
                    bothDifferentCamera -> -0.10f
                    else -> 0f
                }
                val acc = ((max(prev.accuracyMeters, next.accuracyMeters) + distMeters * 0.25 + nearestGapSec * 0.04) * camAccMult)
                    .coerceIn(12.0, 500.0)
                val conf = (0.93 * exp(-nearestGapSec / 7200.0) + camConfDelta).toFloat().coerceIn(0.45f, 0.96f)
                val matchedPlace = customPlaces.firstOrNull { it.contains(lat, lon) }
                return LocationSignalCandidate(
                    latitude = lat,
                    longitude = lon,
                    accuracyMeters = acc,
                    confidence = if (matchedPlace != null) min(0.97f, conf + 0.03f) else conf,
                    source = if (matchedPlace != null) LocationEvidenceSource.CUSTOM_PLACE_MATCH else LocationEvidenceSource.TEMPORAL_ANCHOR,
                    placeName = matchedPlace?.name,
                    reasoning = buildString {
                        append("Bracketed by two geotagged photos ")
                        append(formatDurationGap(nearestGapSec))
                        append(" away at the same spot")
                        if (sameCamera) append(" (same camera)")
                        else if (bothDifferentCamera) append(" (different camera)")
                        if (matchedPlace != null) append(" · ${matchedPlace.name}")
                    },
                    clues = listOfNotNull(
                        "Stationary stay",
                        if (sameCamera) "Same camera" else null,
                        matchedPlace?.name
                    ),
                    supportingMediaUris = listOf(prev.mediaUri, next.mediaUri)
                )
            }

            // Subcase A2: Plausible ground travel — Velocity-Bounded Cubic Hermite / RTS Kinematic Smoother
            // in local WGS-84 ENU with Brownian-bridge anisotropic error ellipse aligned to route bearing.
            if (impliedSpeedMps <= MAX_PLAUSIBLE_GROUND_SPEED_MPS && distMeters <= 50_000.0) {
                if (bothDifferentCamera && distMeters > 2_000.0) return null
                val (endE, endN) = GeoPhysicsVerifier.latLonToEnuMeters(
                    prev.latitude, prev.longitude, next.latitude, next.longitude
                )
                val prev2 = if (lo >= 2) sortedAnchors[lo - 2] else null
                val next2 = if (lo + 1 < sortedAnchors.size) sortedAnchors[lo + 1] else null

                // Estimate bounded entry/exit tangent displacements (m) over the [prev, next] interval
                val rawTan0 = if (prev2 != null && (prev.timestampMs - prev2.timestampMs) in 1_000L..1_800_000L) {
                    val (p2E, p2N) = GeoPhysicsVerifier.latLonToEnuMeters(
                        prev.latitude, prev.longitude, prev2.latitude, prev2.longitude
                    )
                    val dt0 = (prev.timestampMs - prev2.timestampMs) / 1000.0
                    val vE = (-p2E / dt0).coerceIn(-MAX_PLAUSIBLE_GROUND_SPEED_MPS, MAX_PLAUSIBLE_GROUND_SPEED_MPS)
                    val vN = (-p2N / dt0).coerceIn(-MAX_PLAUSIBLE_GROUND_SPEED_MPS, MAX_PLAUSIBLE_GROUND_SPEED_MPS)
                    // Blend chord velocity with entry velocity to prevent Hermite overshoot
                    (0.55 * endE + 0.45 * vE * totalGapSec) to (0.55 * endN + 0.45 * vN * totalGapSec)
                } else {
                    endE to endN
                }
                val rawTan1 = if (next2 != null && (next2.timestampMs - next.timestampMs) in 1_000L..1_800_000L) {
                    val (n2E, n2N) = GeoPhysicsVerifier.latLonToEnuMeters(
                        next.latitude, next.longitude, next2.latitude, next2.longitude
                    )
                    val dt1 = (next2.timestampMs - next.timestampMs) / 1000.0
                    val vE = (n2E / dt1).coerceIn(-MAX_PLAUSIBLE_GROUND_SPEED_MPS, MAX_PLAUSIBLE_GROUND_SPEED_MPS)
                    val vN = (n2N / dt1).coerceIn(-MAX_PLAUSIBLE_GROUND_SPEED_MPS, MAX_PLAUSIBLE_GROUND_SPEED_MPS)
                    (0.55 * endE + 0.45 * vE * totalGapSec) to (0.55 * endN + 0.45 * vN * totalGapSec)
                } else {
                    endE to endN
                }

                // Cubic Hermite basis polynomials on alpha in [0, 1]
                val a2 = alpha * alpha
                val a3 = a2 * alpha
                val h10 = a3 - 2.0 * a2 + alpha
                val h01 = -2.0 * a3 + 3.0 * a2
                val h11 = a3 - a2
                val interpE = h10 * rawTan0.first + h01 * endE + h11 * rawTan1.first
                val interpN = h10 * rawTan0.second + h01 * endN + h11 * rawTan1.second
                val (lat, lon) = GeoPhysicsVerifier.enuMetersToLatLon(
                    prev.latitude, prev.longitude, interpE, interpN
                )

                val minGapSec = min(prevGapMs, nextGapMs) / 1000.0
                val dtPrevSec = prevGapMs / 1000.0
                val dtNextSec = nextGapMs / 1000.0
                // Brownian-bridge variance peaks at midpoint, collapses smoothly to GPS accuracy at endpoints
                val bridgeFactor = sqrt((dtPrevSec * dtNextSec) / max(1.0, dtPrevSec + dtNextSec))
                val processDiffusion = max(0.8, impliedSpeedMps * 0.35)
                val baseSigma = max(prev.accuracyMeters, next.accuracyMeters)
                val alongTrackAcc = (sqrt(baseSigma * baseSigma + (processDiffusion * bridgeFactor).let { it * it }) +
                    distMeters * min(alpha, 1.0 - alpha) * 0.35 + 25.0).coerceIn(30.0, 5_000.0)
                val crossTrackAcc = (baseSigma + alongTrackAcc * 0.42).coerceIn(22.0, alongTrackAcc)
                val routeAzimuthDeg = ((Math.toDegrees(atan2(endE, endN)) % 180.0) + 180.0) % 180.0

                val camDelta = if (sameCamera) 0.03f else if (bothDifferentCamera) -0.10f else 0f
                val conf = (0.83 * exp(-minGapSec / 3600.0) * exp(-distMeters / 25_000.0) + camDelta)
                    .toFloat()
                    .coerceIn(0.35f, 0.88f)
                return LocationSignalCandidate(
                    latitude = lat,
                    longitude = lon,
                    accuracyMeters = alongTrackAcc,
                    confidence = conf,
                    source = LocationEvidenceSource.TEMPORAL_ANCHOR,
                    reasoning = "Kinematic spline along route between anchors ${formatDurationGap(minGapSec)} away (${formatDistance(distMeters)} span)",
                    clues = listOfNotNull(
                        "Kinematic spline",
                        if (sameCamera) "Same camera" else null
                    ),
                    supportingMediaUris = listOf(prev.mediaUri, next.mediaUri),
                    anisotropicMajorMeters = alongTrackAcc,
                    anisotropicMinorMeters = crossTrackAcc,
                    anisotropicOrientationDeg = routeAzimuthDeg
                )
            }

            // Subcase A3: Huge jump / flight / incompatible cameras -> NEVER pick the midpoint!
            val closer = if (prevGapMs <= nextGapMs) prev else next
            val closerGapSec = min(prevGapMs, nextGapMs) / 1000.0
            val closerCam = cameraMatchState(closer)
            if (closerCam == false) return null
            if (impliedSpeedMps <= TELEPORT_SPEED_MPS && closerGapSec <= 1_200.0) {
                val acc = (closer.accuracyMeters + closerGapSec * 0.8 + 80.0).coerceIn(50.0, 2_500.0)
                val conf = (0.62 * exp(-closerGapSec / 900.0)).toFloat().coerceIn(0.32f, 0.64f)
                return LocationSignalCandidate(
                    latitude = closer.latitude,
                    longitude = closer.longitude,
                    accuracyMeters = acc,
                    confidence = conf,
                    source = LocationEvidenceSource.TEMPORAL_ANCHOR,
                    reasoning = "Snapped to nearest geotagged photo ${formatDurationGap(closerGapSec)} away (skipped midpoint across ${formatDistance(distMeters)} jump)",
                    clues = listOf("Nearest anchor"),
                    supportingMediaUris = listOf(closer.mediaUri)
                )
            }
            return null
        }

        // Case B: One-sided anchor (only prev OR only next within window)
        val anchor = (if (prevGapMs != null) prev else next) ?: return null
        val gapSec = (prevGapMs ?: nextGapMs!!) / 1000.0
        val camMatch = cameraMatchState(anchor)

        // Stricter window for different-camera one-sided extrapolation (15 min vs 45 min)
        val maxOneSidedSec = if (camMatch == false) {
            min(900.0, maxGapMs / 2000.0)
        } else {
            min(2_700.0, maxGapMs / 2000.0)
        }
        if (gapSec > maxOneSidedSec) return null

        val accMult = if (camMatch == true) 0.90 else if (camMatch == false) 1.35 else 1.0
        val confDelta = if (camMatch == true) 0.03f else if (camMatch == false) -0.10f else 0f
        val acc = ((anchor.accuracyMeters + gapSec * 0.65 + 40.0) * accMult).coerceIn(25.0, 2_500.0)
        val conf = (0.76 * exp(-gapSec / 1_800.0) + confDelta).toFloat().coerceIn(0.32f, 0.81f)
        val matchedPlace = customPlaces.firstOrNull { it.contains(anchor.latitude, anchor.longitude) }
        return LocationSignalCandidate(
            latitude = anchor.latitude,
            longitude = anchor.longitude,
            accuracyMeters = acc,
            confidence = conf,
            source = LocationEvidenceSource.TEMPORAL_ANCHOR,
            placeName = matchedPlace?.name,
            reasoning = buildString {
                append("Matched to nearby geotagged photo taken ")
                append(formatDurationGap(gapSec))
                append(if (prevGapMs != null) " earlier" else " later")
                if (camMatch == true) append(" (same camera)")
                else if (camMatch == false) append(" (different camera)")
            },
            clues = listOfNotNull(
                "Nearby photo",
                if (camMatch == true) "Same camera" else null,
                matchedPlace?.name
            ),
            supportingMediaUris = listOf(anchor.mediaUri)
        )
    }

    /**
     * Signal 2: Visual Place Recognition (VPR) using CLIP / SigLIP2 embeddings from [SemanticEmbeddingStore].
     */
    /**
     * Flat, cache-friendly prepacked VPR index containing only anchors that have valid embeddings.
     * Eliminates per-anchor HashMap lookups and Entry iterator allocations during batch VPR scans.
     */
    class PrepackedVprIndex(
        val anchors: Array<RealAnchorRecord>,
        val vectors: Array<QuantizedVector>
    ) {
        val size: Int get() = anchors.size
    }

    fun buildPrepackedVprIndex(
        realGeoByUri: Map<String, RealAnchorRecord>,
        allVectors: Map<String, QuantizedVector>
    ): PrepackedVprIndex {
        if (realGeoByUri.isEmpty() || allVectors.isEmpty()) {
            return PrepackedVprIndex(emptyArray(), emptyArray())
        }
        val cap = min(realGeoByUri.size, allVectors.size)
        val anchorList = ArrayList<RealAnchorRecord>(cap)
        val vecList = ArrayList<QuantizedVector>(cap)
        for ((uri, anchor) in realGeoByUri) {
            val vec = allVectors[uri] ?: continue
            anchorList.add(anchor)
            vecList.add(vec)
        }
        return PrepackedVprIndex(anchorList.toTypedArray(), vecList.toTypedArray())
    }

    fun estimateFromVisualPlaceRecognition(
        targetUri: String,
        allVectors: Map<String, QuantizedVector>,
        realGeoByUri: Map<String, RealAnchorRecord>,
        customPlaces: List<CustomMapPlace> = emptyList(),
        topK: Int = 12,
        targetTimestampMs: Long? = null,
        sortedAnchors: List<RealAnchorRecord> = emptyList(),
        prepackedVprIndex: PrepackedVprIndex? = null
    ): LocationSignalCandidate? {
        val queryVec = allVectors[targetUri] ?: return null
        if (prepackedVprIndex == null && realGeoByUri.isEmpty()) return null
        if (prepackedVprIndex != null && prepackedVprIndex.size == 0) return null

        data class VisualGeoHit(
            val anchor: RealAnchorRecord,
            val similarity: Float
        )

        val topHits = ArrayList<VisualGeoHit>(topK + 1)
        var floorSim = VPR_MIN_SIMILARITY

        fun offerHit(anchor: RealAnchorRecord, sim: Float) {
            if (sim < floorSim) return
            var pos = topHits.size
            while (pos > 0 && topHits[pos - 1].similarity < sim) {
                pos--
            }
            if (pos < topK) {
                topHits.add(pos, VisualGeoHit(anchor, sim))
                if (topHits.size > topK) {
                    topHits.removeAt(topHits.lastIndex)
                }
                if (topHits.size == topK) {
                    floorSim = max(VPR_MIN_SIMILARITY, topHits.last().similarity)
                }
            }
        }

        val qDim = queryVec.dim
        if (prepackedVprIndex != null) {
            val arrAnchors = prepackedVprIndex.anchors
            val arrVecs = prepackedVprIndex.vectors
            val n = arrAnchors.size
            var i = 0
            while (i < n) {
                val anchor = arrAnchors[i]
                if (anchor.mediaUri != targetUri) {
                    val candidateVec = arrVecs[i]
                    if (candidateVec.dim == qDim) {
                        val sim = SemanticVectorMath.dotProductQuantized(queryVec, candidateVec)
                        if (sim >= floorSim) offerHit(anchor, sim)
                    }
                }
                i++
            }
        } else {
            for ((uri, anchor) in realGeoByUri) {
                if (uri == targetUri) continue
                val candidateVec = allVectors[uri] ?: continue
                if (candidateVec.dim != qDim) continue
                val sim = SemanticVectorMath.dotProductQuantized(queryVec, candidateVec)
                if (sim >= floorSim) offerHit(anchor, sim)
            }
        }

        if (topHits.isEmpty()) return null

        data class EvaluatedCluster(
            val hits: List<VisualGeoHit>,
            val centroidLat: Double,
            val centroidLon: Double,
            val rawWeight: Double,
            val rerankedScore: Double,
            val kinematicConsistent: Boolean?
        )

        val evaluatedClusters = ArrayList<EvaluatedCluster>(topHits.size)
        for (seed in topHits) {
            val cluster = topHits.filter { hit ->
                CustomMapPlace.haversineMeters(
                    seed.anchor.latitude, seed.anchor.longitude,
                    hit.anchor.latitude, hit.anchor.longitude
                ) <= VPR_CLUSTER_RADIUS_METERS
            }
            val rawWeight = cluster.sumOf { it.similarity.toDouble().pow(3.0) }
            val centroid = weightedSphericalCentroid(
                cluster.map { Triple(it.anchor.latitude, it.anchor.longitude, it.similarity.toDouble().pow(3.0)) }
            ) ?: continue

            val physics = if (targetTimestampMs != null && sortedAnchors.isNotEmpty()) {
                GeoPhysicsVerifier.verifyCandidatePhysics(
                    latitude = centroid.first,
                    longitude = centroid.second,
                    targetTimestampMs = targetTimestampMs,
                    sceneLighting = SceneLighting.INDOOR_OR_UNKNOWN,
                    sortedAnchors = sortedAnchors
                )
            } else {
                null
            }
            val rerankedScore = rawWeight * (physics?.confidenceMultiplier ?: 1.0)
            evaluatedClusters.add(
                EvaluatedCluster(
                    hits = cluster,
                    centroidLat = centroid.first,
                    centroidLon = centroid.second,
                    rawWeight = rawWeight,
                    rerankedScore = rerankedScore,
                    kinematicConsistent = physics?.kinematicConsistent
                )
            )
        }

        val winning = evaluatedClusters.maxByOrNull { it.rerankedScore } ?: return null
        val bestCluster = winning.hits

        // Lowe's Ratio Test against the strongest geographically disjoint cluster (> 750 m away)
        val secondBestDisjoint = evaluatedClusters
            .filter { other ->
                CustomMapPlace.haversineMeters(
                    winning.centroidLat, winning.centroidLon,
                    other.centroidLat, other.centroidLon
                ) > VPR_CLUSTER_RADIUS_METERS
            }
            .maxByOrNull { it.rerankedScore }

        if (secondBestDisjoint != null && secondBestDisjoint.rerankedScore > 0.0) {
            val ratio = winning.rerankedScore / secondBestDisjoint.rerankedScore
            if (ratio < VPR_LOWE_RATIO_THRESHOLD) {
                return null
            }
        }

        val topHit = bestCluster.maxByOrNull { it.similarity } ?: return null
        val totalWeight = topHits.sumOf { it.similarity.toDouble().pow(3.0) }.coerceAtLeast(1e-6)
        val consensusRatio = (winning.rawWeight / totalWeight).coerceIn(0.0, 1.0)

        val isStrongSingleMatch = topHit.similarity >= VPR_HIGH_SIMILARITY
        val isMultiMatchConsensus = bestCluster.size >= 2 && consensusRatio >= 0.50
        if (!isStrongSingleMatch && !isMultiMatchConsensus) return null

        val lat = winning.centroidLat
        val lon = winning.centroidLon

        val spreadMeters = bestCluster.maxOfOrNull { hit ->
            CustomMapPlace.haversineMeters(lat, lon, hit.anchor.latitude, hit.anchor.longitude)
        } ?: 0.0

        val acc = (spreadMeters * 0.6 + if (topHit.similarity >= 0.88f) 45.0 else 140.0)
            .coerceIn(30.0, 1_500.0)
        val baseConf = ((topHit.similarity - 0.65f) / 0.30f).coerceIn(0.25f, 0.88f)
        val multiBonus = if (bestCluster.size >= 3) 0.08f else if (bestCluster.size == 2) 0.04f else 0f
        val conf = (baseConf * (0.65 + 0.35 * consensusRatio) + multiBonus).toFloat().coerceIn(0.38f, 0.92f)
        val matchedPlace = customPlaces.firstOrNull { it.contains(lat, lon) }
        val pct = (topHit.similarity * 100f).toInt()

        return LocationSignalCandidate(
            latitude = lat,
            longitude = lon,
            accuracyMeters = acc,
            confidence = conf,
            source = LocationEvidenceSource.VISUAL_SIMILARITY,
            placeName = matchedPlace?.name,
            reasoning = "Matched ${bestCluster.size} visually similar geotagged photo${if (bestCluster.size == 1) "" else "s"} (${pct}% similarity)",
            clues = listOfNotNull(
                "Visual match ($pct%)",
                if (bestCluster.size > 1) "${bestCluster.size} agreeing scenes" else null,
                matchedPlace?.name
            ),
            supportingMediaUris = bestCluster.take(5).map { it.anchor.mediaUri }
        )
    }

    /**
     * Signal 3: OCR, AI description, and folder/filename place-clue extractor.
     *
     * Resolution order:
     * 1. User's saved [CustomMapPlace] names (100% offline).
     * 2. [OfflineGeoNamesIndex] exact/alias gazetteer match on OCR phrases & folder names (100% offline).
     * 3. Online regional bounded Android [Geocoder] for long-tail streets/businesses when allowed.
     * 4. Cached reverse-geocode buckets fallback (100% offline).
     */
    data class CachedBucketPlace(
        val placeName: String,
        val latitude: Double,
        val longitude: Double
    )

    /**
     * Loads all cached reverse-geocode buckets ONCE per batch into an O(1) lowercase lookup map,
     * eliminating per-photo SQLite table dumps.
     */
    fun loadGeocodeBucketsByLowerName(context: Context): Map<String, CachedBucketPlace> {
        return runCatching {
            PlaceLocationResolver.hydrateFromDisk(context)
            val buckets = PhotoMapLocationCache.getInstance(context).loadAllGeocodeBuckets()
            val map = HashMap<String, CachedBucketPlace>(buckets.size)
            for ((key, place) in buckets) {
                val pName = place.placeName.trim()
                if (pName.isBlank()) continue
                val lower = pName.lowercase(Locale.ROOT)
                if (map.containsKey(lower)) continue
                val coords = key.split(',')
                val lat = coords.getOrNull(0)?.toDoubleOrNull()?.div(100.0) ?: continue
                val lon = coords.getOrNull(1)?.toDoubleOrNull()?.div(100.0) ?: continue
                if (CustomMapPlace.isValidCoordinate(lat, lon)) {
                    map[lower] = CachedBucketPlace(pName, lat, lon)
                }
            }
            map
        }.getOrDefault(emptyMap())
    }

    fun estimateFromTextAndMetadataClues(
        context: Context,
        item: MediaItem,
        customPlaces: List<CustomMapPlace>,
        allowOnlineGeocoder: Boolean = true,
        priorLat: Double? = null,
        priorLon: Double? = null,
        preloadedGeocodeBuckets: Map<String, CachedBucketPlace>? = null
    ): LocationSignalCandidate? {
        val ocrText = runCatching {
            TesseractOcr.readCachedResults(context, Uri.parse(item.uri))
                .mapNotNull { it.text.takeIf { t -> t.isNotBlank() } }
                .joinToString("\n")
        }.getOrDefault("")

        val aiAnalysis = runCatching {
            AiMetadataStore.getInstance(context).getAnalysis(item.uri)
        }.getOrNull()

        val combinedText = buildString {
            if (ocrText.isNotBlank()) append(ocrText).append('\n')
            if (aiAnalysis != null) {
                if (aiAnalysis.title.isNotBlank()) append(aiAnalysis.title).append('\n')
                if (aiAnalysis.description.isNotBlank()) append(aiAnalysis.description).append('\n')
                if (aiAnalysis.tags.isNotEmpty()) append(aiAnalysis.tags.joinToString(" ")).append('\n')
            }
        }

        // 1. Direct match against user's Custom Places in OCR / AI text / folder path
        val folderSegments = item.relativePath
            .split('/', '\\')
            .map { it.trim() }
            .filter { it.length >= 3 && it.lowercase(Locale.ROOT) !in GENERIC_FOLDER_WORDS }

        val customMatch = customPlaces.firstOrNull { place ->
            val pName = place.name.trim()
            pName.length >= 3 && (
                combinedText.contains(pName, ignoreCase = true) ||
                    folderSegments.any { it.equals(pName, ignoreCase = true) }
                )
        }
        if (customMatch != null) {
            val pt = customMatch.labelPoint()
            val fromOcr = combinedText.contains(customMatch.name, ignoreCase = true)
            return LocationSignalCandidate(
                latitude = pt.latitude,
                longitude = pt.longitude,
                accuracyMeters = customMatch.radiusMeters.coerceIn(100.0, 2_500.0),
                confidence = if (fromOcr) 0.78f else 0.62f,
                source = if (fromOcr) LocationEvidenceSource.OCR_TEXT_CLUE else LocationEvidenceSource.FILENAME_FOLDER_CLUE,
                placeName = customMatch.name,
                reasoning = if (fromOcr) {
                    "Text in image mentions saved place \"${customMatch.name}\""
                } else {
                    "Folder name matches saved place \"${customMatch.name}\""
                },
                clues = listOf(customMatch.name)
            )
        }

        // 2. Offline GeoNames gazetteer lookup on OCR/AI text (zero network)
        if (combinedText.isNotBlank()) {
            val offlineTextMatch = OfflineGeoNamesIndex.findByName(combinedText, priorLat, priorLon)
            if (offlineTextMatch != null) {
                return LocationSignalCandidate(
                    latitude = offlineTextMatch.latitude,
                    longitude = offlineTextMatch.longitude,
                    accuracyMeters = offlineTextMatch.defaultAccuracyMeters,
                    confidence = if (offlineTextMatch.isLandmark) 0.76f else 0.62f,
                    source = LocationEvidenceSource.OCR_TEXT_CLUE,
                    placeName = offlineTextMatch.displayName,
                    reasoning = "Offline gazetteer matched \"${offlineTextMatch.name}\" in image text",
                    clues = listOf("GeoNames: ${offlineTextMatch.name}")
                )
            }
        }

        // 3. Extract structured place/landmark phrases from OCR text with regional bounded geocoding
        val extractedPhrases = extractPlaceCluePhrases(ocrText)
        if (extractedPhrases.isNotEmpty() && allowOnlineGeocoder && Geocoder.isPresent()) {
            for (phrase in extractedPhrases) {
                val resolved = GeoPhysicsVerifier.geocodeWithRegionalPrior(
                    context = context,
                    query = phrase,
                    priorLat = priorLat,
                    priorLon = priorLon
                )
                if (resolved != null && CustomMapPlace.isValidCoordinate(resolved.latitude, resolved.longitude)) {
                    val label = listOfNotNull(
                        resolved.featureName?.takeIf { it.isNotBlank() },
                        resolved.locality?.takeIf { it.isNotBlank() },
                        resolved.adminArea?.takeIf { it.isNotBlank() }
                    ).distinct().take(2).joinToString(", ").ifBlank { phrase }
                    return LocationSignalCandidate(
                        latitude = resolved.latitude,
                        longitude = resolved.longitude,
                        accuracyMeters = 600.0,
                        confidence = 0.68f,
                        source = LocationEvidenceSource.OCR_TEXT_CLUE,
                        placeName = label,
                        reasoning = "Sign/text clue \"$phrase\" geocoded to $label",
                        clues = listOf("OCR: $phrase")
                    )
                }
            }
        }

        // 4. Offline GeoNames & cached reverse-geocode bucket lookup on folder segments
        if (folderSegments.isNotEmpty()) {
            for (segment in folderSegments.asReversed()) {
                val offlineFolder = OfflineGeoNamesIndex.findByName(segment, priorLat, priorLon)
                if (offlineFolder != null) {
                    return LocationSignalCandidate(
                        latitude = offlineFolder.latitude,
                        longitude = offlineFolder.longitude,
                        accuracyMeters = offlineFolder.defaultAccuracyMeters,
                        confidence = if (offlineFolder.isLandmark) 0.62f else 0.50f,
                        source = LocationEvidenceSource.FILENAME_FOLDER_CLUE,
                        placeName = offlineFolder.displayName,
                        reasoning = "Folder \"$segment\" matched offline place ${offlineFolder.displayName}",
                        clues = listOf("Folder: $segment")
                    )
                }
            }

            val bucketIndex = preloadedGeocodeBuckets ?: loadGeocodeBucketsByLowerName(context)
            for (segment in folderSegments.asReversed()) {
                val match = bucketIndex[segment.lowercase(Locale.ROOT)]
                if (match != null) {
                    return LocationSignalCandidate(
                        latitude = match.latitude,
                        longitude = match.longitude,
                        accuracyMeters = 3_500.0,
                        confidence = 0.48f,
                        source = LocationEvidenceSource.FILENAME_FOLDER_CLUE,
                        placeName = match.placeName,
                        reasoning = "Folder \"$segment\" matches known place ${match.placeName}",
                        clues = listOf("Folder: $segment")
                    )
                }
            }
        }

        return null
    }

    /**
     * Loads a compact mapping of `mediaUri -> Set<personId>` from [FaceClusterStore] once per batch
     * so [buildRoutinePriorModel] and [estimateFromRoutinePrior] can condition routine places on
     * accompanying people (e.g. family at home vs. colleagues at office).
     */
    fun loadPersonIdsByMediaUri(context: Context): Map<String, Set<String>> {
        return runCatching {
            val store = FaceClusterStore.getInstance(context)
            val engineId = FaceRecognitionSettings.getActiveEngine(context)
            val people = store.loadAllPeopleCached(engineId)
            if (people.isEmpty()) return emptyMap()
            val map = HashMap<String, MutableSet<String>>(256)
            for (person in people) {
                val pid = person.id.takeIf { it.isNotBlank() } ?: continue
                val uris = runCatching { store.mediaUrisForPerson(pid) }.getOrDefault(emptySet())
                for (u in uris) {
                    map.getOrPut(u) { HashSet(2) }.add(pid)
                }
            }
            map
        }.getOrDefault(emptyMap())
    }

    /**
     * Signal 4: Social co-occurrence prior via [FaceClusterStore].
     */
    /**
     * Preloaded in-memory social graph index built ONCE per batch for O(log N) binary-search
     * co-occurrence lookups with zero per-photo SQLite queries and no artificial person caps.
     */
    class SocialCooccurrenceIndex(
        val personIdsByMediaUri: Map<String, Set<String>>,
        val sortedAnchorsByPersonId: Map<String, List<RealAnchorRecord>>,
        val displayNameByPersonId: Map<String, String>
    )

    fun loadSocialCooccurrenceIndex(
        context: Context,
        realGeoByUri: Map<String, RealAnchorRecord>
    ): SocialCooccurrenceIndex {
        return runCatching {
            val store = FaceClusterStore.getInstance(context)
            val engineId = FaceRecognitionSettings.getActiveEngine(context)
            val people = store.loadAllPeopleCached(engineId)
            if (people.isEmpty()) {
                return SocialCooccurrenceIndex(emptyMap(), emptyMap(), emptyMap())
            }
            val personIdsByUri = HashMap<String, MutableSet<String>>(256)
            val anchorsByPerson = HashMap<String, List<RealAnchorRecord>>(people.size)
            val namesByPerson = HashMap<String, String>(people.size)
            for (person in people) {
                val pid = person.id.takeIf { it.isNotBlank() } ?: continue
                person.displayName.takeIf { it.isNotBlank() }?.let { namesByPerson[pid] = it }
                val uris = runCatching { store.mediaUrisForPerson(pid) }.getOrDefault(emptySet())
                if (uris.isEmpty()) continue
                val geoAnchors = ArrayList<RealAnchorRecord>()
                for (u in uris) {
                    personIdsByUri.getOrPut(u) { HashSet(2) }.add(pid)
                    realGeoByUri[u]?.let { geoAnchors.add(it) }
                }
                if (geoAnchors.isNotEmpty()) {
                    geoAnchors.sortBy { it.timestampMs }
                    anchorsByPerson[pid] = geoAnchors
                }
            }
            SocialCooccurrenceIndex(personIdsByUri, anchorsByPerson, namesByPerson)
        }.getOrDefault(SocialCooccurrenceIndex(emptyMap(), emptyMap(), emptyMap()))
    }

    fun estimateFromSocialCooccurrence(
        context: Context,
        item: MediaItem,
        targetTimestampMs: Long,
        realGeoByUri: Map<String, RealAnchorRecord>,
        preloadedIndex: SocialCooccurrenceIndex? = null
    ): LocationSignalCandidate? {
        if (targetTimestampMs < MIN_VALID_EPOCH_MS || realGeoByUri.isEmpty()) return null

        var bestAnchor: RealAnchorRecord? = null
        var bestGap = Long.MAX_VALUE
        var bestPersonLabel: String? = null

        if (preloadedIndex != null) {
            val personIds = preloadedIndex.personIdsByMediaUri[item.uri] ?: return null
            for (pid in personIds) {
                val sorted = preloadedIndex.sortedAnchorsByPersonId[pid] ?: continue
                // Binary search nearest timestamp in O(log N)
                var lo = 0
                var hi = sorted.size
                while (lo < hi) {
                    val mid = (lo + hi) ushr 1
                    if (sorted[mid].timestampMs < targetTimestampMs) lo = mid + 1 else hi = mid
                }
                for (idx in (lo - 1)..(lo + 1)) {
                    if (idx !in sorted.indices) continue
                    val anchor = sorted[idx]
                    if (anchor.mediaUri == item.uri) continue
                    val gap = abs(anchor.timestampMs - targetTimestampMs)
                    if (gap <= SOCIAL_WINDOW_MS && gap < bestGap) {
                        bestGap = gap
                        bestAnchor = anchor
                        bestPersonLabel = preloadedIndex.displayNameByPersonId[pid]
                    }
                }
            }
        } else {
            val store = runCatching { FaceClusterStore.getInstance(context) }.getOrNull() ?: return null
            val engineId = FaceRecognitionSettings.getActiveEngine(context)
            val faces = runCatching { store.facesForMedia(item.uri, engineId) }.getOrDefault(emptyList())
            val personIds = faces.mapNotNull { it.personId?.takeIf { id -> id.isNotBlank() } }.distinct()
            if (personIds.isEmpty()) return null
            for (pid in personIds) {
                val uris = runCatching { store.mediaUrisForPerson(pid) }.getOrDefault(emptySet())
                for (u in uris) {
                    if (u == item.uri) continue
                    val anchor = realGeoByUri[u] ?: continue
                    val gap = abs(anchor.timestampMs - targetTimestampMs)
                    if (gap <= SOCIAL_WINDOW_MS && gap < bestGap) {
                        bestGap = gap
                        bestAnchor = anchor
                    }
                }
            }
            if (bestAnchor != null) {
                val names = runCatching { store.namedPeopleForMedia(item.uri, engineId) }.getOrDefault(emptyList())
                bestPersonLabel = names.firstOrNull()?.takeIf { it.isNotBlank() }
            }
        }

        val closestAnchor = bestAnchor ?: return null
        val gapSec = bestGap / 1000.0
        val acc = (closestAnchor.accuracyMeters + gapSec * 0.45 + 100.0).coerceIn(80.0, 3_000.0)
        val conf = (0.64 * exp(-gapSec / 7_200.0)).toFloat().coerceIn(0.32f, 0.66f)
        val personLabel = bestPersonLabel ?: "Same person"

        return LocationSignalCandidate(
            latitude = closestAnchor.latitude,
            longitude = closestAnchor.longitude,
            accuracyMeters = acc,
            confidence = conf,
            source = LocationEvidenceSource.SOCIAL_COOCCURRENCE,
            reasoning = "$personLabel also photographed ${formatDurationGap(gapSec)} away with GPS",
            clues = listOf("People: $personLabel"),
            supportingMediaUris = listOf(closestAnchor.mediaUri)
        )
    }

    internal fun extractPlaceCluePhrases(ocrText: String): List<String> {
        if (ocrText.isBlank()) return emptyList()
        val found = LinkedHashSet<String>()
        for (pattern in OCR_PLACE_PATTERNS) {
            for (match in pattern.findAll(ocrText)) {
                val cleaned = match.value.replace(Regex("\\s+"), " ").trim()
                if (cleaned.length in 5..48) {
                    found.add(cleaned)
                }
            }
        }
        return found.toList()
    }

    internal fun weightedSphericalCentroid(
        points: List<Triple<Double, Double, Double>>
    ): Pair<Double, Double>? {
        if (points.isEmpty()) return null
        var x = 0.0
        var y = 0.0
        var z = 0.0
        var totalWeight = 0.0
        for ((lat, lon, weight) in points) {
            if (!weight.isFinite() || weight <= 0.0) continue
            val latRad = Math.toRadians(lat)
            val lonRad = Math.toRadians(lon)
            x += weight * cos(latRad) * cos(lonRad)
            y += weight * cos(latRad) * sin(lonRad)
            z += weight * sin(latRad)
            totalWeight += weight
        }
        if (totalWeight <= 0.0) return null
        val hyp = sqrt(x * x + y * y)
        val lat = Math.toDegrees(atan2(z, hyp))
        val lon = Math.toDegrees(atan2(y, x))
        return if (CustomMapPlace.isValidCoordinate(lat, lon)) lat to lon else null
    }

    private fun interpolateLongitude(lon1: Double, lon2: Double, alpha: Double): Double {
        var delta = lon2 - lon1
        if (delta > 180.0) delta -= 360.0
        if (delta < -180.0) delta += 360.0
        return CustomMapPlace.normalizeLongitude(lon1 + alpha * delta)
    }

    internal fun formatDurationGap(seconds: Double): String {
        val s = seconds.coerceAtLeast(0.0).toLong()
        return when {
            s < 60L -> "${s}s"
            s < 3_600L -> "${s / 60L} min"
            else -> String.format(Locale.US, "%.1f hr", s / 3600.0)
        }
    }

    internal fun formatDistance(meters: Double): String {
        return if (meters >= 1000.0) {
            String.format(Locale.US, "%.1f km", meters / 1000.0)
        } else {
            "${meters.toInt()} m"
        }
    }

    // ─────────────────────────────────────────────────────────────────────────────────────────────
    // Signal 6: On-Device Spatio-Temporal Routine & Social Bayesian Prior
    // ─────────────────────────────────────────────────────────────────────────────────────────────

    private class MutablePlaceAcc(
        val id: String,
        val name: String,
        var sumLat: Double = 0.0,
        var sumLon: Double = 0.0,
        var radiusMeters: Double = 180.0,
        var count: Int = 0,
        val days: HashSet<Int> = HashSet(),
        val bucketCounts: HashMap<Int, Int> = HashMap(),
        val personCounts: HashMap<String, Int> = HashMap()
    )

    data class RoutinePlaceNode(
        val id: String,
        val name: String,
        val latitude: Double,
        val longitude: Double,
        val radiusMeters: Double,
        val totalVisits: Int,
        val distinctDays: Int,
        val timeBucketCounts: Map<Int, Int>,
        val personCounts: Map<String, Int>
    )

    data class RoutinePriorModel(
        val places: List<RoutinePlaceNode>,
        val totalObservations: Int,
        val timeBucketTotals: Map<Int, Int>,
        val personTotals: Map<String, Int>
    )

    private fun routineTimeBucket(timestampMs: Long, timeZone: TimeZone = TimeZone.getDefault()): Int {
        val cal = Calendar.getInstance(timeZone).apply { timeInMillis = timestampMs }
        val dow = cal.get(Calendar.DAY_OF_WEEK)
        val isWeekend = (dow == Calendar.SATURDAY || dow == Calendar.SUNDAY)
        val hourBlock = cal.get(Calendar.HOUR_OF_DAY) / 4 // 0..5 (4-hour blocks)
        return (if (isWeekend) 6 else 0) + hourBlock
    }

    private fun routineDayKey(timestampMs: Long, timeZone: TimeZone = TimeZone.getDefault()): Int {
        val cal = Calendar.getInstance(timeZone).apply { timeInMillis = timestampMs }
        return cal.get(Calendar.YEAR) * 1000 + cal.get(Calendar.DAY_OF_YEAR)
    }

    /**
     * Builds a purely local, privacy-preserving Naive Bayes routine model
     * `P(Place | isWeekend, hourBucket, co-occurring people)` from verified real GPS and
     * user-confirmed ground-truth anchors. Only places visited on >= 3 distinct days (>= 4 photos)
     * qualify so one-off trips never become false routines.
     */
    fun buildRoutinePriorModel(
        anchors: List<RealAnchorRecord>,
        customPlaces: List<CustomMapPlace> = emptyList(),
        personIdsByMediaUri: Map<String, Set<String>> = emptyMap(),
        timeZone: TimeZone = TimeZone.getDefault()
    ): RoutinePriorModel {
        if (anchors.size < 4) return RoutinePriorModel(emptyList(), 0, emptyMap(), emptyMap())



        val buckets = LinkedHashMap<String, MutablePlaceAcc>()
        val timeTotals = HashMap<Int, Int>()
        val personTotals = HashMap<String, Int>()
        var totalObs = 0
        // Reuse a single Calendar instance across all anchors (eliminates 50k+ GregorianCalendar allocations)
        val cal = Calendar.getInstance(timeZone)

        for (anchor in anchors) {
            if (anchor.timestampMs < MIN_VALID_EPOCH_MS) continue
            val matchedCustom = customPlaces.firstOrNull { it.contains(anchor.latitude, anchor.longitude) }
            val placeKey: String
            val acc: MutablePlaceAcc
            if (matchedCustom != null) {
                placeKey = "custom:${matchedCustom.id}"
                acc = buckets.getOrPut(placeKey) {
                    MutablePlaceAcc(
                        id = placeKey,
                        name = matchedCustom.name,
                        radiusMeters = matchedCustom.radiusMeters.coerceIn(60.0, 500.0)
                    )
                }
            } else {
                // ~300 m grid cell for recurring unnamed routines (home / office / campus)
                val latCell = kotlin.math.round(anchor.latitude * 350.0).toInt()
                val lonCell = kotlin.math.round(anchor.longitude * 350.0).toInt()
                placeKey = "cell:$latCell:$lonCell"
                // Resolve OfflineGeoNamesIndex lazily ONLY when a new grid cell is first created
                acc = buckets.getOrPut(placeKey) {
                    val resolvedName = OfflineGeoNamesIndex.nearestPlace(anchor.latitude, anchor.longitude)?.name
                        ?: "Frequent spot"
                    MutablePlaceAcc(id = placeKey, name = resolvedName, radiusMeters = 220.0)
                }
            }

            acc.sumLat += anchor.latitude
            acc.sumLon += anchor.longitude
            acc.count++
            cal.timeInMillis = anchor.timestampMs
            acc.days.add(cal.get(Calendar.YEAR) * 1000 + cal.get(Calendar.DAY_OF_YEAR))

            val dow = cal.get(Calendar.DAY_OF_WEEK)
            val isWeekend = (dow == Calendar.SATURDAY || dow == Calendar.SUNDAY)
            val tBucket = (if (isWeekend) 6 else 0) + (cal.get(Calendar.HOUR_OF_DAY) / 4)
            acc.bucketCounts[tBucket] = (acc.bucketCounts[tBucket] ?: 0) + 1
            timeTotals[tBucket] = (timeTotals[tBucket] ?: 0) + 1

            val people = personIdsByMediaUri[anchor.mediaUri].orEmpty()
            for (pid in people) {
                acc.personCounts[pid] = (acc.personCounts[pid] ?: 0) + 1
                personTotals[pid] = (personTotals[pid] ?: 0) + 1
            }
            totalObs++
        }

        val qualifying = buckets.values
            .filter { it.count >= 4 && it.days.size >= 3 }
            .map { acc ->
                RoutinePlaceNode(
                    id = acc.id,
                    name = acc.name,
                    latitude = acc.sumLat / acc.count,
                    longitude = acc.sumLon / acc.count,
                    radiusMeters = acc.radiusMeters,
                    totalVisits = acc.count,
                    distinctDays = acc.days.size,
                    timeBucketCounts = acc.bucketCounts,
                    personCounts = acc.personCounts
                )
            }

        return RoutinePriorModel(
            places = qualifying,
            totalObservations = totalObs,
            timeBucketTotals = timeTotals,
            personTotals = personTotals
        )
    }

    /**
     * Evaluates the on-device Naive Bayes routine & social prior for a target timestamp and
     * optional set of detected person IDs. Enforces a strict dominance gate (posterior >= 0.72,
     * >= 2.5x runner-up, >= 4 slot visits) so ambiguous schedules cleanly abstain.
     */
    fun estimateFromRoutinePrior(
        targetTimestampMs: Long?,
        targetPersonIds: Set<String> = emptySet(),
        model: RoutinePriorModel,
        timeZone: TimeZone = TimeZone.getDefault()
    ): LocationSignalCandidate? {
        if (targetTimestampMs == null || targetTimestampMs < MIN_VALID_EPOCH_MS) return null
        if (model.places.isEmpty() || model.totalObservations < 4) return null

        val tBucket = routineTimeBucket(targetTimestampMs, timeZone)
        val bucketObs = model.timeBucketTotals[tBucket] ?: 0
        if (bucketObs < 4 && targetPersonIds.isEmpty()) return null

        val numPlaces = model.places.size
        val alpha = 1.0
        val logScores = DoubleArray(numPlaces)

        for (i in model.places.indices) {
            val place = model.places[i]
            val prior = (place.totalVisits + alpha) / (model.totalObservations + alpha * numPlaces)
            var logP = kotlin.math.ln(prior)

            // P(timeBucket | place) with Laplace smoothing across 12 weekday/weekend 4-hour buckets
            val pTimeGivenPlace = ((place.timeBucketCounts[tBucket] ?: 0) + alpha) / (place.totalVisits + alpha * 12.0)
            logP += kotlin.math.ln(pTimeGivenPlace)

            // P(person | place) for each recognized person in the photo
            var matchedPeople = 0
            for (pid in targetPersonIds) {
                val pTotal = model.personTotals[pid] ?: continue
                if (pTotal < 2) continue
                val pPersonGivenPlace = ((place.personCounts[pid] ?: 0) + 0.5) / (place.totalVisits + 1.0)
                logP += kotlin.math.ln(pPersonGivenPlace)
                matchedPeople++
            }
            logScores[i] = logP
        }

        val maxLog = logScores.maxOrNull() ?: return null
        val weights = DoubleArray(numPlaces) { exp(logScores[it] - maxLog) }
        val sumWeights = weights.sum().takeIf { it > 0.0 } ?: return null
        val posteriors = DoubleArray(numPlaces) { weights[it] / sumWeights }

        var bestIdx = 0
        var secondBest = 0.0
        for (i in posteriors.indices) {
            if (posteriors[i] > posteriors[bestIdx]) {
                secondBest = posteriors[bestIdx]
                bestIdx = i
            } else if (i != bestIdx && posteriors[i] > secondBest) {
                secondBest = posteriors[i]
            }
        }

        val bestPosterior = posteriors[bestIdx]
        val bestPlace = model.places[bestIdx]
        val bestSlotCount = bestPlace.timeBucketCounts[tBucket] ?: 0
        val hasStrongSocialMatch = targetPersonIds.any { (bestPlace.personCounts[it] ?: 0) >= 3 }

        if (bestPosterior < 0.72) return null
        if (numPlaces > 1 && secondBest > 0.0 && bestPosterior / secondBest < 2.5) return null
        if (bestSlotCount < 4 && !hasStrongSocialMatch) return null

        val calibratedConfidence = (0.46 + (bestPosterior - 0.72) * 0.78).toFloat().coerceIn(0.46f, 0.68f)
        val clues = buildList {
            add("Routine (${bestPlace.distinctDays} days)")
            if (hasStrongSocialMatch) add("Recurring people")
        }
        return LocationSignalCandidate(
            latitude = bestPlace.latitude,
            longitude = bestPlace.longitude,
            accuracyMeters = bestPlace.radiusMeters.coerceIn(80.0, 500.0),
            confidence = calibratedConfidence,
            source = LocationEvidenceSource.ROUTINE_PRIOR,
            placeName = bestPlace.name,
            reasoning = "Matches recurring routine at ${bestPlace.name} (${(bestPosterior * 100).toInt()}% prior across ${bestPlace.distinctDays} days)",
            clues = clues
        )
    }

    // ─────────────────────────────────────────────────────────────────────────────────────────────
    // Signal 7: On-Device Calendar Event Cross-Check (Strictly Opt-In)
    // ─────────────────────────────────────────────────────────────────────────────────────────────

    data class CalendarEventSnapshot(
        val title: String,
        val location: String,
        val startMillis: Long,
        val endMillis: Long,
        val allDay: Boolean = false
    )

    private val VIRTUAL_LOCATION_MARKERS = listOf(
        "zoom.us", "meet.google.com", "teams.microsoft.com", "webex.com",
        "http://", "https://", "zoom meeting", "google meet", "microsoft teams",
        "online", "virtual", "remote", "phone call", "discord", "slack huddle"
    )

    fun isOnlineOrVirtualLocation(raw: String): Boolean {
        val lower = raw.trim().lowercase(Locale.ROOT)
        if (lower.length < 3) return true
        return VIRTUAL_LOCATION_MARKERS.any { lower.contains(it) }
    }

    /**
     * Pure deterministic matcher (unit-testable) resolving overlapping physical calendar event
     * locations against [customPlaces], [OfflineGeoNamesIndex], and optional regional geocoding.
     */
    fun matchCalendarEventLocation(
        events: List<CalendarEventSnapshot>,
        customPlaces: List<CustomMapPlace> = emptyList(),
        allowOnlineGeocoder: Boolean = false,
        context: Context? = null,
        priorLat: Double? = null,
        priorLon: Double? = null
    ): LocationSignalCandidate? {
        for (ev in events) {
            if (ev.allDay) continue
            val rawLoc = ev.location.trim()
            if (rawLoc.isBlank() || isOnlineOrVirtualLocation(rawLoc)) continue

            // 1. Direct match against user's CustomMapPlaces (instant, exact building radius)
            val customMatch = customPlaces.firstOrNull { place ->
                val pLower = place.name.trim().lowercase(Locale.ROOT)
                pLower.length >= 3 && (rawLoc.lowercase(Locale.ROOT).contains(pLower) || pLower.contains(rawLoc.lowercase(Locale.ROOT)))
            }
            if (customMatch != null) {
                return LocationSignalCandidate(
                    latitude = customMatch.latitude,
                    longitude = customMatch.longitude,
                    accuracyMeters = customMatch.radiusMeters.coerceIn(40.0, 400.0),
                    confidence = 0.84f,
                    source = LocationEvidenceSource.CALENDAR_EVENT,
                    placeName = customMatch.name,
                    reasoning = "Overlapping calendar event '${ev.title.ifBlank { customMatch.name }}' at ${customMatch.name}",
                    clues = listOf("Calendar event", customMatch.name)
                )
            }

            // 2. Instant offline gazetteer lookup
            val offlineHit = OfflineGeoNamesIndex.findByName(rawLoc)
            if (offlineHit != null) {
                return LocationSignalCandidate(
                    latitude = offlineHit.latitude,
                    longitude = offlineHit.longitude,
                    accuracyMeters = if (offlineHit.isLandmark) 250.0 else 2_500.0,
                    confidence = if (offlineHit.isLandmark) 0.78f else 0.62f,
                    source = LocationEvidenceSource.CALENDAR_EVENT,
                    placeName = offlineHit.displayName,
                    reasoning = "Overlapping calendar event '${ev.title.ifBlank { rawLoc }}' at ${offlineHit.displayName}",
                    clues = listOf("Calendar event", offlineHit.name)
                )
            }

            // 3. Optional regional-prior bounded Android Geocoder lookup
            if (allowOnlineGeocoder && context != null) {
                val geocoded = GeoPhysicsVerifier.geocodeWithRegionalPrior(
                    context = context,
                    query = rawLoc,
                    priorLat = priorLat,
                    priorLon = priorLon,
                    priorRadiusDeg = 2.0
                )
                if (geocoded != null) {
                    return LocationSignalCandidate(
                        latitude = geocoded.latitude,
                        longitude = geocoded.longitude,
                        accuracyMeters = 180.0,
                        confidence = 0.76f,
                        source = LocationEvidenceSource.CALENDAR_EVENT,
                        placeName = rawLoc,
                        reasoning = "Overlapping calendar event '${ev.title.ifBlank { rawLoc }}' at $rawLoc",
                        clues = listOf("Calendar event", rawLoc)
                    )
                }
            }
        }
        return null
    }

    /**
     * Queries local Android [CalendarContract.Instances] for physical events overlapping
     * [targetTimestampMs] (±15 min). Strictly requires user-granted `READ_CALENDAR` permission;
     * returns `null` silently if permission is not granted.
     */
    /**
     * Preloads all non-all-day physical calendar events within `[startMs, endMs]` ONCE per batch
     * (sorted by `startMillis`), eliminating per-photo Binder IPC queries to CalendarProvider.
     */
    fun loadCalendarEventsForRange(
        context: Context,
        startMs: Long,
        endMs: Long
    ): List<CalendarEventSnapshot> {
        if (endMs < startMs) return emptyList()
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
            return emptyList()
        }
        val events = ArrayList<CalendarEventSnapshot>()
        try {
            val builder = CalendarContract.Instances.CONTENT_URI.buildUpon()
            android.content.ContentUris.appendId(builder, startMs)
            android.content.ContentUris.appendId(builder, endMs)
            val projection = arrayOf(
                CalendarContract.Instances.TITLE,
                CalendarContract.Instances.EVENT_LOCATION,
                CalendarContract.Instances.BEGIN,
                CalendarContract.Instances.END,
                CalendarContract.Instances.ALL_DAY
            )
            context.contentResolver.query(builder.build(), projection, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val title = c.getString(0).orEmpty()
                    val loc = c.getString(1).orEmpty()
                    val begin = c.getLong(2)
                    val end = c.getLong(3)
                    val allDay = c.getInt(4) != 0
                    if (!allDay && loc.isNotBlank() && !isOnlineOrVirtualLocation(loc)) {
                        events.add(CalendarEventSnapshot(title, loc, begin, end, allDay = false))
                    }
                }
            }
        } catch (_: Throwable) {
            return emptyList()
        }
        events.sortBy { it.startMillis }
        return events
    }

    fun estimateFromCalendarEvents(
        context: Context,
        targetTimestampMs: Long?,
        customPlaces: List<CustomMapPlace> = emptyList(),
        allowOnlineGeocoder: Boolean = false,
        priorLat: Double? = null,
        priorLon: Double? = null,
        preloadedEvents: List<CalendarEventSnapshot>? = null
    ): LocationSignalCandidate? {
        if (targetTimestampMs == null || targetTimestampMs < MIN_VALID_EPOCH_MS) return null
        val padMs = 15L * 60_000L
        val events: List<CalendarEventSnapshot> = if (preloadedEvents != null) {
            if (preloadedEvents.isEmpty()) return null
            // Binary search for first event whose startMillis > targetTimestampMs + padMs
            var lo = 0
            var hi = preloadedEvents.size
            val upper = targetTimestampMs + padMs
            val lower = targetTimestampMs - padMs
            while (lo < hi) {
                val mid = (lo + hi) ushr 1
                if (preloadedEvents[mid].startMillis <= upper) lo = mid + 1 else hi = mid
            }
            val matched = ArrayList<CalendarEventSnapshot>(2)
            var i = lo - 1
            while (i >= 0) {
                val ev = preloadedEvents[i]
                if (ev.endMillis >= lower) {
                    matched.add(ev)
                } else if (targetTimestampMs - ev.startMillis > 24L * 3_600_000L) {
                    break
                }
                i--
            }
            matched
        } else {
            loadCalendarEventsForRange(context, targetTimestampMs - padMs, targetTimestampMs + padMs)
        }
        if (events.isEmpty()) return null
        return matchCalendarEventLocation(
            events = events,
            customPlaces = customPlaces,
            allowOnlineGeocoder = allowOnlineGeocoder,
            context = context,
            priorLat = priorLat,
            priorLon = priorLon
        )
    }
}
