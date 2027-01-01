package com.amresalehin.emre.gallery.map

import android.content.Context
import com.amresalehin.emre.ai.embeddings.QuantizedVector
import com.amresalehin.emre.ai.embeddings.SemanticEmbeddingStore
import com.amresalehin.emre.ai.embeddings.SemanticSearchConstants
import com.amresalehin.emre.core.catalog.MediaCatalogCache
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.core.ui.UiResponsivenessCoordinator
import com.amresalehin.emre.metadata.MetadataWriteMode
import com.amresalehin.emre.metadata.UnifiedMetadataStore
import com.amresalehin.emre.search.PlaceLocationResolver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.osmdroid.util.GeoPoint
import kotlin.coroutines.coroutineContext

/**
 * Process-scoped orchestrator for single-photo, library-wide, and background precision AI Location Estimation.
 *
 * Fuses six independent signals with physical & geodesic verification:
 * 1. Multipath-filtered, camera-aware velocity-constrained temporal EXIF anchors
 * 2. Visual Place Recognition (VPR) via CLIP/SigLIP2 embeddings with Lowe's Ratio Test & kinematic reranking
 * 3. Offline Zero-Shot Visual Geolocation via on-device CLIP/SigLIP2 text-image landmark prototypes
 * 4. Offline GeoNames gazetteer + OCR / AI tags / folder name place clues with regional bounded geocoding
 * 5. Social co-occurrence via [com.amresalehin.emre.people.data.FaceClusterStore]
 * 6. Forensic 2-stage multi-hypothesis VLM reasoning via [AiVlmGeolocator] verified against NOAA solar & travel-cone physics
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

    private fun loadCameraSignatures(context: Context): Map<String, String> {
        return runCatching {
            val allMeta = UnifiedMetadataStore.getInstance(context).loadAll()
            val map = HashMap<String, String>(allMeta.size)
            for ((uri, meta) in allMeta) {
                AiLocationSignalExtractors.normalizeCameraSignature(meta.make, meta.model)?.let { sig ->
                    map[uri] = sig
                }
            }
            map
        }.getOrDefault(emptyMap())
    }

    /**
     * Background Stage 2 indexing pass invoked by [PhotoMapBackgroundIndexer] after EXIF GPS scanning.
     *
     * Runs 100% offline with [AiLocationEstimationOptions.strictPrecisionMode] enabled (zero VLM/network calls),
     * yields to UI responsiveness, and silently persists only Grade A / A+ verified coordinates to
     * [PhotoMapLocationCache].
     */
    suspend fun runBackgroundOfflineEstimationStage(
        context: Context,
        mediaItems: List<MediaItem>,
        locationCache: PhotoMapLocationCache
    ): Map<String, GeoPoint> {
        if (mediaItems.isEmpty()) return emptyMap()
        val appCtx = context.applicationContext
        val cachedLocations = locationCache.loadAll()
        val unlocated = mediaItems.filter { item ->
            val pt = cachedLocations[item.uri]?.point
            pt == null || (pt.latitude == 0.0 && pt.longitude == 0.0)
        }
        if (unlocated.isEmpty()) return emptyMap()

        val cameraSigs = loadCameraSignatures(appCtx)
        val customPlaces = CustomPlaceStore.getInstance(appCtx).getPlaces()
        val realAnchors = AiLocationSignalExtractors.buildRealAnchors(
            mediaItems = mediaItems,
            cachedLocations = cachedLocations,
            filterMultipathSpikes = true,
            cameraSignatureByUri = cameraSigs
        )
        val realGeoByUri = realAnchors.associateBy { it.mediaUri }
        val vectors = runCatching {
            SemanticEmbeddingStore.getInstance(appCtx)
                .getAllQuantizedVectors(SemanticSearchConstants.MODEL_ID)
        }.getOrDefault(emptyMap())

        val offlineStrictOptions = AiLocationEstimationOptions(
            skipScreenshotsAndDownloads = true,
            enableTemporalAnchors = true,
            enableCameraAwarePairing = true,
            enableVisualVpr = true,
            enableOfflineZeroShot = true,
            enableOcrClues = true,
            enableSocialCooccurrence = true,
            enableVlmReasoning = false,
            enablePhysicsVerification = true,
            strictPrecisionMode = true,
            minConfidenceToKeep = 0.72f
        )

        val newlySaved = HashMap<String, GeoPoint>()
        val pendingBatch = ArrayList<Pair<String, PhotoMapLocationCache.CachedLocation>>(32)

        for ((index, item) in unlocated.withIndex()) {
            coroutineContext.ensureActive()
            if (index % 32 == 0) {
                UiResponsivenessCoordinator.awaitUiIdle()
            }
            val elig = AiLocationSignalExtractors.classifyEligibility(item)
            if (!elig.eligibleForTemporalAndSocial && !elig.eligibleForVisualAndVlm) continue

            val est = estimateItemInternal(
                context = appCtx,
                item = item,
                options = offlineStrictOptions,
                realAnchors = realAnchors,
                realGeoByUri = realGeoByUri,
                cameraSignatures = cameraSigs,
                customPlaces = customPlaces,
                vectors = vectors,
                visionConfig = null,
                allowOnlineGeocoder = false,
                forceVisualOnSingle = false
            ) ?: continue

            val pt = GeoPoint(est.latitude, est.longitude)
            newlySaved[item.uri] = pt
            pendingBatch.add(
                item.uri to PhotoMapLocationCache.CachedLocation(
                    point = pt,
                    source = "estimated_ai_${est.primarySource.storageKey}",
                    accuracyMeters = est.cep50Meters
                )
            )
            if (pendingBatch.size >= 32) {
                locationCache.saveBatch(pendingBatch)
                pendingBatch.clear()
                yield()
            }
        }
        if (pendingBatch.isNotEmpty()) {
            locationCache.saveBatch(pendingBatch)
        }
        return newlySaved
    }

    /**
     * Estimates the location of a single [item] on demand (e.g. from the Photo Viewer).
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
        val cameraSigs = if (options.enableCameraAwarePairing) loadCameraSignatures(appCtx) else emptyMap()
        val realAnchors = AiLocationSignalExtractors.buildRealAnchors(
            mediaItems = mediaList,
            cachedLocations = cachedLocations,
            filterMultipathSpikes = options.enablePhysicsVerification,
            cameraSignatureByUri = cameraSigs
        )
        val realGeoByUri = realAnchors.associateBy { it.mediaUri }
        val vectors = if (options.enableVisualVpr || options.enableOfflineZeroShot) {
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
            cameraSignatures = cameraSigs,
            customPlaces = customPlaces,
            vectors = vectors,
            visionConfig = visionConfig,
            allowOnlineGeocoder = true,
            forceVisualOnSingle = true
        ) ?: return@withContext null

        val resolvedPlace = estimate.placeName ?: runCatching {
            customPlaces.firstOrNull { it.contains(estimate.latitude, estimate.longitude) }?.name
                ?: PlaceLocationResolver.resolvePlace(appCtx, item.uri, estimate.latitude, estimate.longitude)
                ?: OfflineGeoNamesIndex.nearestPlace(estimate.latitude, estimate.longitude)?.displayName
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
                val cameraSigs = if (opts.enableCameraAwarePairing) loadCameraSignatures(appCtx) else emptyMap()
                val realAnchors = AiLocationSignalExtractors.buildRealAnchors(
                    mediaItems = mediaItems,
                    cachedLocations = cachedLocations,
                    filterMultipathSpikes = opts.enablePhysicsVerification,
                    cameraSignatureByUri = cameraSigs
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

                val vectors: Map<String, QuantizedVector> = if (opts.enableVisualVpr || opts.enableOfflineZeroShot) {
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
                        cameraSignatures = cameraSigs,
                        customPlaces = customPlaces,
                        vectors = vectors,
                        visionConfig = visionConfig,
                        allowOnlineGeocoder = true,
                        forceVisualOnSingle = false,
                        onVlmUsed = { vlmCalls++ }
                    )
                    if (beforeSignals != null) {
                        val place = beforeSignals.placeName
                            ?: customPlaces.firstOrNull { it.contains(beforeSignals.latitude, beforeSignals.longitude) }?.name
                            ?: PlaceLocationResolver.getCachedPlaceForPoint(beforeSignals.latitude, beforeSignals.longitude)
                            ?: OfflineGeoNamesIndex.nearestPlace(beforeSignals.latitude, beforeSignals.longitude)?.displayName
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
        cameraSignatures: Map<String, String>,
        customPlaces: List<CustomMapPlace>,
        vectors: Map<String, QuantizedVector>,
        visionConfig: com.amresalehin.emre.core.preferences.AiConfig?,
        allowOnlineGeocoder: Boolean,
        forceVisualOnSingle: Boolean,
        onVlmUsed: (() -> Unit)? = null
    ): AiLocationEstimate? {
        val eligibility = AiLocationSignalExtractors.classifyEligibility(item)
        val allowTemporal = !options.skipScreenshotsAndDownloads || eligibility.eligibleForTemporalAndSocial
        val allowVisual = forceVisualOnSingle || !options.skipScreenshotsAndDownloads || eligibility.eligibleForVisualAndVlm

        val signals = ArrayList<LocationSignalCandidate>(6)
        val captureTs = TrajectoryLocationEstimator.resolveCaptureTimestampMs(
            item = item,
            allowFileTimeFallback = options.allowFileTimeFallback
        )
        val regionalPrior = if (allowTemporal) {
            AiLocationSignalExtractors.findCoarseRegionalPrior(captureTs, realAnchors)
        } else {
            null
        }
        val targetCamSig = if (options.enableCameraAwarePairing) cameraSignatures[item.uri] else null

        // Signal 1: Camera-aware, velocity-constrained Temporal Anchors
        if (options.enableTemporalAnchors && allowTemporal && captureTs != null) {
            AiLocationSignalExtractors.estimateFromTemporalAnchors(
                targetTimestampMs = captureTs,
                sortedAnchors = realAnchors,
                customPlaces = customPlaces,
                maxGapMinutes = options.maxTemporalGapMinutes,
                targetCameraSignature = targetCamSig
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

        // Signal 3: Offline Zero-Shot Visual Geolocation (on-device CLIP/SigLIP2 landmark prototypes)
        if (options.enableOfflineZeroShot && allowVisual && vectors.isNotEmpty()) {
            OfflineZeroShotGeolocator.estimateOffline(
                context = context,
                queryVector = vectors[item.uri],
                targetTimestampMs = if (allowTemporal) captureTs else null,
                sortedAnchors = if (allowTemporal && options.enablePhysicsVerification) realAnchors else emptyList()
            )?.let { signals.add(it) }
        }

        // Signal 4: Offline GeoNames + OCR / AI-description / Folder place clues
        if (options.enableOcrClues && allowVisual) {
            AiLocationSignalExtractors.estimateFromTextAndMetadataClues(
                context = context,
                item = item,
                customPlaces = customPlaces,
                allowOnlineGeocoder = allowOnlineGeocoder,
                priorLat = regionalPrior?.first,
                priorLon = regionalPrior?.second
            )?.let { signals.add(it) }
        }

        // Signal 5: People / Social co-occurrence prior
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
                        ?: OfflineGeoNamesIndex.nearestPlace(it.latitude, it.longitude)?.displayName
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
