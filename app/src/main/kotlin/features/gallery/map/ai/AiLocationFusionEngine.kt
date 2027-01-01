package com.amresalehin.emre.gallery.map

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Military / GEOINT-grade multi-modal spatial consensus and 2D ENU Information-Filter IRLS engine.
 *
 * Capabilities:
 * 1. Spatial consensus clustering with Multi-Hypothesis Tracking (MHT) preserving runner-up
 *    hypotheses and their Bayes Factor ratios.
 * 2. Local WGS-84 ENU Tangent-Plane 2x2 Covariance / Information-Filter IRLS with Huber M-estimator,
 *    supporting true anisotropic error ellipses (e.g. elongated along-track route uncertainty).
 * 3. RAIM (Receiver Autonomous Integrity Monitoring) chi-squared innovation gate with
 *    Leave-One-Out Fault Detection & Exclusion (FDE) to quarantine corrupted/spoofed signals.
 * 4. Analytical 2x2 Covariance Eigen-Decomposition yielding exact 95% Error Ellipse (a, b, azimuth)
 *    and Grubbs-Patnaik / Pesonen elliptical CEP50.
 * 5. Anti-Contamination Provenance Tier Guard (statistical priors alone cannot self-promote to A/A+).
 * 6. [GeoPhysicsVerifier] final verification gate (NOAA Solar + Refraction + Shadow Azimuth +
 *    Kinematic Travel Cone) + standards-compliant MGRS grid encoding.
 */
object AiLocationFusionEngine {

    private const val CONFLICT_DISTANCE_METERS = 5_000.0
    private const val MHT_MIN_SEPARATION_METERS = 1_500.0
    private const val HUBER_DELTA_SIGMA = 1.345
    private const val IRLS_ITERATIONS = 6
    // Rayleigh 2D Gaussian radial quantiles
    private const val CEP50_FACTOR = 1.1774100225154747 // sqrt(-2 * ln(0.5))
    private const val CEP95_FACTOR = 2.447746830680816  // sqrt(-2 * ln(0.05))
    private const val ELLIPSE_95_SCALE = 2.447746830680816 // sqrt(chi2(2, 0.95) = 5.9914645)

    private class EnuSignal(
        val candidate: LocationSignalCandidate,
        val eastM: Double,
        val northM: Double,
        val infoEE: Double,
        val infoNN: Double,
        val infoEN: Double,
        val relWeight: Double
    )

    private class EnuSolveResult(
        val eastM: Double,
        val northM: Double,
        val covEE: Double,
        val covNN: Double,
        val covEN: Double,
        val chiSquared: Double,
        val huberWeights: DoubleArray
    )

