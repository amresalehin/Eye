package com.amresalehin.emre.people.engine

import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Capture time and GPS location metadata for a media item used as supporting context
 * during identity matching.
 */
data class MediaRecognitionContext(
    val mediaUri: String,
    val captureTimeMillis: Long = 0L,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val isVideo: Boolean = false
) {
    val hasValidLocation: Boolean
        get() = latitude != null && longitude != null &&
            latitude.isFinite() && longitude.isFinite() &&
            latitude in -90.0..90.0 && longitude in -180.0..180.0 &&
            !(latitude == 0.0 && longitude == 0.0)
}

/**
 * Aggregated temporal/spatial history of an existing candidate person/cluster.
 */
data class CandidateClusterContext(
    val personId: String,
    val captureTimesMillis: List<Long> = emptyList(),
    val locations: List<Pair<Double, Double>> = emptyList(),
    val mediaUris: Set<String> = emptySet()
)

/**
 * Output of contextual evaluation for a single candidate match.
 */
data class ContextualMatchEvaluation(
    val rawEmbeddingDistance: Float,
    val adjustedDistance: Float,
    val contextBonus: Float,
    val timeEvidenceScore: Float,
    val locationEvidenceScore: Float,
    val sameMediaConflict: Boolean,
    val visuallyEligibleForContext: Boolean,
    val reason: String
)

/**
 * Contextual intelligence for face recognition.
 *
 * Core invariant:
 * Time and location are strictly SUPPORTING EVIDENCE, NEVER proof of identity.
 *
 * 1. Hard Visual Gate: If raw embedding cosine distance exceeds `maxDistance + MAX_VISUAL_SLACK`,
 *    contextual bonus is strictly 0.0f. Identical timestamp and GPS coordinates can NEVER force
 *    two visually dissimilar faces to match.
 * 2. Bounded Assist: Within the visually plausible zone (`rawEmbeddingDistance <= maxDistance + MAX_VISUAL_SLACK`),
 *    time and location can reduce effective distance by at most [MAX_CONTEXT_DISTANCE_BONUS] (0.055f)
 *    to resolve borderline poses/lighting or break ties between two visually close candidates.
 * 3. Same-Photo Mutual Exclusion: Two distinct faces in the same still photo cannot be merged
 *    into the same person through temporal/location proximity.
 */
object RecognitionContextScorer {

    /** Maximum raw cosine distance above `maxDistance` where context is still allowed to assist. */
    const val MAX_VISUAL_SLACK = 0.055f

    /** Maximum total distance reduction from combined time + location evidence. */
    const val MAX_CONTEXT_DISTANCE_BONUS = 0.055f

    /** Maximum distance reduction from temporal proximity alone. */
    const val MAX_TIME_BONUS = 0.035f

    /** Maximum distance reduction from geographic proximity alone. */
    const val MAX_LOCATION_BONUS = 0.025f

    private const val BURST_WINDOW_MS = 5L * 60L * 1000L
    private const val SESSION_WINDOW_MS = 2L * 60L * 60L * 1000L
    private const val SAME_DAY_WINDOW_MS = 24L * 60L * 60L * 1000L

    private const val SAME_SPOT_KM = 0.25
    private const val SAME_VENUE_KM = 2.0
    private const val SAME_AREA_KM = 15.0

