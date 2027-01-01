package com.amresalehin.emre.gallery.map

import android.content.Context
import com.amresalehin.emre.ai.embeddings.QuantizedVector
import com.amresalehin.emre.ai.embeddings.SemanticEmbeddingStore
import com.amresalehin.emre.ai.embeddings.SemanticSearchConstants
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.core.catalog.MediaCatalogCache
import com.amresalehin.emre.metadata.MetadataWriteMode
import com.amresalehin.emre.search.PlaceLocationResolver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.osmdroid.util.GeoPoint

/**
 * Process-scoped orchestrator for single-photo and library-wide precision AI Location Estimation.
 *
 * Fuses five independent signals with physical & geodesic verification:
 * 1. Multipath-filtered velocity-aware temporal EXIF anchors (anti-midpoint flight protection & custom place geofences)
 * 2. Visual Place Recognition (VPR) via CLIP/SigLIP2 embeddings with Lowe's Ratio Test & kinematic reranking
 * 3. OCR text / AI tags / folder name place clues with regional bounded geocoding
 * 4. Social co-occurrence via [com.amresalehin.emre.people.data.FaceClusterStore]
 * 5. Forensic 2-stage multi-hypothesis VLM reasoning via [AiVlmGeolocator] verified against NOAA solar & travel-cone physics
 */
object AiLocationEstimationManager {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _batchState = MutableStateFlow(AiLocationBatchState())
    val batchState: StateFlow<AiLocationBatchState> = _batchState.asStateFlow()

    private var batchJob: Job? = null
    private var applyJob: Job? = null

    fun updateOptions(transform: (AiLocationEstimationOptions) -> AiLocationEstimationOptions) {
        _batchState.update { it.copy(options = transform(it.options)) }
    }

    fun cancelBatch() {
        batchJob?.cancel()
        batchJob = null
        _batchState.update {
            it.copy(
                isRunning = false,
                statusMessage = if (it.estimates.isNotEmpty()) {
                    "Stopped · ${it.estimates.size} locations estimated"
                } else {
                    "Stopped"
                }
            )
        }
    }

    fun clearResults() {
        batchJob?.cancel()
        batchJob = null
        _batchState.update {
            AiLocationBatchState(options = it.options)
        }
    }

    /**
     * Estimates the location of a single [item] on demand (e.g. from the Photo Viewer).
     * Runs all fast on-device signals first, then escalates to Vision AI (VLM) if enabled
     * and configured — verifying all outputs against solar & kinematic physics.
     */
    suspend fun estimateSinglePhoto(
        context: Context,
        item: MediaItem,
        allMedia: List<MediaItem>? = null,
        options: AiLocationEstimationOptions = AiLocationEstimationOptions(
            skipScreenshotsAndDownloads = false,
            vlmOnlyWhenLowConfidence = false
        )
    ): AiLocationEstimate? = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val mediaList = allMedia?.takeIf { it.isNotEmpty() }
            ?: runCatching { MediaCatalogCache.read(appCtx).orEmpty() }.getOrDefault(emptyList())
        val cachedLocations = PhotoMapLocationCache.getInstance(appCtx).loadAll()
        val customPlaces = CustomPlaceStore.getInstance(appCtx).getPlaces()
        val realAnchors = AiLocationSignalExtractors.buildRealAnchors(
            mediaItems = mediaList,
            cachedLocations = cachedLocations,
            filterMultipathSpikes = options.enablePhysicsVerification
        )
        val realGeoByUri = realAnchors.associateBy { it.mediaUri }
        val vectors = if (options.enableVisualVpr) {
            runCatching {
                SemanticEmbeddingStore.getInstance(appCtx)
                    .getAllQuantizedVectors(SemanticSearchConstants.MODEL_ID)
            }.getOrDefault(emptyMap())
        } else {
            emptyMap()
        }
        val visionConfig = if (options.enableVlmReasoning) {
            AiVlmGeolocator.resolveVisionConfig(appCtx)
        } else {
            null
        }

        val estimate = estimateItemInternal(
            context = appCtx,
            item = item,
            options = options,
            realAnchors = realAnchors,
            realGeoByUri = realGeoByUri,
            customPlaces = customPlaces,
            vectors = vectors,
            visionConfig = visionConfig,
            forceVisualOnSingle = true
        ) ?: return@withContext null

        val resolvedPlace = estimate.placeName ?: runCatching {
            customPlaces.firstOrNull { it.contains(estimate.latitude, estimate.longitude) }?.name
                ?: PlaceLocationResolver.resolvePlace(appCtx, item.uri, estimate.latitude, estimate.longitude)
        }.getOrNull()

