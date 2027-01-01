package com.amresalehin.emre.gallery.map

import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Precision-grade multi-modal spatial consensus and robust IRLS Huber fusion engine.
 *
 * Combines heterogeneous location hypotheses (Temporal Anchors, CLIP/SigLIP2 VPR,
 * OCR/Metadata Clues, Social Co-occurrence, and VLM OSINT Reasoning):
 * 1. Spatial consensus clustering rejects gross outliers (> adaptive agreement radius).
 * 2. Iteratively Reweighted Least Squares (IRLS) with Huber loss on the sphere suppresses
 *    mildly noisy in-cluster signals so they cannot drag the fused coordinate off-target.
 * 3. Computes calibrated 2D Circular Error Probable (CEP50 & CEP95) combining theoretical
 *    inverse-variance precision and empirical residual dispersion.
 * 4. Runs [GeoPhysicsVerifier] (NOAA Solar Position + Kinematic Travel Cone) as a final
 *    verification gate, classifying every result into a [VerificationGrade] (`A+`, `A`, `B`, `C`, `X`).
 */
object AiLocationFusionEngine {

    private const val CONFLICT_DISTANCE_METERS = 5_000.0
    private const val HUBER_DELTA_SIGMA = 1.345
    private const val IRLS_ITERATIONS = 5
    // Rayleigh 2D Gaussian radial quantiles for isotropic sigma_x = sigma_y = sigma
    private const val CEP50_FACTOR = 1.1774100225154747 // sqrt(-2 * ln(0.5))
    private const val CEP95_FACTOR = 2.447746830680816  // sqrt(-2 * ln(0.05))

