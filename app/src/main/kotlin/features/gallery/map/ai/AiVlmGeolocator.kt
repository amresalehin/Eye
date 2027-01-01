package com.amresalehin.emre.gallery.map

import android.content.Context
import android.net.Uri
import com.amresalehin.emre.ai.client.AiClient
import com.amresalehin.emre.ai.ocr.TesseractOcr
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.core.preferences.AiConfig
import com.amresalehin.emre.core.preferences.AiFeatureSlot
import com.amresalehin.emre.core.preferences.AiPreferencesManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.Locale

/**
 * Vision-Language Model (VLM) Forensic OSINT photo geolocator.
 *
 * Uses Emre's unified [AiClient] (supporting Gemini, OpenAI, Anthropic, Ollama, and
 * on-device local VLMs) with structured multi-hypothesis reasoning:
 * - Emits top-3 ranked location hypotheses + scene lighting classification (`daylight`, `golden_hour`, `twilight`, `night`, `indoor`).
 * - Cross-checks every hypothesis against [GeoPhysicsVerifier] (NOAA Solar Position + Kinematic Travel Cone).
 * - Automatically promotes Hypothesis #2/#3 if Hypothesis #1 violates solar elevation or physical travel speed.
 * - Refines coarse landmark coordinates via [GeoPhysicsVerifier.geocodeWithRegionalPrior].
 */
object AiVlmGeolocator {

    /**
     * Resolves the best configured vision-capable [AiConfig], preferring [AiFeatureSlot.MEDIA_ANALYSIS]
     * and falling back to [AiFeatureSlot.ASK_EMRE]. Returns `null` if no AI provider is configured.
     */
    suspend fun resolveVisionConfig(context: Context): AiConfig? {
        val prefs = AiPreferencesManager(context.applicationContext)
        val mediaCfg = runCatching { prefs.currentConfigFor(AiFeatureSlot.MEDIA_ANALYSIS) }.getOrNull()
        if (mediaCfg != null && mediaCfg.enabled && mediaCfg.baseUrl.isNotBlank() && mediaCfg.modelId.isNotBlank()) {
            return mediaCfg
        }
        val askCfg = runCatching { prefs.currentConfigFor(AiFeatureSlot.ASK_EMRE) }.getOrNull()
        if (askCfg != null && askCfg.enabled && askCfg.baseUrl.isNotBlank() && askCfg.modelId.isNotBlank()) {
            return askCfg
        }
        return null
    }

    /**
     * Runs multimodal forensic VLM geolocation on [item], cross-checking hypotheses against
     * UTC solar physics and verified EXIF GPS anchors.
     */
    suspend fun estimateWithVlm(
        context: Context,
        item: MediaItem,
        config: AiConfig? = null,
        coarsePriorHint: String? = null,
        targetTimestampMs: Long? = null,
        sortedAnchors: List<AiLocationSignalExtractors.RealAnchorRecord> = emptyList(),
        priorLat: Double? = null,
        priorLon: Double? = null
    ): LocationSignalCandidate? = withContext(Dispatchers.IO) {
        if (item.isVideo) return@withContext null
        val activeConfig = config ?: resolveVisionConfig(context) ?: return@withContext null
        if (!activeConfig.enabled) return@withContext null

        val cachedOcr = runCatching {
            TesseractOcr.readCachedResults(context, Uri.parse(item.uri))
                .mapNotNull { it.text.takeIf { t -> t.isNotBlank() } }
                .joinToString(" | ")
                .take(500)
        }.getOrDefault("")

        val prompt = buildGeolocationPrompt(
            ocrSnippet = cachedOcr,
            coarsePriorHint = coarsePriorHint
        )

        val rawResponse = AiClient.shared.askAboutImage(
            context = context.applicationContext,
            mediaUri = item.uri,
            question = prompt,
            config = activeConfig.copy(
                analysisForceJsonMode = true,
                analysisTemperature = 0.1f,
                analysisMaxTokens = 1400
            )
        ).getOrNull() ?: return@withContext null

        parseVlmGeolocationResponse(
            context = context,
            rawResponse = rawResponse,
            targetTimestampMs = targetTimestampMs,
            sortedAnchors = sortedAnchors,
            priorLat = priorLat,
            priorLon = priorLon
        )
    }