    fun fuse(
        mediaUri: String,
        rawSignals: List<LocationSignalCandidate>,
        minConfidence: Float = 0.30f,
        targetTimestampMs: Long? = null,
        sortedAnchors: List<AiLocationSignalExtractors.RealAnchorRecord> = emptyList(),
        sceneLighting: SceneLighting? = null,
        enablePhysicsVerification: Boolean = true,
        strictPrecisionMode: Boolean = false,
        appliedClockOffsetMs: Long = 0L
    ): AiLocationEstimate? {
        val valid = rawSignals.filter { it.isValid }
        if (valid.isEmpty()) return null

        val effectiveMinConfidence = if (strictPrecisionMode) max(minConfidence, 0.72f) else minConfidence
        val resolvedLighting = sceneLighting
            ?.takeIf { it != SceneLighting.INDOOR_OR_UNKNOWN }
            ?: valid.firstOrNull { it.sceneLighting != SceneLighting.INDOOR_OR_UNKNOWN }?.sceneLighting
            ?: SceneLighting.INDOOR_OR_UNKNOWN
        val observedShadowAz = valid.firstNotNullOfOrNull { it.observedShadowAzimuthDeg }

        fun candidateWeight(c: LocationSignalCandidate): Double {
            val precisionBonus = 1.0 / (1.0 + ln(max(20.0, c.accuracyMeters) / 20.0) * 0.25)
            return c.confidence.toDouble() * c.source.baseReliability * precisionBonus
        }

        // 1. Spatial consensus clustering
        var winningScore = -1.0
        val initialCluster: List<LocationSignalCandidate> = if (valid.size == 1) {
            winningScore = candidateWeight(valid[0])
            valid
        } else {
            var winning: List<LocationSignalCandidate> = emptyList()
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

        if (initialCluster.isEmpty()) return null

        // 2. Project cluster into local WGS-84 ENU tangent plane and run 2D Information-Filter IRLS + RAIM FDE
        var activeCluster = initialCluster
        var raimExcludedCount = 0
        var raimIntegrityPass = true
        var raimChiSq: Double? = null

        val refPoint = if (activeCluster.size == 1) {
            activeCluster[0].latitude to activeCluster[0].longitude
        } else {
            val initPts = activeCluster.map { c ->
                val sigma = max(15.0, c.accuracyMeters)
                Triple(c.latitude, c.longitude, candidateWeight(c) / sigma)
            }
            AiLocationSignalExtractors.weightedSphericalCentroid(initPts)
                ?: (activeCluster[0].latitude to activeCluster[0].longitude)
        }

        fun toEnuSignals(cluster: List<LocationSignalCandidate>): List<EnuSignal> {
            return cluster.map { c ->
                val (e, n) = GeoPhysicsVerifier.latLonToEnuMeters(refPoint.first, refPoint.second, c.latitude, c.longitude)
                val (iEE, iNN, iEN) = buildInformationMatrix(c)
                val rw = candidateWeight(c).coerceAtLeast(0.05)
                EnuSignal(c, e, n, iEE, iNN, iEN, rw)
            }
        }

        var enuSignals = toEnuSignals(activeCluster)
        var solve = solveEnuIrls(enuSignals)

        // RAIM chi-squared integrity check & Leave-One-Out Fault Detection and Exclusion (FDE)
        if (activeCluster.size >= 2) {
            val dof = 2 * activeCluster.size - 2
            val crit = chiSquaredCritical99(dof)
            raimChiSq = solve.chiSquared
            if (solve.chiSquared > crit) {
                if (activeCluster.size >= 3) {
                    var bestReducedIdx = -1
                    var bestReducedChiSq = solve.chiSquared
                    var bestReducedSolve: EnuSolveResult? = null
                    for (dropIdx in activeCluster.indices) {
                        val subset = enuSignals.filterIndexed { idx, _ -> idx != dropIdx }
                        val candidateSolve = solveEnuIrls(subset)
                        if (candidateSolve.chiSquared < bestReducedChiSq) {
                            bestReducedChiSq = candidateSolve.chiSquared
                            bestReducedIdx = dropIdx
                            bestReducedSolve = candidateSolve
                        }
                    }
                    val reducedCrit = chiSquaredCritical99(2 * (activeCluster.size - 1) - 2)
                    if (bestReducedIdx >= 0 && bestReducedSolve != null &&
                        (bestReducedChiSq <= reducedCrit || bestReducedChiSq < solve.chiSquared * 0.45)
                    ) {
                        activeCluster = activeCluster.filterIndexed { idx, _ -> idx != bestReducedIdx }
                        enuSignals = enuSignals.filterIndexed { idx, _ -> idx != bestReducedIdx }
                        solve = bestReducedSolve
                        raimExcludedCount = 1
                        raimChiSq = bestReducedChiSq
                        raimIntegrityPass = bestReducedChiSq <= reducedCrit
                    } else {
                        raimIntegrityPass = false
                    }
                } else {
                    raimIntegrityPass = false
                }
            }
        }

        val (fusedLat, fusedLon) = GeoPhysicsVerifier.enuMetersToLatLon(
            refPoint.first, refPoint.second, solve.eastM, solve.northM
        )

        // 3. Eigen-decomposition of fused 2x2 covariance P -> 95% Error Ellipse + Grubbs-Patnaik CEP50
        val trace = solve.covEE + solve.covNN
        val diff = solve.covEE - solve.covNN
        val disc = sqrt(max(0.0, diff * diff + 4.0 * solve.covEN * solve.covEN))
        var lambda1 = max(100.0, (trace + disc) * 0.5)
        var lambda2 = max(64.0, (trace - disc) * 0.5)

        // Calibrate against empirical dispersion when multiple signals disagree slightly
        if (enuSignals.size >= 2) {
            var weightedResSq = 0.0
            var wSum = 0.0
            for (i in enuSignals.indices) {
                val s = enuSignals[i]
                val de = s.eastM - solve.eastM
                val dn = s.northM - solve.northM
                val w = solve.huberWeights[i] * s.relWeight
                weightedResSq += w * (de * de + dn * dn)
                wSum += w
            }
            if (wSum > 0.0) {
                val empVar = (weightedResSq / wSum) * 0.30
                if (empVar > lambda1) {
                    val scale = empVar / lambda1
                    lambda1 *= scale
                    lambda2 = max(lambda2, lambda2 * min(scale, 2.5))
                }
            }
        }

        val sigmaMajor = sqrt(lambda1).coerceIn(10.0, 25_000.0)
        val sigmaMinor = sqrt(lambda2).coerceIn(8.0, sigmaMajor)

        // Principal eigenvector (vE, vN) -> orientation azimuth clockwise from True North [0, 180)
        val orientDeg = if (abs(solve.covEN) > 1e-9 || abs(diff) > 1e-9) {
            val vE = if (abs(solve.covEN) > 1e-9) lambda1 - solve.covNN else if (solve.covEE >= solve.covNN) 1.0 else 0.0
            val vN = if (abs(solve.covEN) > 1e-9) solve.covEN else if (solve.covEE >= solve.covNN) 0.0 else 1.0
            val rawAz = Math.toDegrees(atan2(vE, vN))
            ((rawAz % 180.0) + 180.0) % 180.0
        } else {
            0.0
        }

        val ellipse95 = ErrorEllipse95(
            semiMajorMeters = (sigmaMajor * ELLIPSE_95_SCALE).coerceIn(24.0, 65_000.0),
            semiMinorMeters = (sigmaMinor * ELLIPSE_95_SCALE).coerceIn(20.0, 65_000.0),
            orientationDeg = orientDeg
        )

        // Grubbs-Patnaik / Pesonen military elliptical CEP50 approximation
        val axisRatio = sigmaMinor / sigmaMajor
        val cep50Meters = (if (axisRatio >= 0.3) {
            0.562 * sigmaMinor + 0.615 * sigmaMajor
        } else {
            0.6745 * sigmaMajor
        }).coerceIn(12.0, 30_000.0)
        val cep95Meters = ellipse95.semiMajorMeters

        // 4. Independent modality agreement (Noisy-OR)
        val agreeingSources = activeCluster.map { it.source }.distinct()
        val topSignal = activeCluster.maxByOrNull { candidateWeight(it) }!!
        var fusedConfidence = topSignal.confidence.toDouble()
        if (agreeingSources.size >= 2) {
            var failureProb = 1.0
            for (src in agreeingSources) {
                val bestForSrc = activeCluster.filter { it.source == src }.maxOf { it.confidence.toDouble() }
                failureProb *= (1.0 - bestForSrc * 0.85)
            }
            fusedConfidence = max(fusedConfidence, 1.0 - failureProb)
        }
        if (!raimIntegrityPass) {
            fusedConfidence *= 0.84
        }

        // 5. Multi-Hypothesis Tracking (MHT): preserve runner-up spatial clusters & Bayes Factors
        val outliers = valid.filter { it !in activeCluster }
        val strongConflict = outliers.firstOrNull { outlier ->
            outlier.confidence >= 0.55f &&
                CustomMapPlace.haversineMeters(fusedLat, fusedLon, outlier.latitude, outlier.longitude) > CONFLICT_DISTANCE_METERS
        }
        if (strongConflict != null) {
            fusedConfidence *= 0.82
        }

        val alternateHypotheses = buildAlternateHypotheses(
            fusedLat = fusedLat,
            fusedLon = fusedLon,
            winningScore = activeCluster.sumOf { candidateWeight(it) }.coerceAtLeast(0.05),
            outliers = outliers,
            weightFn = ::candidateWeight
        )

        // 6. Physical & Geodesic Verification Gate (NOAA Solar + Refraction + Shadow Azimuth + Kinematic Travel Cone)
        val physics = if (enablePhysicsVerification && targetTimestampMs != null &&
            (sortedAnchors.isNotEmpty() || resolvedLighting != SceneLighting.INDOOR_OR_UNKNOWN || observedShadowAz != null)
        ) {
            GeoPhysicsVerifier.verifyCandidatePhysics(
                latitude = fusedLat,
                longitude = fusedLon,
                targetTimestampMs = targetTimestampMs,
                sceneLighting = resolvedLighting,
                sortedAnchors = sortedAnchors,
                observedShadowAzimuthDeg = observedShadowAz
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

        val allTier4Priors = agreeingSources.all { it.provenanceTier == SignalProvenanceTier.TIER_4_PRIOR_INFERENCE }
        val grade = classifyGrade(
            confidence = finalConf,
            cep95Meters = cep95Meters,
            agreeingSourceCount = agreeingSources.size,
            hasStrongConflict = strongConflict != null,
            hasHardPhysicsContradiction = physics?.hasHardContradiction == true,
            raimIntegrityPass = raimIntegrityPass,
            allTier4Priors = allTier4Priors
        )

        if (strictPrecisionMode && grade != VerificationGrade.A_PLUS && grade != VerificationGrade.A) {
            return null
        }

        val bestPlaceName = activeCluster
            .sortedByDescending { candidateWeight(it) }
            .firstNotNullOfOrNull { it.placeName?.takeIf { p -> p.isNotBlank() } }

        val mergedClues = activeCluster
            .sortedByDescending { candidateWeight(it) }
            .flatMap { it.clues }
            .distinct()
            .take(6)

        val auditNotes = buildList {
            if (physics != null) addAll(physics.auditNotes)
            if (raimExcludedCount > 0) {
                add("RAIM FDE excluded $raimExcludedCount outlier")
            } else if (!raimIntegrityPass) {
                add("RAIM chi-squared dispersion warning")
            }
            if (appliedClockOffsetMs != 0L) {
                val mins = appliedClockOffsetMs / 60_000L
                val sign = if (mins > 0) "+" else ""
                add("Camera clock auto-calibrated (${sign}${mins}m)")
            }
        }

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

        val mgrs = GeoPhysicsVerifier.formatMgrs(fusedLat, fusedLon)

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
            physicsAuditNotes = auditNotes,
            errorEllipse95 = ellipse95,
            raimIntegrityPass = raimIntegrityPass,
            raimChiSquared = raimChiSq,
            raimExcludedCount = raimExcludedCount,
            mgrsCoordinate = mgrs,
            alternateHypotheses = alternateHypotheses,
            appliedClockOffsetMs = appliedClockOffsetMs
        )
    }

    private fun buildInformationMatrix(c: LocationSignalCandidate): Triple<Double, Double, Double> {
        val majM = c.anisotropicMajorMeters
        val minM = c.anisotropicMinorMeters
        val orientDeg = c.anisotropicOrientationDeg
        if (majM != null && minM != null && orientDeg != null &&
            majM.isFinite() && minM.isFinite() && majM > 0.0 && minM > 0.0
        ) {
            val sMaj = max(12.0, max(majM, minM) / CEP50_FACTOR)
            val sMin = max(8.0, min(majM, minM) / CEP50_FACTOR)
            val theta = Math.toRadians(orientDeg)
            val st = sin(theta)
            val ct = cos(theta)
            val invMaj2 = 1.0 / (sMaj * sMaj)
            val invMin2 = 1.0 / (sMin * sMin)
            val iEE = st * st * invMaj2 + ct * ct * invMin2
            val iNN = ct * ct * invMaj2 + st * st * invMin2
            val iEN = st * ct * (invMaj2 - invMin2)
            return Triple(iEE, iNN, iEN)
        }
        val sigma = max(12.0, c.accuracyMeters / CEP50_FACTOR)
        val invVar = 1.0 / (sigma * sigma)
        return Triple(invVar, invVar, 0.0)
    }

    private fun solveEnuIrls(signals: List<EnuSignal>): EnuSolveResult {
        if (signals.size == 1) {
            val s = signals[0]
            val det = (s.infoEE * s.infoNN - s.infoEN * s.infoEN).coerceAtLeast(1e-18)
            return EnuSolveResult(
                eastM = s.eastM,
                northM = s.northM,
                covEE = s.infoNN / det,
                covNN = s.infoEE / det,
                covEN = -s.infoEN / det,
                chiSquared = 0.0,
                huberWeights = doubleArrayOf(1.0)
            )
        }

        var estE = 0.0
        var estN = 0.0
        val huberWeights = DoubleArray(signals.size) { 1.0 }
        var totalEE = 1e-6
        var totalNN = 1e-6
        var totalEN = 0.0

        repeat(IRLS_ITERATIONS) { iter ->
            var sumEE = 0.0
            var sumNN = 0.0
            var sumEN = 0.0
            var rhsE = 0.0
            var rhsN = 0.0

            for (i in signals.indices) {
                val s = signals[i]
                val h = if (iter == 0) {
                    1.0
                } else {
                    val de = s.eastM - estE
                    val dn = s.northM - estN
                    val mahaSq = max(0.0, de * de * s.infoEE + 2.0 * de * dn * s.infoEN + dn * dn * s.infoNN)
                    val maha = sqrt(mahaSq)
                    if (maha <= HUBER_DELTA_SIGMA) 1.0 else (HUBER_DELTA_SIGMA / maha)
                }
                huberWeights[i] = h
                val w = h * s.relWeight
                val wEE = w * s.infoEE
                val wNN = w * s.infoNN
                val wEN = w * s.infoEN
                sumEE += wEE
                sumNN += wNN
                sumEN += wEN
                rhsE += wEE * s.eastM + wEN * s.northM
                rhsN += wEN * s.eastM + wNN * s.northM
            }

            val det = (sumEE * sumNN - sumEN * sumEN).coerceAtLeast(1e-18)
            estE = (sumNN * rhsE - sumEN * rhsN) / det
            estN = (-sumEN * rhsE + sumEE * rhsN) / det
            totalEE = sumEE
            totalNN = sumNN
            totalEN = sumEN
        }

        // Compute unweighted-by-reliability physical information matrix for true metric covariance
        var physEE = 0.0
        var physNN = 0.0
        var physEN = 0.0
        var chiSq = 0.0
        for (i in signals.indices) {
            val s = signals[i]
            val h = huberWeights[i]
            physEE += h * s.infoEE
            physNN += h * s.infoNN
            physEN += h * s.infoEN
            val de = s.eastM - estE
            val dn = s.northM - estN
            chiSq += max(0.0, de * de * s.infoEE + 2.0 * de * dn * s.infoEN + dn * dn * s.infoNN)
        }
        val physDet = (physEE * physNN - physEN * physEN).coerceAtLeast(1e-18)
        val covEE = physNN / physDet
        val covNN = physEE / physDet
        val covEN = -physEN / physDet

        return EnuSolveResult(
            eastM = estE,
            northM = estN,
            covEE = covEE,
            covNN = covNN,
            covEN = covEN,
            chiSquared = chiSq,
            huberWeights = huberWeights
        )
    }

    /**
     * Exact 99th-percentile chi-squared critical values for RAIM integrity monitoring.
     */
    private fun chiSquaredCritical99(dof: Int): Double {
        return when (dof) {
            1 -> 6.635
            2 -> 9.210
            3 -> 11.345
            4 -> 13.277
            5 -> 15.086
            6 -> 16.812
            8 -> 20.090
            10 -> 23.209
            else -> {
                // Wilson-Hilferty approximation for z_0.99 = 2.3263
                val k = dof.coerceAtLeast(1).toDouble()
                val term = 1.0 - 2.0 / (9.0 * k) + 2.3263 * sqrt(2.0 / (9.0 * k))
                k * term.pow(3.0)
            }
        }
    }

    private fun buildAlternateHypotheses(
        fusedLat: Double,
        fusedLon: Double,
        winningScore: Double,
        outliers: List<LocationSignalCandidate>,
        weightFn: (LocationSignalCandidate) -> Double
    ): List<AlternateLocationHypothesis> {
        if (outliers.isEmpty()) return emptyList()
        val remaining = outliers.toMutableList()
        val result = ArrayList<AlternateLocationHypothesis>(2)

        while (remaining.isNotEmpty() && result.size < 2) {
            val seed = remaining.maxByOrNull { weightFn(it) } ?: break
            val group = remaining.filter { other ->
                val d = CustomMapPlace.haversineMeters(seed.latitude, seed.longitude, other.latitude, other.longitude)
                d <= max(1_200.0, min(15_000.0, (seed.accuracyMeters + other.accuracyMeters) * 1.6))
            }
            remaining.removeAll(group)
            val centroid = if (group.size == 1) {
                group[0].latitude to group[0].longitude
            } else {
                AiLocationSignalExtractors.weightedSphericalCentroid(
                    group.map { Triple(it.latitude, it.longitude, weightFn(it)) }
                ) ?: (seed.latitude to seed.longitude)
            }
            val distFromPrimary = CustomMapPlace.haversineMeters(fusedLat, fusedLon, centroid.first, centroid.second)
            if (distFromPrimary < MHT_MIN_SEPARATION_METERS) continue

            val altScore = group.sumOf { weightFn(it) }.coerceAtLeast(0.01)
            val topAlt = group.maxByOrNull { weightFn(it) }!!
            result.add(
                AlternateLocationHypothesis(
                    latitude = centroid.first,
                    longitude = centroid.second,
                    placeName = group.firstNotNullOfOrNull { it.placeName?.takeIf { p -> p.isNotBlank() } },
                    confidenceScore = topAlt.confidence,
                    bayesFactorVsPrimary = (winningScore / altScore).coerceIn(1.0, 999.0),
                    distanceFromPrimaryMeters = distFromPrimary,
                    primarySource = topAlt.source
                )
            )
        }
        return result
    }

    private fun classifyGrade(
        confidence: Float,
        cep95Meters: Double,
        agreeingSourceCount: Int,
        hasStrongConflict: Boolean,
        hasHardPhysicsContradiction: Boolean,
        raimIntegrityPass: Boolean,
        allTier4Priors: Boolean
    ): VerificationGrade {
        if (hasHardPhysicsContradiction) return VerificationGrade.REJECTED
        if (allTier4Priors) {
            return if (confidence >= 0.54f && cep95Meters <= 6_500.0) VerificationGrade.B else VerificationGrade.C
        }
        return when {
            agreeingSourceCount >= 2 && !hasStrongConflict && raimIntegrityPass &&
                confidence >= 0.84f && cep95Meters <= 350.0 ->
                VerificationGrade.A_PLUS
            !hasStrongConflict && raimIntegrityPass && confidence >= 0.76f && cep95Meters <= 1_200.0 ->
                VerificationGrade.A
            confidence >= 0.54f && cep95Meters <= 6_500.0 ->
                VerificationGrade.B
            else ->
                VerificationGrade.C
        }
    }
}
