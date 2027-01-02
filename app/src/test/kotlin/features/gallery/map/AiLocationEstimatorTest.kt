package com.amresalehin.emre.gallery.map

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.amresalehin.emre.ai.embeddings.SemanticVectorMath
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.search.PlaceLocationResolver
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.osmdroid.util.GeoPoint
import org.robolectric.RobolectricTestRunner
import java.util.Calendar
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
class AiLocationEstimatorTest {

    private fun fakeMedia(
        uri: String = "content://media/external/images/media/1",
        name: String = "IMG_20261010_120000.jpg",
        relativePath: String = "DCIM/Camera/",
        dateTakenMillis: Long = 1_760_000_000_000L
    ) = MediaItem(
        id = 1L,
        uri = uri,
        name = name,
        mimeType = "image/jpeg",
        dateAddedSeconds = dateTakenMillis / 1000L,
        dateTakenMillis = dateTakenMillis,
        sizeBytes = 1024L,
        width = 4000,
        height = 3000,
        relativePath = relativePath,
        isVideo = false
    )

    private fun utcMillis(year: Int, month: Int, day: Int, hour: Int, minute: Int = 0): Long {
        return Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            set(Calendar.YEAR, year)
            set(Calendar.MONTH, month - 1)
            set(Calendar.DAY_OF_MONTH, day)
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    @Test
    fun eligibilitySkipsScreenshotsAndBlocksTemporalForWhatsApp() {
        val screenshot = fakeMedia(name = "Screenshot_20261010.png", relativePath = "Pictures/Screenshots/")
        val screenshotElig = AiLocationSignalExtractors.classifyEligibility(screenshot)
        assertFalse(screenshotElig.eligibleForTemporalAndSocial)
        assertFalse(screenshotElig.eligibleForVisualAndVlm)

        val whatsapp = fakeMedia(name = "IMG-20261010-WA0001.jpg", relativePath = "Android/media/com.whatsapp/WhatsApp Images/")
        val waElig = AiLocationSignalExtractors.classifyEligibility(whatsapp)
        assertFalse(waElig.eligibleForTemporalAndSocial)
        assertTrue(waElig.eligibleForVisualAndVlm)

        val camera = fakeMedia()
        val camElig = AiLocationSignalExtractors.classifyEligibility(camera)
        assertTrue(camElig.eligibleForTemporalAndSocial)
        assertTrue(camElig.eligibleForVisualAndVlm)
    }

    @Test
    fun defaultOptionsDoNotSkipScreenshotsMessagingOrDownloads() {
        val defaults = AiLocationEstimationOptions()
        assertFalse(defaults.skipScreenshotsAndDownloads)
        assertTrue(defaults.allowFileTimeFallback)
        assertEquals(360, defaults.maxTemporalGapMinutes)
        assertTrue(PhotoMapLocationCache.CachedLocation(GeoPoint(22.5, 88.3), source = "estimated_ai_temporal").isAiEstimated)
        assertTrue(PhotoMapLocationCache.CachedLocation(GeoPoint(22.5, 88.3), source = "estimated_ai_temporal").isEstimated)
        assertTrue(PhotoMapLocationCache.CachedLocation(GeoPoint(22.5, 88.3), source = "user_confirmed_ai_temporal").isAiEstimated)
        assertFalse(PhotoMapLocationCache.CachedLocation(GeoPoint(22.5, 88.3), source = PhotoMapLocationCache.SOURCE_EXIF).isAiEstimated)

        val seedVec = SemanticVectorMath.quantizeInt8(SemanticVectorMath.l2Normalize(floatArrayOf(1f, 0f, 0f, 0f)))
        val screenshot = fakeMedia(
            uri = "content://media/external/images/media/10",
            name = "Screenshot_20261010.png",
            relativePath = "Pictures/Screenshots/"
        )
        val whatsapp = fakeMedia(
            uri = "content://media/external/images/media/11",
            name = "IMG-20261010-WA0001.jpg",
            relativePath = "Android/media/com.whatsapp/WhatsApp Images/"
        )
        val downloaded = fakeMedia(
            uri = "content://media/external/images/media/12",
            name = "received_12345.jpg",
            relativePath = "Download/"
        )
        val vectors = mapOf(
            "seed" to seedVec,
            screenshot.uri to seedVec,
            whatsapp.uri to seedVec,
            downloaded.uri to seedVec
        )
        val matches = AiLocationSignalExtractors.findVisuallyMatchingUnlocatedPhotos(
            seedUri = "seed",
            allVectors = vectors,
            unlocatedItems = listOf(screenshot, whatsapp, downloaded)
        )
        assertEquals(3, matches.size)
    }

    @Test
    fun temporalEstimatorHandlesStationaryStayAndCustomPlace() {
        val t0 = 1_760_000_000_000L
        val anchors = listOf(
            AiLocationSignalExtractors.RealAnchorRecord("u1", t0 - 600_000L, 22.5448, 88.3426, 15.0),
            AiLocationSignalExtractors.RealAnchorRecord("u2", t0 + 600_000L, 22.5450, 88.3428, 15.0)
        )
        val victoria = CustomMapPlace(
            id = "p1",
            name = "Victoria Memorial",
            latitude = 22.5448,
            longitude = 88.3426,
            radiusMeters = 500.0
        )

        val signal = AiLocationSignalExtractors.estimateFromTemporalAnchors(
            targetTimestampMs = t0,
            sortedAnchors = anchors,
            customPlaces = listOf(victoria)
        )
        assertNotNull(signal)
        assertEquals(LocationEvidenceSource.CUSTOM_PLACE_MATCH, signal!!.source)
        assertEquals("Victoria Memorial", signal.placeName)
        assertTrue(signal.confidence >= 0.85f)
        assertTrue(signal.accuracyMeters <= 150.0)
    }

    @Test
    fun temporalEstimatorAvoidsMidpointBugAcrossCities() {
        val t0 = 1_760_000_000_000L
        // Kolkata to Delhi (~1300 km) within 90 minutes -> flight/teleport jump
        val anchors = listOf(
            AiLocationSignalExtractors.RealAnchorRecord("u1", t0 - 2_700_000L, 22.5726, 88.3639, 15.0),
            AiLocationSignalExtractors.RealAnchorRecord("u2", t0 + 2_700_000L, 28.6139, 77.2090, 15.0)
        )

        val signal = AiLocationSignalExtractors.estimateFromTemporalAnchors(
            targetTimestampMs = t0,
            sortedAnchors = anchors,
            maxGapMinutes = 120
        )
        // Must NOT invent a midpoint somewhere in Bihar/UP!
        assertNull(signal)
    }

    @Test
    fun visualPlaceRecognitionClustersAgreeingGeotaggedPhotosAndRejectsOutlier() {
        val targetVec = SemanticVectorMath.quantizeInt8(SemanticVectorMath.l2Normalize(floatArrayOf(1f, 0f, 0f, 0f)))
        val matchVec1 = SemanticVectorMath.quantizeInt8(SemanticVectorMath.l2Normalize(floatArrayOf(0.95f, 0.31f, 0f, 0f)))
        val matchVec2 = SemanticVectorMath.quantizeInt8(SemanticVectorMath.l2Normalize(floatArrayOf(0.94f, 0.34f, 0f, 0f)))
        val outlierVec = SemanticVectorMath.quantizeInt8(SemanticVectorMath.l2Normalize(floatArrayOf(0.75f, 0.66f, 0f, 0f)))

        val vectors = mapOf(
            "target" to targetVec,
            "m1" to matchVec1,
            "m2" to matchVec2,
            "outlier" to outlierVec
        )
        val anchors = mapOf(
            "m1" to AiLocationSignalExtractors.RealAnchorRecord("m1", 1_760_000_000_000L, 22.5448, 88.3426, 15.0),
            "m2" to AiLocationSignalExtractors.RealAnchorRecord("m2", 1_760_000_100_000L, 22.5451, 88.3429, 15.0),
            "outlier" to AiLocationSignalExtractors.RealAnchorRecord("outlier", 1_760_000_200_000L, 48.8566, 2.3522, 15.0)
        )

        val signal = AiLocationSignalExtractors.estimateFromVisualPlaceRecognition(
            targetUri = "target",
            allVectors = vectors,
            realGeoByUri = anchors
        )
        assertNotNull(signal)
        assertEquals(LocationEvidenceSource.VISUAL_SIMILARITY, signal!!.source)
        assertEquals(22.545, signal.latitude, 0.01)
        assertEquals(88.343, signal.longitude, 0.01)
        assertTrue(signal.confidence >= 0.70f)
    }

    @Test
    fun vprLoweRatioTestRejectsAmbiguousTwinClustersAndKinematicRerankingBreaksTie() {
        val targetVec = SemanticVectorMath.quantizeInt8(SemanticVectorMath.l2Normalize(floatArrayOf(1f, 0f, 0f, 0f)))
        val twinVecA = SemanticVectorMath.quantizeInt8(SemanticVectorMath.l2Normalize(floatArrayOf(0.92f, 0.39f, 0f, 0f)))
        val twinVecB = SemanticVectorMath.quantizeInt8(SemanticVectorMath.l2Normalize(floatArrayOf(0.91f, 0.41f, 0f, 0f)))

        val vectors = mapOf(
            "target" to targetVec,
            "kolkata_1" to twinVecA,
            "paris_1" to twinVecB
        )
        val t0 = 1_760_000_000_000L
        val anchorsMap = mapOf(
            "kolkata_1" to AiLocationSignalExtractors.RealAnchorRecord("kolkata_1", t0 - 86_400_000L, 22.5448, 88.3426, 15.0),
            "paris_1" to AiLocationSignalExtractors.RealAnchorRecord("paris_1", t0 - 86_400_000L, 48.8566, 2.3522, 15.0)
        )

        // Without kinematic context, two nearly-identical visual hits in different cities MUST be rejected by Lowe's Ratio Test
        val ambiguous = AiLocationSignalExtractors.estimateFromVisualPlaceRecognition(
            targetUri = "target",
            allVectors = vectors,
            realGeoByUri = anchorsMap
        )
        assertNull("Ambiguous twin VPR clusters should be rejected by Lowe's Ratio Test", ambiguous)

        // With a verified GPS anchor in Kolkata 20 minutes earlier, kinematic reranking resolves the tie cleanly!
        val recentKolkataAnchor = listOf(
            AiLocationSignalExtractors.RealAnchorRecord("recent", t0 - 1_200_000L, 22.5500, 88.3500, 15.0)
        )
        val resolved = AiLocationSignalExtractors.estimateFromVisualPlaceRecognition(
            targetUri = "target",
            allVectors = vectors,
            realGeoByUri = anchorsMap,
            targetTimestampMs = t0,
            sortedAnchors = recentKolkataAnchor
        )
        assertNotNull("Kinematic travel cone should break VPR tie cleanly", resolved)
        assertEquals(22.5448, resolved!!.latitude, 0.01)
    }

    @Test
    fun fusionEngineBoostsMultiModalAgreementAndAssignsGradeAPlus() {
        val temporal = LocationSignalCandidate(
            latitude = 22.5448,
            longitude = 88.3426,
            accuracyMeters = 120.0,
            confidence = 0.74f,
            source = LocationEvidenceSource.TEMPORAL_ANCHOR,
            reasoning = "Nearby photo 8 min away"
        )
        val vpr = LocationSignalCandidate(
            latitude = 22.5450,
            longitude = 88.3427,
            accuracyMeters = 90.0,
            confidence = 0.78f,
            source = LocationEvidenceSource.VISUAL_SIMILARITY,
            placeName = "Victoria Memorial",
            reasoning = "Matched 3 visually similar photos"
        )
        val badFolder = LocationSignalCandidate(
            latitude = 51.5074,
            longitude = -0.1278,
            accuracyMeters = 3500.0,
            confidence = 0.45f,
            source = LocationEvidenceSource.FILENAME_FOLDER_CLUE,
            placeName = "London",
            reasoning = "Folder name match"
        )

        val fused = AiLocationFusionEngine.fuse("target", listOf(temporal, vpr, badFolder))
        assertNotNull(fused)
        assertEquals(22.545, fused!!.latitude, 0.005)
        assertEquals(88.343, fused.longitude, 0.005)
        assertEquals("Victoria Memorial", fused.placeName)
        assertTrue("Multi-modal agreement should boost confidence", fused.confidenceScore > 0.85f)
        assertTrue("Inverse-variance fusion should tighten CEP50", fused.cep50Meters < 90.0)
        assertTrue("CEP95 should exceed CEP50", fused.cep95Meters > fused.cep50Meters)
        assertEquals(VerificationGrade.A_PLUS, fused.verificationGrade)
        assertEquals("Verified", fused.confidenceLabel)
    }

    @Test
    fun irlsHuberFusionSuppressesMildInClusterOutlier() {
        val sig1 = LocationSignalCandidate(22.5448, 88.3426, 40.0, 0.86f, LocationEvidenceSource.TEMPORAL_ANCHOR)
        val sig2 = LocationSignalCandidate(22.5449, 88.3427, 45.0, 0.84f, LocationEvidenceSource.VISUAL_SIMILARITY)
        val sig3 = LocationSignalCandidate(22.5447, 88.3425, 50.0, 0.80f, LocationEvidenceSource.OCR_TEXT_CLUE)
        // Mildly noisy signal ~600m away (still inside cluster radius, but should be down-weighted by Huber loss)
        val noisy = LocationSignalCandidate(22.5502, 88.3426, 400.0, 0.65f, LocationEvidenceSource.SOCIAL_COOCCURRENCE)

        val fused = AiLocationFusionEngine.fuse("target", listOf(sig1, sig2, sig3, noisy))
        assertNotNull(fused)
        val errFromTruth = CustomMapPlace.haversineMeters(22.5448, 88.3426, fused!!.latitude, fused.longitude)
        assertTrue("IRLS Huber should keep fused pin within 40 m of tight consensus, got $errFromTruth m", errFromTruth < 40.0)
        assertEquals(VerificationGrade.A_PLUS, fused.verificationGrade)
    }

    @Test
    fun noaaSolarPositionVerifiesDaylightAndFlagsNightContradiction() {
        // June 21, 06:00 UTC is ~11:30 AM IST in Kolkata (near solar zenith)
        val kolkataNoonUtc = utcMillis(2026, 6, 21, 6, 0)
        val (noonElev, _) = GeoPhysicsVerifier.computeSolarPosition(22.5726, 88.3639, kolkataNoonUtc)
        assertTrue("Expected high noon solar elevation in Kolkata, got $noonElev", noonElev > 75.0)

        // June 21, 18:00 UTC is ~11:30 PM IST in Kolkata (deep night)
        val kolkataMidnightUtc = utcMillis(2026, 6, 21, 18, 0)
        val (nightElev, _) = GeoPhysicsVerifier.computeSolarPosition(22.5726, 88.3639, kolkataMidnightUtc)
        assertTrue("Expected deep negative elevation at Kolkata midnight, got $nightElev", nightElev < -30.0)

        val contradiction = GeoPhysicsVerifier.verifyCandidatePhysics(
            latitude = 22.5726,
            longitude = 88.3639,
            targetTimestampMs = kolkataMidnightUtc,
            sceneLighting = SceneLighting.DAYLIGHT,
            sortedAnchors = emptyList()
        )
        assertEquals(false, contradiction.solarConsistent)
        assertTrue(contradiction.hasHardContradiction)

        val verified = GeoPhysicsVerifier.verifyCandidatePhysics(
            latitude = 22.5726,
            longitude = 88.3639,
            targetTimestampMs = kolkataNoonUtc,
            sceneLighting = SceneLighting.DAYLIGHT,
            sortedAnchors = emptyList()
        )
        assertEquals(true, verified.solarConsistent)
        assertFalse(verified.hasHardContradiction)
    }

    @Test
    fun multipathSpikeFilterStripsSinglePointTeleportGlitch() {
        val t0 = 1_760_000_000_000L
        val raw = listOf(
            AiLocationSignalExtractors.RealAnchorRecord("a1", t0, 22.5448, 88.3426, 15.0),
            // 50 km hardware GPS glitch 15 seconds later
            AiLocationSignalExtractors.RealAnchorRecord("glitch", t0 + 15_000L, 23.0000, 88.3426, 15.0),
            AiLocationSignalExtractors.RealAnchorRecord("a2", t0 + 30_000L, 22.5450, 88.3428, 15.0)
        )

        val cleaned = GeoPhysicsVerifier.filterMultipathSpikes(raw)
        assertEquals(2, cleaned.size)
        assertFalse(cleaned.any { it.mediaUri == "glitch" })
    }

    @Test
    fun kinematicTravelConeHardRejectsImpossibleJumpInStrictMode() {
        val t0 = utcMillis(2026, 6, 21, 6, 0)
        val kolkataAnchor = listOf(
            AiLocationSignalExtractors.RealAnchorRecord("a1", t0 - 600_000L, 22.5448, 88.3426, 15.0)
        )
        // Candidate claims London 10 minutes after a verified Kolkata GPS photo
        val impossibleLondon = LocationSignalCandidate(
            latitude = 51.5074,
            longitude = -0.1278,
            accuracyMeters = 150.0,
            confidence = 0.85f,
            source = LocationEvidenceSource.VLM_GEOREASONING,
            placeName = "London"
        )

        val strictResult = AiLocationFusionEngine.fuse(
            mediaUri = "target",
            rawSignals = listOf(impossibleLondon),
            targetTimestampMs = t0,
            sortedAnchors = kolkataAnchor,
            enablePhysicsVerification = true,
            strictPrecisionMode = true
        )
        assertNull("Strict mode must hard-reject kinematic travel-cone violations", strictResult)

        val nonStrictResult = AiLocationFusionEngine.fuse(
            mediaUri = "target",
            rawSignals = listOf(impossibleLondon),
            minConfidence = 0.10f,
            targetTimestampMs = t0,
            sortedAnchors = kolkataAnchor,
            enablePhysicsVerification = true,
            strictPrecisionMode = false
        )
        assertNotNull(nonStrictResult)
        assertEquals(VerificationGrade.REJECTED, nonStrictResult!!.verificationGrade)
        assertEquals(false, nonStrictResult.kinematicConsistent)
    }

    @Test
    fun vlmMultiHypothesisPromotesPhysicsConsistentAlternative() {
        // 06:00 UTC on June 21: New York is 02:00 AM (night, sun ~ -26°), Kolkata is 11:30 AM (daylight, sun ~ +86°)
        val t0 = utcMillis(2026, 6, 21, 6, 0)
        val kolkataAnchor = listOf(
            AiLocationSignalExtractors.RealAnchorRecord("a1", t0 - 1_800_000L, 22.5500, 88.3500, 15.0)
        )
        val multiJson = """
            {
              "canEstimate": true,
              "lightingCondition": "daylight",
              "hypotheses": [
                {
                  "placeName": "Central Park Bridge",
                  "city": "New York",
                  "country": "USA",
                  "latitude": 40.7711,
                  "longitude": -73.9742,
                  "accuracyMeters": 200,
                  "confidence": 0.84,
                  "clues": ["Stone arch bridge"],
                  "reasoning": "Resembles a stone park bridge in New York."
                },
                {
                  "placeName": "Victoria Memorial Gardens",
                  "city": "Kolkata",
                  "country": "India",
                  "latitude": 22.5448,
                  "longitude": 88.3426,
                  "accuracyMeters": 180,
                  "confidence": 0.78,
                  "clues": ["White marble facade", "Tropical palms"],
                  "reasoning": "White marble dome and palm-lined gardens in Kolkata."
                }
              ]
            }
        """.trimIndent()

        val selected = AiVlmGeolocator.parseVlmGeolocationResponse(
            context = null,
            rawResponse = multiJson,
            targetTimestampMs = t0,
            sortedAnchors = kolkataAnchor
        )
        assertNotNull(selected)
        assertEquals("Victoria Memorial Gardens, Kolkata", selected!!.placeName)
        assertEquals(22.5448, selected.latitude, 0.001)
        assertEquals(SceneLighting.DAYLIGHT, selected.sceneLighting)
    }

    @Test
    fun vlmResponseParserHandlesFencedJsonAndAbstention() {
        val fenced = """
            ```json
            {
              "canEstimate": true,
              "placeName": "Howrah Bridge",
              "city": "Kolkata",
              "region": "West Bengal",
              "country": "India",
              "latitude": 22.5851,
              "longitude": 88.3468,
              "accuracyMeters": 180,
              "confidence": 0.91,
              "clues": ["Cantilever steel span", "Yellow Ambassador taxis"],
              "reasoning": "Iconic cantilever bridge over the Hooghly River."
            }
            ```
        """.trimIndent()

        val parsed = AiVlmGeolocator.parseVlmGeolocationResponse(context = null, rawResponse = fenced)
        assertNotNull(parsed)
        assertEquals(LocationEvidenceSource.VLM_GEOREASONING, parsed!!.source)
        assertEquals("Howrah Bridge, Kolkata", parsed.placeName)
        assertEquals(22.5851, parsed.latitude, 0.0001)
        assertEquals(88.3468, parsed.longitude, 0.0001)
        assertEquals(2, parsed.clues.size)

        val abstain = """{"canEstimate": false, "confidence": 0.1, "reasoning": "Generic indoor ceiling"}"""
        assertNull(AiVlmGeolocator.parseVlmGeolocationResponse(context = null, rawResponse = abstain))
    }

    @Test
    fun ocrPlaceClueExtractorFindsStructuredLandmarksAndStreets() {
        val text = "Welcome to Howrah Junction\nPark Street Metro\nTotal Rs 250"
        val phrases = AiLocationSignalExtractors.extractPlaceCluePhrases(text)
        assertTrue(phrases.any { it.contains("Howrah Junction") })
        assertTrue(phrases.any { it.contains("Park Street") })
    }

    @Test
    fun offlineGeoNamesResolvesAliasesLandmarksAndReverseGrid() {
        val alias = OfflineGeoNamesIndex.findByName("Calcutta")
        assertNotNull(alias)
        assertEquals("Kolkata", alias!!.name)

        val phrase = OfflineGeoNamesIndex.findByName("Trip to Howrah Bridge 2026")
        assertNotNull(phrase)
        assertEquals("Howrah Bridge", phrase!!.name)
        assertTrue(phrase.isLandmark)

        val rev = OfflineGeoNamesIndex.nearestPlace(22.5449, 88.3427)
        assertNotNull(rev)
        assertEquals("Victoria Memorial", rev!!.name)
    }

    @Test
    fun cameraAwarePairingBoostsSameCameraAndBlocksCrossCameraRouteJump() {
        val t0 = 1_760_000_000_000L
        val phoneSig = AiLocationSignalExtractors.normalizeCameraSignature("Samsung", "SM-S928B")
        val dslrSig = AiLocationSignalExtractors.normalizeCameraSignature("Sony", "ILCE-7M4")

        // 1. Stationary stay: same camera should have higher confidence and tighter accuracy than different camera
        val stationary = listOf(
            AiLocationSignalExtractors.RealAnchorRecord("p1", t0 - 300_000L, 22.5448, 88.3426, 15.0, phoneSig),
            AiLocationSignalExtractors.RealAnchorRecord("p2", t0 + 300_000L, 22.5449, 88.3427, 15.0, phoneSig)
        )
        val sameCam = AiLocationSignalExtractors.estimateFromTemporalAnchors(t0, stationary, targetCameraSignature = phoneSig)
        val diffCam = AiLocationSignalExtractors.estimateFromTemporalAnchors(t0, stationary, targetCameraSignature = dslrSig)
        assertNotNull(sameCam)
        assertNotNull(diffCam)
        assertTrue(sameCam!!.confidence > diffCam!!.confidence)
        assertTrue(sameCam.accuracyMeters < diffCam.accuracyMeters)

        // 2. Route interpolation >2 km apart: blocked when target is a different camera
        val route = listOf(
            AiLocationSignalExtractors.RealAnchorRecord("r1", t0 - 600_000L, 22.5448, 88.3426, 15.0, phoneSig),
            AiLocationSignalExtractors.RealAnchorRecord("r2", t0 + 600_000L, 22.5900, 88.3600, 15.0, phoneSig)
        )
        assertNotNull(AiLocationSignalExtractors.estimateFromTemporalAnchors(t0, route, targetCameraSignature = phoneSig))
        assertNull("Different camera should not interpolate across >2 km route", AiLocationSignalExtractors.estimateFromTemporalAnchors(t0, route, targetCameraSignature = dslrSig))

        // 3. One-sided extrapolation at 25 min: allowed for same camera, blocked (>15 min) for different camera
        val oneSided = listOf(
            AiLocationSignalExtractors.RealAnchorRecord("o1", t0 - 1_500_000L, 22.5448, 88.3426, 15.0, phoneSig)
        )
        assertNotNull(AiLocationSignalExtractors.estimateFromTemporalAnchors(t0, oneSided, targetCameraSignature = phoneSig))
        assertNull("Different camera should block >15 min one-sided extrapolation", AiLocationSignalExtractors.estimateFromTemporalAnchors(t0, oneSided, targetCameraSignature = dslrSig))
    }

    @Test
    fun offlineZeroShotGeolocatorMatchesDistinctLandmarkAndRejectsGenericPhoto() {
        val vVictoria = SemanticVectorMath.quantizeInt8(SemanticVectorMath.l2Normalize(floatArrayOf(1f, 0f, 0f, 0f)))
        val vEiffel = SemanticVectorMath.quantizeInt8(SemanticVectorMath.l2Normalize(floatArrayOf(0f, 1f, 0f, 0f)))
        val vBridge = SemanticVectorMath.quantizeInt8(SemanticVectorMath.l2Normalize(floatArrayOf(0f, 0f, 1f, 0f)))

        val prototypes = listOf(
            OfflineZeroShotGeolocator.EncodedGeoPrototype(OfflineGeoNamesIndex.findByName("Victoria Memorial")!!, vVictoria),
            OfflineZeroShotGeolocator.EncodedGeoPrototype(OfflineGeoNamesIndex.findByName("Eiffel Tower")!!, vEiffel),
            OfflineZeroShotGeolocator.EncodedGeoPrototype(OfflineGeoNamesIndex.findByName("Golden Gate Bridge")!!, vBridge)
        )

        val clearLandmark = SemanticVectorMath.quantizeInt8(SemanticVectorMath.l2Normalize(floatArrayOf(0.95f, 0.22f, 0.22f, 0f)))
        val matched = OfflineZeroShotGeolocator.matchZeroShotPrototypes(clearLandmark, prototypes)
        assertNotNull(matched)
        assertEquals(LocationEvidenceSource.ZERO_SHOT_VISUAL, matched!!.source)
        assertTrue(matched.placeName!!.contains("Victoria Memorial"))

        // Generic/ambiguous photo with equal similarity across landmarks must abstain
        val genericPhoto = SemanticVectorMath.quantizeInt8(SemanticVectorMath.l2Normalize(floatArrayOf(0.57f, 0.57f, 0.57f, 0f)))
        assertNull("Generic photo should fail zero-shot margin/softmax gate", OfflineZeroShotGeolocator.matchZeroShotPrototypes(genericPhoto, prototypes))
    }

    @Test
    fun miniMapZoomScalesMonotonicallyWithCep95Radius() {
        val tightZoom = computeZoomForRadiusMeters(50.0)
        val cityZoom = computeZoomForRadiusMeters(5_000.0)
        assertTrue("Tight CEP95 should zoom closer than city-level CEP95", tightZoom > cityZoom)
    }

    @Test
    fun buildingEntryExitDwellBracketsLongIndoorStay() {
        val t0 = 1_760_000_000_000L
        // Entry at t0 - 2.5h and exit at t0 + 2.5h (5-hour indoor museum/cafe stay within ~100 m, exceeding normal 2h maxGapMs)
        val anchors = listOf(
            AiLocationSignalExtractors.RealAnchorRecord("entry", t0 - 9_000_000L, 22.5448, 88.3426, 20.0),
            AiLocationSignalExtractors.RealAnchorRecord("exit", t0 + 9_000_000L, 22.5455, 88.3432, 20.0)
        )
        val signal = AiLocationSignalExtractors.estimateFromTemporalAnchors(
            targetTimestampMs = t0,
            sortedAnchors = anchors
        )
        assertNotNull("4-hour building entry-exit stay within 250 m should be bracketed", signal)
        assertEquals(LocationEvidenceSource.TEMPORAL_ANCHOR, signal!!.source)
        assertTrue(signal.clues.any { it.contains("Building dwell", ignoreCase = true) })
        assertTrue("Building dwell accuracy should stay within building footprint", signal.accuracyMeters <= 250.0)
    }

    @Test
    fun userConfirmedAnchorPromotesIntoVerifiedVprPool() {
        val t0 = 1_760_000_000_000L
        val confirmedItem = fakeMedia(uri = "content://media/confirmed/1", dateTakenMillis = t0)
        val unconfirmedItem = fakeMedia(uri = "content://media/unconfirmed/2", dateTakenMillis = t0 + 60_000L)

        val cache = mapOf(
            unconfirmedItem.uri to PhotoMapLocationCache.CachedLocation(
                point = GeoPoint(22.5500, 88.3500),
                source = "estimated_vlm",
                accuracyMeters = 100.0
            )
        )
        val confirmedRecords = listOf(
            UserConfirmedAnchorStore.ConfirmedAnchorRecord(
                mediaUri = confirmedItem.uri,
                latitude = 22.5448,
                longitude = 88.3426,
                accuracyMeters = 35.0,
                placeName = "Flurys, Park Street",
                sourceKey = "vlm",
                confirmedAtMillis = t0
            )
        )

        val anchors = AiLocationSignalExtractors.buildRealAnchors(
            mediaItems = listOf(confirmedItem, unconfirmedItem),
            cachedLocations = cache,
            confirmedAnchors = confirmedRecords
        )
        assertEquals(1, anchors.size)
        assertEquals(confirmedItem.uri, anchors.first().mediaUri)
        assertEquals(22.5448, anchors.first().latitude, 0.0001)
        assertEquals(88.3426, anchors.first().longitude, 0.0001)
    }

    @Test
    fun sameSpotVisualMatcherFindsUnlocatedMatchesIncludingScreenshots() {
        val seedVec = SemanticVectorMath.quantizeInt8(SemanticVectorMath.l2Normalize(floatArrayOf(1f, 0f, 0f, 0f)))
        val matchVec = SemanticVectorMath.quantizeInt8(SemanticVectorMath.l2Normalize(floatArrayOf(0.96f, 0.28f, 0f, 0f)))
        val unrelatedVec = SemanticVectorMath.quantizeInt8(SemanticVectorMath.l2Normalize(floatArrayOf(0f, 1f, 0f, 0f)))

        val matchingPhoto = fakeMedia(uri = "content://media/match/1", name = "IMG_MATCH.jpg")
        val unrelatedPhoto = fakeMedia(uri = "content://media/other/2", name = "IMG_OTHER.jpg")
        val screenshot = fakeMedia(
            uri = "content://media/screen/3",
            name = "Screenshot_20261010.png",
            relativePath = "Pictures/Screenshots/"
        )

        val vectors = mapOf(
            "content://media/seed/0" to seedVec,
            matchingPhoto.uri to matchVec,
            unrelatedPhoto.uri to unrelatedVec,
            screenshot.uri to matchVec
        )

        val matches = AiLocationSignalExtractors.findVisuallyMatchingUnlocatedPhotos(
            seedUri = "content://media/seed/0",
            allVectors = vectors,
            unlocatedItems = listOf(matchingPhoto, unrelatedPhoto, screenshot),
            minSimilarity = 0.82f
        )
        assertEquals(2, matches.size)
        assertEquals(setOf(matchingPhoto.uri, screenshot.uri), matches.map { it.first.uri }.toSet())
        assertTrue(matches.all { it.second >= 0.82f })
    }

    @Test
    fun rejectedLocationGuardSuppressesWrongPlaceRadius() {
        val rejections = listOf(
            UserConfirmedAnchorStore.RejectedLocationRecord(
                mediaUri = "content://media/target/1",
                latitude = 22.5448,
                longitude = 88.3426,
                suppressRadiusMeters = 1_500.0,
                rejectedAtMillis = 1_760_000_000_000L
            )
        )

        // ~450 m away: must be suppressed
        assertTrue(UserConfirmedAnchorStore.isLocationRejected(22.5480, 88.3450, rejections))
        // ~6 km away: must be allowed
        assertFalse(UserConfirmedAnchorStore.isLocationRejected(22.6000, 88.3500, rejections))
    }

    @Test
    fun clearingAiEstimatesClearsRealCachesAndDisablesAutoBackgroundReEstimation() = runBlocking {
        val context: Context = ApplicationProvider.getApplicationContext()
        PhotoMapLocationCache.resetInstanceForRestore()
        PlaceLocationResolver.clearInMemoryCache()
        AiLocationSettingsStore.setAutoBackgroundEstimationEnabled(context, true)

        val cache = PhotoMapLocationCache.getInstance(context)
        cache.clearAll()
        val anchorStore = UserConfirmedAnchorStore.getInstance(context)
        anchorStore.clearAllConfirmed()

        val t0 = 1_760_000_000_000L
        val exifPhoto = fakeMedia(uri = "content://media/clear/exif", dateTakenMillis = t0)
        val unconfirmedPhoto = fakeMedia(uri = "content://media/clear/unconfirmed", dateTakenMillis = t0 + 60_000L)
        val confirmedPhoto = fakeMedia(uri = "content://media/clear/confirmed", dateTakenMillis = t0 + 120_000L)

        cache.saveBatch(
            listOf(
                exifPhoto.uri to PhotoMapLocationCache.CachedLocation(
                    point = GeoPoint(22.5448, 88.3426),
                    source = PhotoMapLocationCache.SOURCE_EXIF
                ),
                unconfirmedPhoto.uri to PhotoMapLocationCache.CachedLocation(
                    point = GeoPoint(22.5449, 88.3427),
                    source = "estimated_ai_temporal",
                    accuracyMeters = 35.0
                ),
                confirmedPhoto.uri to PhotoMapLocationCache.CachedLocation(
                    point = GeoPoint(22.5450, 88.3428),
                    source = "user_confirmed_ai_temporal",
                    accuracyMeters = 25.0
                )
            )
        )
        anchorStore.recordConfirmations(
            listOf(
                UserConfirmedAnchorStore.ConfirmedAnchorRecord(
                    mediaUri = confirmedPhoto.uri,
                    latitude = 22.5450,
                    longitude = 88.3428,
                    accuracyMeters = 25.0,
                    placeName = "Victoria Memorial",
                    sourceKey = "temporal",
                    confirmedAtMillis = t0
                )
            )
        )
        PlaceLocationResolver.bindCachedUriToPlace(unconfirmedPhoto.uri, "Kolkata")
        PlaceLocationResolver.bindCachedUriToPlace(confirmedPhoto.uri, "Kolkata")

        // 1. Clear unconfirmed AI estimates: unconfirmed row becomes unlocated, EXIF & confirmed remain,
        //    PlaceLocationResolver evicts unconfirmed URI, and auto-background estimation is disabled.
        val unconfirmedCleared = AiLocationEstimationManager.clearUnconfirmedEstimates(context)
        assertEquals(1, unconfirmedCleared)
        assertFalse(AiLocationSettingsStore.isAutoBackgroundEstimationEnabled(context))
        assertNull(cache.get(unconfirmedPhoto.uri))
        val afterUnconfirmed = cache.loadAll()
        assertTrue(afterUnconfirmed.containsKey(unconfirmedPhoto.uri))
        assertNull(afterUnconfirmed[unconfirmedPhoto.uri]?.point)
        assertNotNull(afterUnconfirmed[exifPhoto.uri]?.point)
        assertNotNull(afterUnconfirmed[confirmedPhoto.uri]?.point)
        assertNull(PlaceLocationResolver.getCachedPlace(unconfirmedPhoto.uri))
        assertEquals("Kolkata", PlaceLocationResolver.getCachedPlace(confirmedPhoto.uri))

        // Background Stage 2 must NOT re-estimate cleared photos automatically.
        val autoRerun = AiLocationEstimationManager.runBackgroundOfflineEstimationStage(
            context = context,
            mediaItems = listOf(exifPhoto, unconfirmedPhoto, confirmedPhoto),
            locationCache = cache
        )
        assertTrue(autoRerun.isEmpty())
        assertNull(cache.get(unconfirmedPhoto.uri))

        // 2. Clear ALL AI estimates: removes user_confirmed_ai_* + UserConfirmedAnchorStore + PlaceLocationResolver,
        //    while preserving real EXIF GPS.
        val allCleared = AiLocationEstimationManager.clearAllEstimates(context)
        assertEquals(1, allCleared)
        assertNull(cache.get(confirmedPhoto.uri))
        assertNotNull(cache.get(exifPhoto.uri))
        assertTrue(anchorStore.loadAllConfirmed().isEmpty())
        assertNull(PlaceLocationResolver.getCachedPlace(confirmedPhoto.uri))
        assertFalse(AiLocationSettingsStore.isAutoBackgroundEstimationEnabled(context))
    }

    @Test
    fun timelineSignalExcludesScreenshotsAndCalibratesTimestampProvenance() {
        val t0 = 1_760_000_000_000L
        val screenshot = fakeMedia(
            uri = "content://media/timeline/screenshot",
            name = "Screenshot_20251010-120000.png",
            relativePath = "Pictures/Screenshots/",
            dateTakenMillis = t0
        )
        val whatsapp = fakeMedia(
            uri = "content://media/timeline/whatsapp",
            name = "IMG-20251010-WA0001.jpg",
            relativePath = "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/",
            dateTakenMillis = t0
        )
        val cameraWithExif = fakeMedia(
            uri = "content://media/timeline/camera_exif",
            name = "PXL_20251010_120000.jpg",
            relativePath = "DCIM/Camera/",
            dateTakenMillis = t0
        )
        val cameraFileTimeOnly = fakeMedia(
            uri = "content://media/timeline/camera_mtime",
            name = "DSC_0042.jpg",
            relativePath = "DCIM/Camera/",
            dateTakenMillis = 0L
        ).copy(dateModifiedSeconds = t0 / 1000L)

        // Screenshots and messaging forwards must NEVER receive a Timeline timestamp signal
        assertNull(
            TrajectoryLocationEstimator.classifyCaptureTimestampProvenance(
                item = screenshot,
                cameraSignature = "google|pixel 9",
                allowFileTimeFallback = true
            )
        )
        assertNull(
            TrajectoryLocationEstimator.classifyCaptureTimestampProvenance(
                item = whatsapp,
                cameraSignature = null,
                allowFileTimeFallback = true
            )
        )

        // Camera photo with verified EXIF signature gets VERIFIED_CAMERA_EXIF
        val verified = TrajectoryLocationEstimator.classifyCaptureTimestampProvenance(
            item = cameraWithExif,
            cameraSignature = "google|pixel 9",
            allowFileTimeFallback = false
        )
        assertNotNull(verified)
        assertEquals(CaptureTimestampProvenance.VERIFIED_CAMERA_EXIF, verified!!.second)

        // Camera photo without EXIF signature gets CAMERA_CAPTURE_NO_EXIF_SIG
        val noSig = TrajectoryLocationEstimator.classifyCaptureTimestampProvenance(
            item = cameraWithExif,
            cameraSignature = null,
            allowFileTimeFallback = false
        )
        assertNotNull(noSig)
        assertEquals(CaptureTimestampProvenance.CAMERA_CAPTURE_NO_EXIF_SIG, noSig!!.second)

        // Camera photo with file-time fallback gets CAMERA_FILE_TIME_FALLBACK (weak confidence & 3x uncertainty)
        val fileTime = TrajectoryLocationEstimator.classifyCaptureTimestampProvenance(
            item = cameraFileTimeOnly,
            cameraSignature = null,
            allowFileTimeFallback = true
        )
        assertNotNull(fileTime)
        assertEquals(CaptureTimestampProvenance.CAMERA_FILE_TIME_FALLBACK, fileTime!!.second)

        val est = EstimatedPhotoLocation(
            id = cameraFileTimeOnly.uri,
            latitude = 22.5448,
            longitude = 88.3426,
            accuracyMeters = 30.0,
            nearestGapSeconds = 10.0,
            confidence = "high",
            source = "visit_lock",
            verificationGrade = VerificationGrade.A_PLUS,
            placeName = "Victoria Memorial"
        )
        val verifiedCandidate = est.toLocationSignalCandidate(CaptureTimestampProvenance.VERIFIED_CAMERA_EXIF)
        val weakCandidate = est.toLocationSignalCandidate(CaptureTimestampProvenance.CAMERA_FILE_TIME_FALLBACK)
        assertEquals(LocationEvidenceSource.TIMELINE_JOURNEY, verifiedCandidate.source)
        assertEquals(LocationEvidenceSource.TIMELINE_JOURNEY, weakCandidate.source)
        // Verified EXIF camera capture has no artificial confidence cap; file-time fallback naturally widens covariance 3x
        assertTrue(verifiedCandidate.confidence >= 0.90f)
        assertTrue(weakCandidate.confidence < verifiedCandidate.confidence)
        assertTrue(weakCandidate.accuracyMeters >= verifiedCandidate.accuracyMeters * 2.5)
    }

    @Test
    fun timelineJourneyFusionGradesNaturallyWithoutArtificialCapsAndResolvesInMemory() {
        val t0 = 1_760_000_000_000L
        val cameraPhoto = fakeMedia(
            uri = "content://media/timeline/inmem_1",
            name = "PXL_20251010_120000.jpg",
            relativePath = "DCIM/Camera/",
            dateTakenMillis = t0 + 60_000L
        )
        val screenshot = fakeMedia(
            uri = "content://media/timeline/inmem_screen",
            name = "Screenshot_20251010.png",
            relativePath = "Pictures/Screenshots/",
            dateTakenMillis = t0 + 60_000L
        )
        val visits = listOf(
            ReconstructedTimelineVisit(
                startTimestampMs = t0,
                endTimestampMs = t0 + 1_800_000L,
                latitude = 22.5448,
                longitude = 88.3426,
                accuracyMeters = 22.0,
                placeName = "Victoria Memorial"
            )
        )

        // 1. O(log N) native in-memory resolution matches camera photo & excludes screenshot
        val resolved = TrajectoryLocationEstimator.resolveTimelineSignalsInMemory(
            targetMedia = listOf(cameraPhoto, screenshot),
            visits = visits,
            segments = emptyList(),
            cameraSignatures = mapOf(cameraPhoto.uri to "google|pixel 9")
        )
        assertEquals(1, resolved.size)
        val timelineCandidate = resolved[cameraPhoto.uri]
        assertNotNull(timelineCandidate)
        assertNull(resolved[screenshot.uri])

        // 2. High-precision verified-EXIF Timeline lock naturally achieves Grade A (no artificial Grade B cap)
        val loneFused = AiLocationFusionEngine.fuse(
            mediaUri = cameraPhoto.uri,
            rawSignals = listOf(timelineCandidate!!),
            minConfidence = 0.35f,
            enablePhysicsVerification = false,
            strictPrecisionMode = true
        )
        assertNotNull(loneFused)
        assertEquals(VerificationGrade.A, loneFused!!.verificationGrade)
        assertEquals(LocationEvidenceSource.TIMELINE_JOURNEY, loneFused.primarySource)

        // 3. Corroborated with Visual Similarity (VPR) promotes cleanly to Grade A+ Verified
        val visualCandidate = LocationSignalCandidate(
            latitude = 22.54485,
            longitude = 88.34265,
            accuracyMeters = 35.0,
            confidence = 0.88f,
            source = LocationEvidenceSource.VISUAL_SIMILARITY,
            placeName = "Victoria Memorial",
            reasoning = "Matched 2 geotagged photos of Victoria Memorial"
        )
        val corroborated = AiLocationFusionEngine.fuse(
            mediaUri = cameraPhoto.uri,
            rawSignals = listOf(timelineCandidate, visualCandidate),
            minConfidence = 0.35f,
            enablePhysicsVerification = false,
            strictPrecisionMode = true
        )
        assertNotNull(corroborated)
        assertEquals(VerificationGrade.A_PLUS, corroborated!!.verificationGrade)
        assertTrue(corroborated.distinctSources.contains(LocationEvidenceSource.TIMELINE_JOURNEY))
        assertTrue(corroborated.distinctSources.contains(LocationEvidenceSource.VISUAL_SIMILARITY))
    }

    @Test
    fun timelineJourneyQueryEngineAnswersDateSearchTopPlacesAndTrips() {
        val utc = java.util.TimeZone.getTimeZone("UTC")
        // 2025-07-14T09:00:00Z to 11:30:00Z
        val day1Start = 1_752_483_600_000L
        val visits = listOf(
            ReconstructedTimelineVisit(
                startTimestampMs = day1Start,
                endTimestampMs = day1Start + 9_000_000L,
                latitude = 35.6812,
                longitude = 139.7671,
                placeName = "Tokyo Station",
                semanticType = "TRANSIT_STATION"
            ),
            ReconstructedTimelineVisit(
                startTimestampMs = day1Start + 14_400_000L,
                endTimestampMs = day1Start + 21_600_000L,
                latitude = 35.7148,
                longitude = 139.7967,
                placeName = "Senso-ji Temple"
            ),
            ReconstructedTimelineVisit(
                startTimestampMs = day1Start + 86_400_000L,
                endTimestampMs = day1Start + 93_600_000L,
                latitude = 35.6812,
                longitude = 139.7671,
                placeName = "Tokyo Station"
            )
        )
        val segments = listOf(
            ReconstructedTrajectorySegment(
                startTimestampMs = day1Start + 9_000_000L,
                endTimestampMs = day1Start + 14_400_000L,
                pointCount = 12,
                points = emptyList(),
                distanceMeters = 5_200.0,
                activityMode = "IN_TRAIN",
                avgSpeedMps = 12.0
            ),
            ReconstructedTrajectorySegment(
                startTimestampMs = day1Start - 28_800_000L,
                endTimestampMs = day1Start - 3_600_000L,
                pointCount = 24,
                points = emptyList(),
                distanceMeters = 5_100_000.0,
                activityMode = "FLYING",
                avgSpeedMps = 210.0
            )
        )

        val dateRes = TimelineJourneyQueryEngine.queryFromData(
            visits = visits,
            segments = segments,
            date = "2025-07-14",
            timeZone = utc
        )
        assertTrue(dateRes.hasTimelineData)
        assertTrue(dateRes.summaryMarkdown.contains("Tokyo Station"))
        assertTrue(dateRes.summaryMarkdown.contains("Senso-ji Temple"))

        val searchRes = TimelineJourneyQueryEngine.queryFromData(
            visits = visits,
            segments = segments,
            query = "Senso-ji",
            timeZone = utc
        )
        assertEquals(1, searchRes.matchedCount)
        assertTrue(searchRes.summaryMarkdown.contains("Senso-ji Temple"))

        val topRes = TimelineJourneyQueryEngine.queryFromData(
            visits = visits,
            segments = segments,
            mode = "top_places",
            timeZone = utc
        )
        assertTrue(topRes.summaryMarkdown.contains("1. **Tokyo Station** — 2 visits"))

        val tripsRes = TimelineJourneyQueryEngine.queryFromData(
            visits = visits,
            segments = segments,
            mode = "trips",
            query = "flight",
            timeZone = utc
        )
        assertEquals(1, tripsRes.matchedCount)
        assertTrue(tripsRes.summaryMarkdown.contains("Flight"))
        assertTrue(tripsRes.summaryMarkdown.contains("5100 km"))
    }

    @Test
    fun timelineVaultJournalSyncWritesDailyMarkdownAndPopulatesGraph() = runBlocking {
        val context: Context = ApplicationProvider.getApplicationContext()
        val tempVault = java.io.File(context.cacheDir, "test_timeline_vault_${System.nanoTime()}").apply { mkdirs() }
        val utc = java.util.TimeZone.getTimeZone("UTC")
        // 2025-07-14T09:00:00Z
        val day1Start = 1_752_483_600_000L
        val visits = listOf(
            ReconstructedTimelineVisit(
                startTimestampMs = day1Start,
                endTimestampMs = day1Start + 7_200_000L,
                latitude = 35.6812,
                longitude = 139.7671,
                placeName = "Tokyo Station"
            ),
            ReconstructedTimelineVisit(
                startTimestampMs = day1Start + 10_800_000L,
                endTimestampMs = day1Start + 18_000_000L,
                latitude = 35.7148,
                longitude = 139.7967,
                placeName = "Senso-ji Temple"
            )
        )
        val segments = listOf(
            ReconstructedTrajectorySegment(
                startTimestampMs = day1Start + 7_200_000L,
                endTimestampMs = day1Start + 10_800_000L,
                pointCount = 10,
                points = emptyList(),
                distanceMeters = 5_200.0,
                activityMode = "IN_TRAIN",
                avgSpeedMps = 12.0
            )
        )

        try {
            val firstSync = TimelineVaultJournalSync.syncJourneyToVault(
                context = context,
                visits = visits,
                segments = segments,
                vaultRootOverride = tempVault,
                reverseGeocodeStops = false,
                timeZone = utc
            )
            assertEquals(1, firstSync.totalDays)
            assertEquals(1, firstSync.writtenFiles)
            assertEquals(0, firstSync.skippedUnchanged)

            val journalFile = java.io.File(tempVault, "${TimelineVaultJournalSync.JOURNAL_SUBFOLDER}/2025-07-14.md")
            assertTrue(journalFile.exists())
            val md = journalFile.readText()
            assertTrue(md.contains("[[Tokyo Station]]"))
            assertTrue(md.contains("[[Senso-ji Temple]]"))
            assertTrue(md.contains("Transit"))
            // Clean readable journal: zero raw coordinates, zero MGRS, zero Photos Captured section
            assertFalse(md.contains("35.6812"))
            assertFalse(md.contains("MGRS"))
            assertFalse(md.contains("Photos Captured"))

            // Idempotent second sync skips unchanged day with zero rewrites
            val secondSync = TimelineVaultJournalSync.syncJourneyToVault(
                context = context,
                visits = visits,
                segments = segments,
                vaultRootOverride = tempVault,
                reverseGeocodeStops = false,
                timeZone = utc
            )
            assertEquals(0, secondSync.writtenFiles)
            assertEquals(1, secondSync.skippedUnchanged)

            // Custom note in journal/timeline/ must always be preserved across prune & clear
            val customNote = java.io.File(tempVault, "${TimelineVaultJournalSync.JOURNAL_SUBFOLDER}/my-trip-memories.md")
            customNote.writeText("# Personal Trip Note\nKept safe on Timeline delete.")

            // New upload on a different day: additive by default (pruneMissingDays = false)
            val day2Start = day1Start + 86_400_000L
            val day2Visits = listOf(
                ReconstructedTimelineVisit(
                    startTimestampMs = day2Start,
                    endTimestampMs = day2Start + 3_600_000L,
                    latitude = 35.6595,
                    longitude = 139.7004,
                    placeName = "Shibuya Crossing"
                )
            )
            val additiveSync = TimelineVaultJournalSync.syncJourneyToVault(
                context = context,
                visits = day2Visits,
                segments = emptyList(),
                vaultRootOverride = tempVault,
                reverseGeocodeStops = false,
                pruneMissingDays = false,
                timeZone = utc
            )
            val day2File = java.io.File(tempVault, "${TimelineVaultJournalSync.JOURNAL_SUBFOLDER}/2025-07-15.md")
            assertEquals(0, additiveSync.prunedFiles)
            assertTrue(journalFile.exists())
            assertTrue(day2File.exists())

            // Replace mode (pruneMissingDays = true) prunes stale generated day while keeping custom note
            val replaceSync = TimelineVaultJournalSync.syncJourneyToVault(
                context = context,
                visits = day2Visits,
                segments = emptyList(),
                vaultRootOverride = tempVault,
                reverseGeocodeStops = false,
                pruneMissingDays = true,
                timeZone = utc
            )
            assertEquals(1, replaceSync.prunedFiles)
            assertFalse(journalFile.exists())
            assertTrue(day2File.exists())
            assertTrue(customNote.exists())

            // Deleting Timeline clears generated journals while preserving custom user notes
            val deletedCount = TimelineVaultJournalSync.clearSyncedJournals(context, vaultRootOverride = tempVault)
            assertEquals(1, deletedCount)
            assertFalse(day2File.exists())
            assertTrue(customNote.exists())

            // Settings round-trip for AI Location -> Timeline Vault controls
            val savedOpts = AiLocationEstimationOptions(
                enableTimelineSignal = true,
                autoSyncTimelineJournalsToVault = false,
                pruneStaleTimelineJournalsOnReplace = true
            )
            AiLocationSettingsStore.save(context, savedOpts)
            val loadedOpts = AiLocationSettingsStore.load(context)
            assertFalse(loadedOpts.autoSyncTimelineJournalsToVault)
            assertTrue(loadedOpts.pruneStaleTimelineJournalsOnReplace)
        } finally {
            TimelineVaultJournalSync.clearSyncedJournals(context, vaultRootOverride = tempVault)
            tempVault.deleteRecursively()
        }
    }
}