    fun evaluate(
        rawEmbeddingDistance: Float,
        maxDistance: Float,
        observationContext: MediaRecognitionContext?,
        candidateContext: CandidateClusterContext?
    ): ContextualMatchEvaluation {
        if (!rawEmbeddingDistance.isFinite() || !maxDistance.isFinite()) {
            return ContextualMatchEvaluation(
                rawEmbeddingDistance = Float.POSITIVE_INFINITY,
                adjustedDistance = Float.POSITIVE_INFINITY,
                contextBonus = 0f,
                timeEvidenceScore = 0f,
                locationEvidenceScore = 0f,
                sameMediaConflict = false,
                visuallyEligibleForContext = false,
                reason = "invalid_distance"
            )
        }
        val safeRaw = rawEmbeddingDistance.coerceAtLeast(0f)
        if (observationContext == null || candidateContext == null) {
            return ContextualMatchEvaluation(
                rawEmbeddingDistance = safeRaw,
                adjustedDistance = safeRaw,
                contextBonus = 0f,
                timeEvidenceScore = 0f,
                locationEvidenceScore = 0f,
                sameMediaConflict = false,
                visuallyEligibleForContext = false,
                reason = "no_context"
            )
        }

        // Still photos cannot contain the same person twice via contextual boost.
        val sameMediaConflict = !observationContext.isVideo &&
            observationContext.mediaUri.isNotBlank() &&
            observationContext.mediaUri in candidateContext.mediaUris
        if (sameMediaConflict) {
            return ContextualMatchEvaluation(
                rawEmbeddingDistance = safeRaw,
                adjustedDistance = safeRaw,
                contextBonus = 0f,
                timeEvidenceScore = 0f,
                locationEvidenceScore = 0f,
                sameMediaConflict = true,
                visuallyEligibleForContext = false,
                reason = "same_photo_conflict"
            )
        }

        // HARD VISUAL GATE: Time and location are NEVER proof of identity.
        // Scale slack/bonus proportionally for ultra-strict thresholds (e.g. < 0.45)
        // while keeping the full 0.055f cap at standard recognition thresholds.
        val effectiveVisualSlack = minOf(MAX_VISUAL_SLACK, (maxDistance * 0.12f).coerceAtLeast(0f))
        val effectiveMaxBonus = minOf(MAX_CONTEXT_DISTANCE_BONUS, effectiveVisualSlack)
        val visualCeiling = maxDistance + effectiveVisualSlack
        if (safeRaw > visualCeiling) {
            return ContextualMatchEvaluation(
                rawEmbeddingDistance = safeRaw,
                adjustedDistance = safeRaw,
                contextBonus = 0f,
                timeEvidenceScore = 0f,
                locationEvidenceScore = 0f,
                sameMediaConflict = false,
                visuallyEligibleForContext = false,
                reason = "visual_gate_rejected"
            )
        }

        val timeScore = computeTimeEvidence(observationContext.captureTimeMillis, candidateContext.captureTimesMillis)
        val locationScore = if (observationContext.hasValidLocation) {
            computeLocationEvidence(
                observationContext.latitude!!,
                observationContext.longitude!!,
                candidateContext.locations
            )
        } else {
            0f
        }

        // Scale down bonus smoothly as visual distance moves past maxDistance toward visualCeiling.
        val visualWeight = if (safeRaw <= maxDistance) {
            1.0f
        } else if (effectiveVisualSlack > 0f) {
            (1f - ((safeRaw - maxDistance) / effectiveVisualSlack)).coerceIn(0f, 1f)
        } else {
            0f
        }

        val rawBonus = (timeScore * MAX_TIME_BONUS + locationScore * MAX_LOCATION_BONUS)
            .coerceAtMost(effectiveMaxBonus)
        val boundedBonus = (rawBonus * (0.4f + 0.6f * visualWeight)).coerceAtMost(effectiveMaxBonus)
        val adjusted = (safeRaw - boundedBonus).coerceAtLeast(0f)

        val reason = when {
            timeScore > 0f && locationScore > 0f -> "time_and_location_support"
            timeScore > 0f -> "time_support"
            locationScore > 0f -> "location_support"
            else -> "visual_only"
        }

        return ContextualMatchEvaluation(
            rawEmbeddingDistance = safeRaw,
            adjustedDistance = adjusted,
            contextBonus = boundedBonus,
            timeEvidenceScore = timeScore,
            locationEvidenceScore = locationScore,
            sameMediaConflict = false,
            visuallyEligibleForContext = true,
            reason = reason
        )
    }

    fun computeTimeEvidence(observationTimeMs: Long, candidateTimesMs: List<Long>): Float {
        if (observationTimeMs <= 0L || candidateTimesMs.isEmpty()) return 0f
        var minDelta = Long.MAX_VALUE
        for (i in 0 until candidateTimesMs.size) {
            val ts = candidateTimesMs[i]
            if (ts <= 0L) continue
            val delta = abs(observationTimeMs - ts)
            if (delta <= BURST_WINDOW_MS) return 1.0f
            if (delta < minDelta) minDelta = delta
        }
        return when {
            minDelta <= SESSION_WINDOW_MS -> 0.70f
            minDelta <= SAME_DAY_WINDOW_MS -> 0.35f
            else -> 0f
        }
    }

    fun computeLocationEvidence(
        obsLat: Double,
        obsLon: Double,
        candidateLocations: List<Pair<Double, Double>>
    ): Float {
        if (candidateLocations.isEmpty()) return 0f
        // 15 km is at most ~0.135 degrees of latitude; use 0.2 deg bounding gate to skip trig calls.
        val latGateDeg = 0.2
        var minKm = Double.POSITIVE_INFINITY
        for (i in 0 until candidateLocations.size) {
            val (lat, lon) = candidateLocations[i]
            if (abs(obsLat - lat) > latGateDeg) continue
            if (!isValidCoordinate(lat, lon)) continue
            val km = haversineKm(obsLat, obsLon, lat, lon)
            if (km <= SAME_SPOT_KM) return 1.0f
            if (km < minKm) minKm = km
        }
        return when {
            minKm <= SAME_VENUE_KM -> 0.65f
            minKm <= SAME_AREA_KM -> 0.25f
            else -> 0f
        }
    }

    fun isValidCoordinate(lat: Double, lon: Double): Boolean =
        lat.isFinite() && lon.isFinite() &&
            lat in -90.0..90.0 && lon in -180.0..180.0 &&
            !(lat == 0.0 && lon == 0.0)

    fun haversineKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val earthRadiusKm = 6371.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val rLat1 = Math.toRadians(lat1)
        val rLat2 = Math.toRadians(lat2)
        val h = sin(dLat / 2.0).pow(2) + cos(rLat1) * cos(rLat2) * sin(dLon / 2.0).pow(2)
        return 2.0 * earthRadiusKm * asin(sqrt(h.coerceIn(0.0, 1.0)))
    }
}