        estimate.copy(placeName = resolvedPlace)
    }

    /**
     * Launches a process-scoped batch AI location estimation over all unlocated items in [mediaItems].
     */
    fun startBatchEstimation(
        context: Context,
        mediaItems: List<MediaItem>
    ) {
        val appCtx = context.applicationContext
        batchJob?.cancel()
        val opts = _batchState.value.options

        batchJob = scope.launch {
            try {
                _batchState.update {
                    it.copy(
                        isRunning = true,
                        processedCount = 0,
                        totalCandidates = 0,
                        skippedNonCameraCount = 0,
                        vlmCallsUsed = 0,
                        error = null,
                        lastAppliedSummary = null,
                        statusMessage = "Scanning library anchors…"
                    )
                }

                val cachedLocations = PhotoMapLocationCache.getInstance(appCtx).loadAll()
                val customPlaces = CustomPlaceStore.getInstance(appCtx).getPlaces()
                val realAnchors = AiLocationSignalExtractors.buildRealAnchors(
                    mediaItems = mediaItems,
                    cachedLocations = cachedLocations,
                    filterMultipathSpikes = opts.enablePhysicsVerification
                )
                val realGeoByUri = realAnchors.associateBy { it.mediaUri }

                val unlocated = mediaItems.filter { item ->
                    val pt = cachedLocations[item.uri]?.point
                    pt == null || (pt.latitude == 0.0 && pt.longitude == 0.0)
                }

                if (unlocated.isEmpty()) {
                    _batchState.update {
                        it.copy(
                            isRunning = false,
                            statusMessage = "All photos already have locations"
                        )
                    }
                    return@launch
                }

                var skippedNonCamera = 0
                val candidates = ArrayList<MediaItem>(unlocated.size)
                for (item in unlocated) {
                    val elig = AiLocationSignalExtractors.classifyEligibility(item)
                    if (opts.skipScreenshotsAndDownloads && !elig.eligibleForTemporalAndSocial && !elig.eligibleForVisualAndVlm) {
                        skippedNonCamera++
                    } else {
                        candidates.add(item)
                    }
                }

                val vectors: Map<String, QuantizedVector> = if (opts.enableVisualVpr) {
                    _batchState.update { it.copy(statusMessage = "Loading visual embeddings…") }
                    runCatching {
                        SemanticEmbeddingStore.getInstance(appCtx)
                            .getAllQuantizedVectors(SemanticSearchConstants.MODEL_ID)
                    }.getOrDefault(emptyMap())
                } else {
                    emptyMap()
                }

                val visionConfig = if (opts.enableVlmReasoning) {
                    AiVlmGeolocator.resolveVisionConfig(appCtx)
                } else {
                    null
                }

                _batchState.update {
                    it.copy(
                        totalCandidates = candidates.size,
                        skippedNonCameraCount = skippedNonCamera,
                        statusMessage = if (opts.strictPrecisionMode) {
                            "Strict verification on ${candidates.size} photos…"
                        } else {
                            "Estimating ${candidates.size} photos…"
                        }
                    )
                }

                val results = ArrayList<AiLocationEstimate>()
                var vlmCalls = 0
                var processed = 0

                for (item in candidates) {
                    if (!isActive) throw CancellationException()
                    val beforeSignals = estimateItemInternal(
                        context = appCtx,
                        item = item,
                        options = opts,
                        realAnchors = realAnchors,
                        realGeoByUri = realGeoByUri,
                        customPlaces = customPlaces,
                        vectors = vectors,
                        visionConfig = visionConfig,
                        forceVisualOnSingle = false,
                        onVlmUsed = { vlmCalls++ }
                    )
                    if (beforeSignals != null) {
                        val place = beforeSignals.placeName
                            ?: customPlaces.firstOrNull { it.contains(beforeSignals.latitude, beforeSignals.longitude) }?.name
                            ?: PlaceLocationResolver.getCachedPlaceForPoint(beforeSignals.latitude, beforeSignals.longitude)
                        results.add(beforeSignals.copy(placeName = place))
                    }
                    processed++
                    if (processed % 8 == 0 || processed == candidates.size) {
                        val sortedSnapshot = results.sortedWith(
                            compareBy<AiLocationEstimate> { it.verificationGrade.ordinal }
                                .thenByDescending { it.confidenceScore }
                        )
                        _batchState.update {
                            it.copy(
                                processedCount = processed,
                                vlmCallsUsed = vlmCalls,
                                estimates = sortedSnapshot,
                                statusMessage = "Estimated ${sortedSnapshot.size} of $processed / ${candidates.size}"
                            )
                        }
                    }
                }

                val finalSorted = results.sortedWith(
                    compareBy<AiLocationEstimate> { it.verificationGrade.ordinal }
                        .thenByDescending { it.confidenceScore }
                )
                _batchState.update {
                    it.copy(
                        isRunning = false,
                        processedCount = candidates.size,
                        vlmCallsUsed = vlmCalls,
                        estimates = finalSorted,
                        statusMessage = if (finalSorted.isEmpty()) {
                            if (opts.strictPrecisionMode) {
                                "No Grade A/A+ verified locations found"
                            } else {
                                "No confident locations found"
                            }
                        } else {
                            val verifiedCount = finalSorted.count {
                                it.verificationGrade == VerificationGrade.A_PLUS || it.verificationGrade == VerificationGrade.A
                            }
                            "Estimated ${finalSorted.size} locations ($verifiedCount Grade A/A+)"
                        }
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _batchState.update {
                    it.copy(
                        isRunning = false,
                        error = e.message ?: "Location estimation failed"
                    )
                }
            }
        }
    }

    /**
     * Applies a single or batch set of [estimates] either to Emre's map cache only (instant,
     * non-destructive) or to `.xmp` sidecar / embedded EXIF via [TrajectoryLocationEstimator.applyEstimatesToMedia].
     */
    fun applyEstimates(
        context: Context,
        mediaByUri: Map<String, MediaItem>,
        estimates: List<AiLocationEstimate>,
        writeToFileMode: MetadataWriteMode? = null,
        onCompleted: ((String) -> Unit)? = null
    ) {
        if (estimates.isEmpty()) return
        val appCtx = context.applicationContext
        applyJob?.cancel()
        applyJob = scope.launch {
            _batchState.update { it.copy(isApplying = true, error = null) }
            try {
                val summaryText = if (writeToFileMode == null) {
                    val cache = PhotoMapLocationCache.getInstance(appCtx)
                    val entries = estimates.map { est ->
                        est.mediaUri to PhotoMapLocationCache.CachedLocation(
                            point = GeoPoint(est.latitude, est.longitude),
                            source = "estimated_ai_${est.primarySource.storageKey}",
                            accuracyMeters = est.cep50Meters
                        )
                    }
                    cache.saveBatch(entries)
                    "Saved ${estimates.size} AI location${if (estimates.size == 1) "" else "s"} to map"
                } else {
                    val converted = estimates.map { it.toEstimatedPhotoLocation() }
                    val applySummary = TrajectoryLocationEstimator.applyEstimatesToMedia(
                        context = appCtx,
                        mediaByUri = mediaByUri,
                        estimates = converted,
                        maxAccuracyMeters = 50_000.0,
                        writeMode = writeToFileMode,
                        batchSummary = "Apply AI estimated locations"
                    )
                    "Applied ${applySummary.appliedCount} of ${estimates.size} to metadata"
                }
                val appliedUris = estimates.map { it.mediaUri }.toSet()
                _batchState.update {
                    it.copy(
                        isApplying = false,
                        estimates = it.estimates.filterNot { e -> e.mediaUri in appliedUris },
                        lastAppliedSummary = summaryText,
                        statusMessage = summaryText
                    )
                }
                onCompleted?.invoke(summaryText)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _batchState.update {
                    it.copy(
                        isApplying = false,
                        error = e.message ?: "Failed to apply estimated locations"
                    )
                }
            }
        }
    }

    private suspend fun estimateItemInternal(
        context: Context,
        item: MediaItem,
        options: AiLocationEstimationOptions,
        realAnchors: List<AiLocationSignalExtractors.RealAnchorRecord>,
        realGeoByUri: Map<String, AiLocationSignalExtractors.RealAnchorRecord>,
        customPlaces: List<CustomMapPlace>,
        vectors: Map<String, QuantizedVector>,
        visionConfig: com.amresalehin.emre.core.preferences.AiConfig?,
        forceVisualOnSingle: Boolean,
        onVlmUsed: (() -> Unit)? = null
    ): AiLocationEstimate? {
        val eligibility = AiLocationSignalExtractors.classifyEligibility(item)
        val allowTemporal = !options.skipScreenshotsAndDownloads || eligibility.eligibleForTemporalAndSocial
        val allowVisual = forceVisualOnSingle || !options.skipScreenshotsAndDownloads || eligibility.eligibleForVisualAndVlm

        val signals = ArrayList<LocationSignalCandidate>(5)
        val captureTs = TrajectoryLocationEstimator.resolveCaptureTimestampMs(
            item = item,
            allowFileTimeFallback = options.allowFileTimeFallback
        )
        val regionalPrior = if (allowTemporal) {
            AiLocationSignalExtractors.findCoarseRegionalPrior(captureTs, realAnchors)
        } else {
            null
        }

        // Signal 1: Velocity-aware Temporal Anchors
        if (options.enableTemporalAnchors && allowTemporal && captureTs != null) {
            AiLocationSignalExtractors.estimateFromTemporalAnchors(
                targetTimestampMs = captureTs,
                sortedAnchors = realAnchors,
                customPlaces = customPlaces,
                maxGapMinutes = options.maxTemporalGapMinutes
            )?.let { signals.add(it) }
        }

        // Signal 2: Visual Place Recognition (CLIP / SigLIP2 + Lowe's Ratio Test + Kinematic Reranking)
        if (options.enableVisualVpr && allowVisual && vectors.isNotEmpty()) {
            AiLocationSignalExtractors.estimateFromVisualPlaceRecognition(
                targetUri = item.uri,
                allVectors = vectors,
                realGeoByUri = realGeoByUri,
                customPlaces = customPlaces,
                targetTimestampMs = if (allowTemporal) captureTs else null,
                sortedAnchors = if (allowTemporal && options.enablePhysicsVerification) realAnchors else emptyList()
            )?.let { signals.add(it) }
        }

        // Signal 3: OCR / AI-description / Folder place clues with regional bounded geocoding
        if (options.enableOcrClues && allowVisual) {
            AiLocationSignalExtractors.estimateFromTextAndMetadataClues(
                context = context,
                item = item,
                customPlaces = customPlaces,
                allowOnlineGeocoder = true,
                priorLat = regionalPrior?.first,
                priorLon = regionalPrior?.second
            )?.let { signals.add(it) }
        }

        // Signal 4: People / Social co-occurrence prior
        if (options.enableSocialCooccurrence && allowTemporal && captureTs != null) {
            AiLocationSignalExtractors.estimateFromSocialCooccurrence(
                context = context,
                item = item,
                targetTimestampMs = captureTs,
                realGeoByUri = realGeoByUri
            )?.let { signals.add(it) }
        }

        // Preliminary offline fusion to decide whether VLM escalation is needed
        val preliminary = AiLocationFusionEngine.fuse(
            mediaUri = item.uri,
            rawSignals = signals,
            minConfidence = 0.05f,
            targetTimestampMs = if (allowTemporal) captureTs else null,
            sortedAnchors = if (allowTemporal && options.enablePhysicsVerification) realAnchors else emptyList(),
            enablePhysicsVerification = options.enablePhysicsVerification,
            strictPrecisionMode = false
        )

        val shouldRunVlm = options.enableVlmReasoning &&
            allowVisual &&
            visionConfig != null &&
            !item.isVideo &&
            (!options.vlmOnlyWhenLowConfidence ||
                preliminary == null ||
                preliminary.confidenceScore < 0.78f ||
                (options.strictPrecisionMode && preliminary.verificationGrade != VerificationGrade.A_PLUS))

        if (shouldRunVlm) {
            val coarseHint = preliminary?.placeName?.takeIf { it.isNotBlank() }
                ?: preliminary?.let {
                    PlaceLocationResolver.getCachedPlaceForPoint(it.latitude, it.longitude)
                }
            onVlmUsed?.invoke()
            AiVlmGeolocator.estimateWithVlm(
                context = context,
                item = item,
                config = visionConfig,
                coarsePriorHint = coarseHint,
                targetTimestampMs = if (allowTemporal) captureTs else null,
                sortedAnchors = if (allowTemporal && options.enablePhysicsVerification) realAnchors else emptyList(),
                priorLat = preliminary?.latitude ?: regionalPrior?.first,
                priorLon = preliminary?.longitude ?: regionalPrior?.second
            )?.let { signals.add(it) }
        }

        return AiLocationFusionEngine.fuse(
            mediaUri = item.uri,
            rawSignals = signals,
            minConfidence = options.minConfidenceToKeep,
            targetTimestampMs = if (allowTemporal) captureTs else null,
            sortedAnchors = if (allowTemporal && options.enablePhysicsVerification) realAnchors else emptyList(),
            enablePhysicsVerification = options.enablePhysicsVerification,
            strictPrecisionMode = options.strictPrecisionMode
        )
    }
}