    internal fun buildGeolocationPrompt(
        ocrSnippet: String = "",
        coarsePriorHint: String? = null
    ): String = buildString {
        appendLine("You are a forensic OSINT visual geolocation analyst. Perform a strict two-stage analysis:")
        appendLine("Stage 1 — Extract objective visual evidence:")
        appendLine("- Outdoor clues: recognizable landmarks, monuments, skylines, bridges, mountains, transit lines, street signs, road markings, bollards, utility poles, license plates, driving side, vegetation/biome")
        appendLine("- Indoor clues: venue signage, restaurant menus/tableware, receipts, Wi-Fi placards, noticeboards, museum plaques, electrical outlets/switches, appliance/fan brands, book/packaging scripts, and any exterior landmarks or sky visible through windows")
        appendLine("- Text & identifiers: storefront names, scripts/alphabets, phone STD/area codes, postal/PIN codes, domain TLDs")
        appendLine("- Lighting condition: daylight, golden_hour, twilight, night, or indoor")
        appendLine("Stage 2 — Emit up to 3 ranked location hypotheses (most likely first). Never fabricate precision: if only city-level is supported, set accuracyMeters >= 4000.")
        appendLine()
        if (ocrSnippet.isNotBlank()) {
            appendLine("Extracted OCR text from this image (may be noisy): $ocrSnippet")
        }
        if (!coarsePriorHint.isNullOrBlank()) {
            appendLine("Optional library context hint (verify independently against the image; ignore if visual evidence contradicts it): $coarsePriorHint")
        }
        appendLine()
        appendLine("If the image is an indoor generic shot, close-up object, portrait, meme, or lacks reliable geographic clues, set \"canEstimate\": false and do NOT guess.")
        appendLine("Return ONLY a valid JSON object with this exact schema:")
        appendLine(
            """
            {
              "canEstimate": true,
              "lightingCondition": "daylight",
              "hypotheses": [
                {
                  "placeName": "Specific landmark, neighborhood, or venue name",
                  "city": "City name or empty string",
                  "region": "State/province or empty string",
                  "country": "Country name or empty string",
                  "latitude": 22.5448,
                  "longitude": 88.3426,
                  "accuracyMeters": 250,
                  "confidence": 0.85,
                  "clues": ["short clue 1", "short clue 2"],
                  "reasoning": "One concise sentence explaining the visual evidence."
                }
              ]
            }
            """.trimIndent()
        )
    }

    internal fun parseVlmGeolocationResponse(
        context: Context?,
        rawResponse: String,
        targetTimestampMs: Long? = null,
        sortedAnchors: List<AiLocationSignalExtractors.RealAnchorRecord> = emptyList(),
        priorLat: Double? = null,
        priorLon: Double? = null
    ): LocationSignalCandidate? {
        val obj = runCatching { AiClient.extractJsonObject(rawResponse) }.getOrNull() ?: return null
        if (!obj.optBoolean("canEstimate", true)) return null

        val lighting = SceneLighting.fromRaw(obj.optString("lightingCondition", ""))

        // Support both v2 multi-hypothesis array AND v1 flat single-object schema
        val rawHypotheses = ArrayList<JSONObject>(3)
        val hypArr = obj.optJSONArray("hypotheses")
        if (hypArr != null && hypArr.length() > 0) {
            for (i in 0 until minOf(3, hypArr.length())) {
                hypArr.optJSONObject(i)?.let { rawHypotheses.add(it) }
            }
        } else {
            rawHypotheses.add(obj)
        }

        data class ScoredHypothesis(
            val candidate: LocationSignalCandidate,
            val physics: PhysicsVerificationResult?,
            val effectiveScore: Double
        )

        val scored = ArrayList<ScoredHypothesis>(rawHypotheses.size)
        for (h in rawHypotheses) {
            val candidate = parseSingleHypothesis(
                context = context,
                obj = h,
                lighting = lighting,
                priorLat = priorLat,
                priorLon = priorLon
            ) ?: continue

            val physics = if (targetTimestampMs != null && (sortedAnchors.isNotEmpty() || lighting != SceneLighting.INDOOR_OR_UNKNOWN)) {
                GeoPhysicsVerifier.verifyCandidatePhysics(
                    latitude = candidate.latitude,
                    longitude = candidate.longitude,
                    targetTimestampMs = targetTimestampMs,
                    sceneLighting = lighting,
                    sortedAnchors = sortedAnchors
                )
            } else {
                null
            }

            val multiplier = physics?.confidenceMultiplier ?: 1.0
            val effectiveScore = candidate.confidence.toDouble() * multiplier
            scored.add(ScoredHypothesis(candidate, physics, effectiveScore))
        }

        if (scored.isEmpty()) return null

        // Prefer hypotheses without hard physics contradictions; otherwise pick highest physics-adjusted score
        val best = scored
            .sortedWith(
                compareByDescending<ScoredHypothesis> { it.physics?.hasHardContradiction != true }
                    .thenByDescending { it.effectiveScore }
            )
            .first()

        val adjustedConfidence = (best.candidate.confidence * (best.physics?.confidenceMultiplier ?: 1.0))
            .toFloat()
            .coerceIn(0.10f, 0.95f)
        if (adjustedConfidence < 0.25f) return null

        return best.candidate.copy(
            confidence = adjustedConfidence,
            sceneLighting = lighting
        )
    }

