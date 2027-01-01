package com.amresalehin.emre.gallery.map

import android.content.Context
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
        maxResults: Int = 50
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
        return hits.take(maxResults)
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

            // Subcase A2: Plausible ground travel (walking / car / train)
            // Block cross-device route interpolation over >2 km (different devices may be with different people)
            if (impliedSpeedMps <= MAX_PLAUSIBLE_GROUND_SPEED_MPS && distMeters <= 50_000.0) {
                if (bothDifferentCamera && distMeters > 2_000.0) return null
                val lat = prev.latitude + alpha * (next.latitude - prev.latitude)
                val lon = interpolateLongitude(prev.longitude, next.longitude, alpha)
                val minGapSec = min(prevGapMs, nextGapMs) / 1000.0
                val bridgeUncertainty = distMeters * min(alpha, 1.0 - alpha) * 0.6
                val acc = (max(prev.accuracyMeters, next.accuracyMeters) + bridgeUncertainty + 40.0)
                    .coerceIn(35.0, 5_000.0)
                val camDelta = if (sameCamera) 0.03f else if (bothDifferentCamera) -0.10f else 0f
                val conf = (0.82 * exp(-minGapSec / 3600.0) * exp(-distMeters / 25_000.0) + camDelta)
                    .toFloat()
                    .coerceIn(0.35f, 0.87f)
                return LocationSignalCandidate(
                    latitude = lat,
                    longitude = lon,
                    accuracyMeters = acc,
                    confidence = conf,
                    source = LocationEvidenceSource.TEMPORAL_ANCHOR,
                    reasoning = "Interpolated along route between photos taken ${formatDurationGap(minGapSec)} away (${formatDistance(distMeters)} apart)",
                    clues = listOfNotNull("Route interpolation", if (sameCamera) "Same camera" else null),
                    supportingMediaUris = listOf(prev.mediaUri, next.mediaUri)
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
    fun estimateFromVisualPlaceRecognition(
        targetUri: String,
        allVectors: Map<String, QuantizedVector>,
        realGeoByUri: Map<String, RealAnchorRecord>,
        customPlaces: List<CustomMapPlace> = emptyList(),
        topK: Int = 12,
        targetTimestampMs: Long? = null,
        sortedAnchors: List<RealAnchorRecord> = emptyList()
    ): LocationSignalCandidate? {
        val queryVec = allVectors[targetUri] ?: return null
        if (realGeoByUri.isEmpty()) return null

        data class VisualGeoHit(
            val anchor: RealAnchorRecord,
            val similarity: Float
        )

        val topHits = ArrayList<VisualGeoHit>(topK + 1)
        var floorSim = VPR_MIN_SIMILARITY

        for ((uri, anchor) in realGeoByUri) {
            if (uri == targetUri) continue
            val candidateVec = allVectors[uri] ?: continue
            if (candidateVec.dim != queryVec.dim) continue
            val sim = SemanticVectorMath.dotProductQuantized(queryVec, candidateVec)
            if (sim < floorSim) continue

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
    fun estimateFromTextAndMetadataClues(
        context: Context,
        item: MediaItem,
        customPlaces: List<CustomMapPlace>,
        allowOnlineGeocoder: Boolean = true,
        priorLat: Double? = null,
        priorLon: Double? = null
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
            for (phrase in extractedPhrases.take(3)) {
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

            PlaceLocationResolver.hydrateFromDisk(context)
            val cache = PhotoMapLocationCache.getInstance(context)
            val buckets = runCatching { cache.loadAllGeocodeBuckets() }.getOrDefault(emptyMap())
            for (segment in folderSegments.asReversed()) {
                val match = buckets.entries.firstOrNull { (_, place) ->
                    place.placeName.equals(segment, ignoreCase = true)
                }
                if (match != null) {
                    val coords = match.key.split(',')
                    val lat = coords.getOrNull(0)?.toDoubleOrNull()?.div(100.0)
                    val lon = coords.getOrNull(1)?.toDoubleOrNull()?.div(100.0)
                    if (lat != null && lon != null && CustomMapPlace.isValidCoordinate(lat, lon)) {
                        return LocationSignalCandidate(
                            latitude = lat,
                            longitude = lon,
                            accuracyMeters = 3_500.0,
                            confidence = 0.48f,
                            source = LocationEvidenceSource.FILENAME_FOLDER_CLUE,
                            placeName = match.value.placeName,
                            reasoning = "Folder \"$segment\" matches known place ${match.value.placeName}",
                            clues = listOf("Folder: $segment")
                        )
                    }
                }
            }
        }

        return null
    }

    /**
     * Signal 4: Social co-occurrence prior via [FaceClusterStore].
     */
    fun estimateFromSocialCooccurrence(
        context: Context,
        item: MediaItem,
        targetTimestampMs: Long,
        realGeoByUri: Map<String, RealAnchorRecord>
    ): LocationSignalCandidate? {
        if (targetTimestampMs < MIN_VALID_EPOCH_MS || realGeoByUri.isEmpty()) return null
        val store = runCatching { FaceClusterStore.getInstance(context) }.getOrNull() ?: return null
        val engineId = FaceRecognitionSettings.getActiveEngine(context)
        val faces = runCatching { store.facesForMedia(item.uri, engineId) }.getOrDefault(emptyList())
        val personIds = faces.mapNotNull { it.personId?.takeIf { id -> id.isNotBlank() } }.distinct()
        if (personIds.isEmpty()) return null

        val nearbyHits = ArrayList<Pair<RealAnchorRecord, Long>>()
        for (pid in personIds.take(4)) {
            val uris = runCatching { store.mediaUrisForPerson(pid) }.getOrDefault(emptySet())
            for (u in uris) {
                if (u == item.uri) continue
                val anchor = realGeoByUri[u] ?: continue
                val gap = abs(anchor.timestampMs - targetTimestampMs)
                if (gap <= SOCIAL_WINDOW_MS) {
                    nearbyHits.add(anchor to gap)
                }
            }
        }
        if (nearbyHits.isEmpty()) return null

        val closest = nearbyHits.minByOrNull { it.second } ?: return null
        val gapSec = closest.second / 1000.0
        val acc = (closest.first.accuracyMeters + gapSec * 0.45 + 100.0).coerceIn(80.0, 3_000.0)
        val conf = (0.64 * exp(-gapSec / 7_200.0)).toFloat().coerceIn(0.32f, 0.66f)
        val names = runCatching { store.namedPeopleForMedia(item.uri, engineId) }.getOrDefault(emptyList())
        val personLabel = names.firstOrNull()?.takeIf { it.isNotBlank() } ?: "Same person"

        return LocationSignalCandidate(
            latitude = closest.first.latitude,
            longitude = closest.first.longitude,
            accuracyMeters = acc,
            confidence = conf,
            source = LocationEvidenceSource.SOCIAL_COOCCURRENCE,
            reasoning = "$personLabel also photographed ${formatDurationGap(gapSec)} away with GPS",
            clues = listOf("People: $personLabel"),
            supportingMediaUris = listOf(closest.first.mediaUri)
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
}
