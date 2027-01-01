package com.amresalehin.emre.gallery.map

import android.content.Context
import com.amresalehin.emre.ai.embeddings.ClipOnnxEngine
import com.amresalehin.emre.ai.embeddings.QuantizedVector
import com.amresalehin.emre.ai.embeddings.SemanticIndexingSettings
import com.amresalehin.emre.ai.embeddings.SemanticModelManager
import com.amresalehin.emre.ai.embeddings.SemanticVectorMath
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.exp

/**
 * 100% Offline Zero-Shot Visual Geolocation (GeoCLIP / StreetCLIP style).
 *
 * Uses Emre's on-device CLIP / SigLIP2 text encoder ([ClipOnnxEngine.encodeText]) to embed
 * curated landmark & city visual prototypes from [OfflineGeoNamesIndex] once per model session,
 * then matches unlocated photo embeddings against those prototypes with strict margin &
 * kinematic verification—zero internet or cloud VLM required.
 */
object OfflineZeroShotGeolocator {

    private const val MIN_COSINE_SIMILARITY = 0.27f
    private const val MIN_MARGIN_OVER_SECOND = 0.025f
    private const val MIN_SOFTMAX_PROB = 0.34
    private const val SOFTMAX_TEMPERATURE = 0.035

    data class EncodedGeoPrototype(
        val entry: OfflineGeoNamesIndex.GeoPlaceEntry,
        val vector: QuantizedVector
    )

    private val prototypeCache = ConcurrentHashMap<String, List<EncodedGeoPrototype>>()
    private val buildLock = Any()

    /**
     * Loads or lazily encodes the offline landmark/city prototype vectors for the currently
     * installed CLIP/SigLIP2 model profile (thread-safe double-checked lock so multi-core
     * workers never redundantly run ONNX text encoding).
     */
    fun getOrBuildPrototypes(context: Context): List<EncodedGeoPrototype> {
        val appCtx = context.applicationContext
        val profile = SemanticIndexingSettings.getSelectedProfile(appCtx)
        if (!SemanticModelManager.isInstalled(appCtx, profile)) return emptyList()

        prototypeCache[profile.id]?.let { return it }
        synchronized(buildLock) {
            prototypeCache[profile.id]?.let { return it }
            val built = ArrayList<EncodedGeoPrototype>()
            for (entry in OfflineGeoNamesIndex.zeroShotPrototypes) {
                val prompt = entry.zeroShotPrompt ?: continue
                val rawVec = runCatching { ClipOnnxEngine.encodeText(appCtx, prompt, profile) }.getOrNull()
                    ?: continue
                val norm = SemanticVectorMath.l2Normalize(rawVec)
                built.add(EncodedGeoPrototype(entry, SemanticVectorMath.quantizeInt8(norm)))
            }
            if (built.isNotEmpty()) {
                prototypeCache[profile.id] = built
            }
            return built
        }
    }

    /**
     * Pure deterministic matcher (unit-testable without ONNX runtime):
     * compares [queryVector] against [prototypes], applies kinematic travel-cone verification
     * if anchors are supplied, and enforces strict similarity + margin + softmax gates to avoid
     * false positives on generic indoor/portrait photos.
     */
    fun matchZeroShotPrototypes(
        queryVector: QuantizedVector,
        prototypes: List<EncodedGeoPrototype>,
        targetTimestampMs: Long? = null,
        sortedAnchors: List<AiLocationSignalExtractors.RealAnchorRecord> = emptyList()
    ): LocationSignalCandidate? {
        if (prototypes.isEmpty()) return null

        data class ScoredProto(
            val entry: OfflineGeoNamesIndex.GeoPlaceEntry,
            val rawSim: Float,
            val effectiveSim: Float,
            val hasHardContradiction: Boolean
        )

        val scored = ArrayList<ScoredProto>(prototypes.size)
        for (proto in prototypes) {
            if (proto.vector.dim != queryVector.dim) continue
            val rawSim = SemanticVectorMath.dotProductQuantized(queryVector, proto.vector)
            // Skip kinematic physics on clearly non-matching prototypes to cut CPU by ~10x
            val physics = if (rawSim >= 0.18f && targetTimestampMs != null && sortedAnchors.isNotEmpty()) {
                GeoPhysicsVerifier.verifyCandidatePhysics(
                    latitude = proto.entry.latitude,
                    longitude = proto.entry.longitude,
                    targetTimestampMs = targetTimestampMs,
                    sceneLighting = SceneLighting.INDOOR_OR_UNKNOWN,
                    sortedAnchors = sortedAnchors
                )
            } else {
                null
            }
            val hardBad = physics?.hasHardContradiction == true
            val effectiveSim = if (hardBad) rawSim * 0.55f else rawSim * (physics?.confidenceMultiplier?.toFloat() ?: 1f)
            scored.add(ScoredProto(proto.entry, rawSim, effectiveSim, hardBad))
        }

        if (scored.size < 2) return null
        scored.sortByDescending { it.effectiveSim }

        val top = scored[0]
        val second = scored[1]

        // Strict abstention gates so generic photos never trigger a false landmark match
        if (top.hasHardContradiction) return null
        if (top.rawSim < MIN_COSINE_SIMILARITY) return null
        val margin = top.effectiveSim - second.effectiveSim
        if (margin < MIN_MARGIN_OVER_SECOND) return null

        // Temperature-scaled softmax over top-8 prototypes for calibrated probability
        val topSlice = scored.take(8)
        val maxVal = top.effectiveSim.toDouble()
        var expSum = 0.0
        for (item in topSlice) {
            expSum += exp((item.effectiveSim.toDouble() - maxVal) / SOFTMAX_TEMPERATURE)
        }
        val topProb = (1.0 / expSum.coerceAtLeast(1e-9)).coerceIn(0.0, 1.0)
        if (topProb < MIN_SOFTMAX_PROB) return null

        val confidence = (0.42 + (topProb - MIN_SOFTMAX_PROB) * 0.65 + (margin * 2.0))
            .toFloat()
            .coerceIn(0.42f, 0.80f)

        val simPct = (top.rawSim * 100f).toInt()
        return LocationSignalCandidate(
            latitude = top.entry.latitude,
            longitude = top.entry.longitude,
            accuracyMeters = if (top.entry.isLandmark) top.entry.defaultAccuracyMeters.coerceAtLeast(250.0) else top.entry.defaultAccuracyMeters,
            confidence = confidence,
            source = LocationEvidenceSource.ZERO_SHOT_VISUAL,
            placeName = top.entry.displayName,
            reasoning = "Offline visual match to ${top.entry.displayName} (${simPct}% zero-shot CLIP score)",
            clues = listOf("Offline CLIP: ${top.entry.name}")
        )
    }

    /**
     * Convenience entry point using the active on-device CLIP/SigLIP2 model.
     */
    fun estimateOffline(
        context: Context,
        queryVector: QuantizedVector?,
        targetTimestampMs: Long? = null,
        sortedAnchors: List<AiLocationSignalExtractors.RealAnchorRecord> = emptyList()
    ): LocationSignalCandidate? {
        if (queryVector == null) return null
        val prototypes = getOrBuildPrototypes(context)
        if (prototypes.isEmpty()) return null
        return matchZeroShotPrototypes(
            queryVector = queryVector,
            prototypes = prototypes,
            targetTimestampMs = targetTimestampMs,
            sortedAnchors = sortedAnchors
        )
    }
}