    private fun parseSingleHypothesis(
        context: Context?,
        obj: JSONObject,
        lighting: SceneLighting,
        priorLat: Double?,
        priorLon: Double?
    ): LocationSignalCandidate? {
        val confidence = obj.optDouble("confidence", Double.NaN)
            .takeIf { it.isFinite() }
            ?.toFloat()
            ?.coerceIn(0f, 0.95f)
            ?: 0.55f
        if (confidence < 0.30f) return null

        var lat = obj.optDouble("latitude", Double.NaN)
        var lon = obj.optDouble("longitude", Double.NaN)
        val placeName = obj.optString("placeName", "").trim()
        val city = obj.optString("city", "").trim()
        val region = obj.optString("region", "").trim()
        val country = obj.optString("country", "").trim()
        val reasoning = obj.optString("reasoning", "").trim()

        val displayPlace = listOf(placeName, city, region, country)
            .filter { it.isNotBlank() }
            .distinctBy { it.lowercase(Locale.ROOT) }
            .take(2)
            .joinToString(", ")
            .ifBlank { null }

        val geocodeQuery = listOf(placeName, city, region, country)
            .filter { it.isNotBlank() }
            .distinctBy { it.lowercase(Locale.ROOT) }
            .joinToString(", ")

        var accuracyMeters = obj.optDouble("accuracyMeters", Double.NaN)
            .takeIf { it.isFinite() && it > 0.0 }
            ?.coerceIn(25.0, 50_000.0)
            ?: when {
                placeName.isNotBlank() -> 350.0
                city.isNotBlank() -> 4_500.0
                region.isNotBlank() -> 25_000.0
                else -> 50_000.0
            }

        val hasValidRawCoords = CustomMapPlace.isValidCoordinate(lat, lon) && !(lat == 0.0 && lon == 0.0)

        // Refine via region-bounded Geocoder when coordinates are missing or coarse
        if (context != null && geocodeQuery.isNotBlank() && (!hasValidRawCoords || accuracyMeters > 1_000.0)) {
            val geocoded = GeoPhysicsVerifier.geocodeWithRegionalPrior(
                context = context,
                query = geocodeQuery,
                priorLat = priorLat,
                priorLon = priorLon
            )
            if (geocoded != null && CustomMapPlace.isValidCoordinate(geocoded.latitude, geocoded.longitude)) {
                if (!hasValidRawCoords) {
                    lat = geocoded.latitude
                    lon = geocoded.longitude
                } else {
                    val delta = CustomMapPlace.haversineMeters(lat, lon, geocoded.latitude, geocoded.longitude)
                    if (delta <= 25_000.0) {
                        lat = geocoded.latitude
                        lon = geocoded.longitude
                        accuracyMeters = minOf(accuracyMeters, 300.0)
                    }
                }
            }
        }

        if (!CustomMapPlace.isValidCoordinate(lat, lon) || (lat == 0.0 && lon == 0.0)) return null

        val cluesArr = obj.optJSONArray("clues")
        val clues = buildList {
            if (cluesArr != null) {
                for (i in 0 until cluesArr.length()) {
                    val c = cluesArr.optString(i, "").trim()
                    if (c.isNotBlank()) add(c)
                }
            }
        }.take(5)

        return LocationSignalCandidate(
            latitude = lat,
            longitude = lon,
            accuracyMeters = accuracyMeters,
            confidence = confidence,
            source = LocationEvidenceSource.VLM_GEOREASONING,
            placeName = displayPlace,
            reasoning = reasoning.ifBlank {
                if (displayPlace != null) "Vision AI identified $displayPlace from visual clues"
                else "Estimated by Vision AI from visual landmarks and context"
            },
            clues = clues.ifEmpty { listOfNotNull(displayPlace) },
            sceneLighting = lighting
        )
    }
}