    fun fuse(
        mediaUri: String,
        rawSignals: List<LocationSignalCandidate>,
        minConfidence: Float = 0.30f,
        targetTimestampMs: Long? = null,
        sortedAnchors: List<AiLocationSignalExtractors.RealAnchorRecord> = emptyList(),
        sceneLighting: SceneLighting? = null,
        enablePhysicsVerification: Boolean = true,
        strictPrecisionMode: Boolean = false
    ): AiLocationEstimate? {
        val valid = rawSignals.filter { it.isValid }
        if (valid.isEmpty()) return null

        val effectiveMinConfidence = if (strictPrecisionMode) max(minConfidence, 0.72f) else minConfidence
        val resolvedLighting = sceneLighting
            ?.takeIf { it != SceneLighting.INDOOR_OR_UNKNOWN }
            ?: valid.firstOrNull { it.sceneLighting != SceneLighting.INDOOR_OR_UNKNOWN }?.sceneLighting
            ?: SceneLighting.INDOOR_OR_UNKNOWN

        fun candidateWeight(c: LocationSignalCandidate): Double {
            val precisionBonus = 1.0 / (1.0 + ln(max(20.0, c.accuracyMeters) / 20.0) * 0.25)
            return c.confidence.toDouble() * c.source.baseReliability * precisionBonus
        }

        // 1. Spatial consensus clustering
        val bestCluster: List<LocationSignalCandidate> = if (valid.size == 1) {
            valid
        } else {
            var winning: List<LocationSignalCandidate> = emptyList()
            var winningScore = -1.0
            for (seed in valid) {
                val cluster = valid.filter { other ->
                    val dist = CustomMapPlace.haversineMeters(
                        seed.latitude, seed.longitude, other.latitude, other.longitude
                    )
                    val agreeRadius = max(1_200.0, min(15_000.0, (seed.accuracyMeters + other.accuracyMeters) * 1.6))
                    dist <= agreeRadius
                }
                val score = cluster.sumOf { candidateWeight(it) }
                if (score > winningScore) {
                    winningScore = score
                    winning = cluster
                }
            }
            winning
        }

        if (bestCluster.isEmpty()) return null

        // 2. Iteratively Reweighted Least Squares (IRLS) with Huber loss on the sphere
        var fusedLat: Double
        var fusedLon: Double
        val huberWeights = DoubleArray(bestCluster.size) { 1.0 }

        if (bestCluster.size == 1) {
            fusedLat = bestCluster[0].latitude
            fusedLon = bestCluster[0].longitude
        } else {
            val initPoints = bestCluster.map { c ->
                val sigma = max(15.0, c.accuracyMeters)
                val w = candidateWeight(c) / sigma
                Triple(c.latitude, c.longitude, w)
            }
            val initial = AiLocationSignalExtractors.weightedSphericalCentroid(initPoints) ?: return null
            fusedLat = initial.first
            fusedLon = initial.second

            repeat(IRLS_ITERATIONS) {
                val iterPoints = ArrayList<Triple<Double, Double, Double>>(bestCluster.size)
                for (i in bestCluster.indices) {
                    val c = bestCluster[i]
                    val sigma = max(15.0, c.accuracyMeters)
                    val residualM = CustomMapPlace.haversineMeters(fusedLat, fusedLon, c.latitude, c.longitude)
                    val normalizedRes = residualM / sigma
                    val huber = if (normalizedRes <= HUBER_DELTA_SIGMA) 1.0 else HUBER_DELTA_SIGMA / normalizedRes
                    huberWeights[i] = huber
                    val w = candidateWeight(c) * huber / (sigma * sigma)
                    iterPoints.add(Triple(c.latitude, c.longitude, w))
                }
                val next = AiLocationSignalExtractors.weightedSphericalCentroid(iterPoints) ?: return@repeat
                fusedLat = next.first
                fusedLon = next.second
            }
        }

        // 3. Calibrated 2D Circular Error Probable (CEP50 & CEP95)
        var invVarSum = 0.0
        var weightedResidualSqSum = 0.0
        var weightSum = 0.0
        for (i in bestCluster.indices) {
            val c = bestCluster[i]
            // Treat input accuracyMeters as approximate CEP50; convert to 1-sigma radial scale
            val sigma = max(12.0, c.accuracyMeters / CEP50_FACTOR)
            val h = huberWeights[i]
            val invVar = h / (sigma * sigma)
            invVarSum += invVar
            val residualM = CustomMapPlace.haversineMeters(fusedLat, fusedLon, c.latitude, c.longitude)
            weightedResidualSqSum += invVar * residualM * residualM
            weightSum += invVar
        }
        val theoreticalSigma = 1.0 / sqrt(invVarSum.coerceAtLeast(1e-12))
        val empiricalDispersion = if (bestCluster.size >= 2 && weightSum > 0.0) {
            sqrt(weightedResidualSqSum / weightSum) * 0.55
        } else {
            0.0
        }
        val combinedSigma = max(theoreticalSigma, empiricalDispersion).coerceIn(10.0, 25_000.0)
        val cep50Meters = (combinedSigma * CEP50_FACTOR).coerceIn(12.0, 30_000.0)
        val cep95Meters = (combinedSigma * CEP95_FACTOR).coerceIn(25.0, 65_000.0)

        // 4. Independent modality agreement (Noisy-OR)
        val agreeingSources = bestCluster.map { it.source }.distinct()
        val topSignal = bestCluster.maxByOrNull { candidateWeight(it) }!!
        var fusedConfidence = topSignal.confidence.toDouble()
        if (agreeingSources.size >= 2) {
            var failureProb = 1.0
            for (src in agreeingSources) {
                val bestForSrc = bestCluster.filter { it.source == src }.maxOf { it.confidence.toDouble() }
                failureProb *= (1.0 - bestForSrc * 0.85)
            }
            fusedConfidence = max(fusedConfidence, 1.0 - failureProb)
        }

        // Detect meaningful disagreement with excluded strong signals
        val outliers = valid.filter { it !in bestCluster }
        val strongConflict = outliers.firstOrNull { outlier ->
            outlier.confidence >= 0.55f &&
                CustomMapPlace.haversineMeters(fusedLat, fusedLon, outlier.latitude, outlier.longitude) > CONFLICT_DISTANCE_METERS
        }
        if (strongConflict != null) {
            fusedConfidence *= 0.82
        }

        // 5. Physical & Geodesic Verification Gate (NOAA Solar + Kinematic Travel Cone)
        val physics = if (enablePhysicsVerification && targetTimestampMs != null &&
            (sortedAnchors.isNotEmpty() || resolvedLighting != SceneLighting.INDOOR_OR_UNKNOWN)
        ) {
            GeoPhysicsVerifier.verifyCandidatePhysics(
                latitude = fusedLat,
                longitude = fusedLon,
                targetTimestampMs = targetTimestampMs,
                sceneLighting = resolvedLighting,
                sortedAnchors = sortedAnchors
            )
        } else {
            null
        }

        if (physics != null) {
            fusedConfidence *= physics.confidenceMultiplier
            if (strictPrecisionMode && physics.hasHardContradiction) {
                return null
            }
        }

        val finalConf = fusedConfidence.toFloat().coerceIn(0.05f, 0.98f)
        if (finalConf < effectiveMinConfidence) return null

        val grade = classifyGrade(
            confidence = finalConf,
            cep95Meters = cep95Meters,
            agreeingSourceCount = agreeingSources.size,
            hasStrongConflict = strongConflict != null,
            hasHardPhysicsContradiction = physics?.hasHardContradiction == true
        )

        if (strictPrecisionMode && grade != VerificationGrade.A_PLUS && grade != VerificationGrade.A) {
            return null
        }

        val bestPlaceName = bestCluster
            .sortedByDescending { candidateWeight(it) }
            .firstNotNullOfOrNull { it.placeName?.takeIf { p -> p.isNotBlank() } }

        val mergedClues = bestCluster
            .sortedByDescending { candidateWeight(it) }
            .flatMap { it.clues }
            .distinct()
            .take(6)

        val summary = buildString {
            if (agreeingSources.size >= 2) {
                append("Confirmed by ")
                append(agreeingSources.joinToString(" + ") { it.shortLabel })
                append(". ")
            }
            append(topSignal.reasoning)
            if (strongConflict != null) {
                append(" (Note: ")
                append(strongConflict.source.shortLabel)
                append(" suggested a different area.)")
            }
            if (physics != null && physics.hasHardContradiction) {
                append(" [Physics warning: ")
                append(physics.auditNotes.joinToString("; "))
                append("]")
            }
        }.trim()

        return AiLocationEstimate(
            mediaUri = mediaUri,
            latitude = fusedLat,
            longitude = fusedLon,
            accuracyMeters = cep50Meters,
            confidenceScore = finalConf,
            primarySource = topSignal.source,
            placeName = bestPlaceName,
            reasoningSummary = summary,
            clues = mergedClues,
            signals = valid.sortedByDescending { candidateWeight(it) },
            cep50Meters = cep50Meters,
            cep95Meters = cep95Meters,
            verificationGrade = grade,
            solarConsistent = physics?.solarConsistent,
            kinematicConsistent = physics?.kinematicConsistent,
            physicsAuditNotes = physics?.auditNotes.orEmpty()
        )
    }

    private fun classifyGrade(
        confidence: Float,
        cep95Meters: Double,
        agreeingSourceCount: Int,
        hasStrongConflict: Boolean,
        hasHardPhysicsContradiction: Boolean
    ): VerificationGrade {
        if (hasHardPhysicsContradiction) return VerificationGrade.REJECTED
        return when {
            agreeingSourceCount >= 2 && !hasStrongConflict && confidence >= 0.84f && cep95Meters <= 350.0 ->
                VerificationGrade.A_PLUS
            !hasStrongConflict && confidence >= 0.76f && cep95Meters <= 1_200.0 ->
                VerificationGrade.A
            confidence >= 0.54f && cep95Meters <= 6_500.0 ->
                VerificationGrade.B
            else ->
                VerificationGrade.C
        }
    }
}
