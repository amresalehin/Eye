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
 * Includes the Human-in-the-Loop Ground-Truth Visual Anchor Feedback Loop (for both indoor & outdoor photos):
 * - Explicitly confirmed locations are saved as `user_confirmed_ai_*` and promoted into the verified
 *   anchor pool alongside real EXIF GPS photos.
 * - Immediately discovers visually similar unlocated photos for one-tap propagation.
 * - Rejected estimates are recorded in [UserConfirmedAnchorStore] so wrong locations are never re-suggested.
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


    /**
     * Removes only unconfirmed AI-estimated coordinates from [PhotoMapLocationCache],
     * preserving all real EXIF GPS entries and user-confirmed ground-truth anchors.
     */
    suspend fun clearUnconfirmedEstimates(context: Context): Int = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val cache = PhotoMapLocationCache.getInstance(appCtx)
        val estimatedUris = cache.loadAll()
            .filterValues { it.isEstimated }
            .keys
        if (estimatedUris.isNotEmpty()) {
            cache.deleteBatch(estimatedUris)
        }
        _batchState.update {
            it.copy(
                estimates = emptyList(),
                statusMessage = if (estimatedUris.isNotEmpty()) {
                    "Cleared ${estimatedUris.size} unconfirmed AI estimates"
                } else {
                    "No unconfirmed AI estimates to clear"
                }
            )
        }
        estimatedUris.size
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
     * Records a user rejection ("Wrong place") so this coordinate radius is never suggested again
     * for [estimate.mediaUri].
     */
    fun rejectEstimate(context: Context, estimate: AiLocationEstimate) {
        val appCtx = context.applicationContext
        scope.launch {
            UserConfirmedAnchorStore.getInstance(appCtx).recordRejection(
                mediaUri = estimate.mediaUri,
                latitude = estimate.latitude,
                longitude = estimate.longitude,
                suppressRadiusMeters = maxOf(UserConfirmedAnchorStore.DEFAULT_SUPPRESS_RADIUS_METERS, estimate.cep95Meters)
            )
            _batchState.update { state ->
                state.copy(estimates = state.estimates.filterNot { it.mediaUri == estimate.mediaUri })
            }
        }
    }

    /**
     * Promotes a single user-confirmed [estimate] to Ground-Truth Anchor status (`user_confirmed_ai_*`)
     * in both [PhotoMapLocationCache] and [UserConfirmedAnchorStore], then immediately scans the
     * unlocated library for visually matching photos (indoor or outdoor) for one-tap propagation.
     */
    suspend fun confirmEstimateAndFindSimilarMatches(
        context: Context,
        estimate: AiLocationEstimate,
        allMedia: List<MediaItem>? = null
    ): List<Pair<MediaItem, Float>> = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val cache = PhotoMapLocationCache.getInstance(appCtx)
        cache.saveBatch(
            listOf(
                estimate.mediaUri to PhotoMapLocationCache.CachedLocation(
                    point = GeoPoint(estimate.latitude, estimate.longitude),
                    source = "user_confirmed_ai_${estimate.primarySource.storageKey}",
                    accuracyMeters = estimate.cep50Meters
                )
            )
        )
        UserConfirmedAnchorStore.getInstance(appCtx).recordConfirmations(
            listOf(
                UserConfirmedAnchorStore.ConfirmedAnchorRecord(
                    mediaUri = estimate.mediaUri,
                    latitude = estimate.latitude,
                    longitude = estimate.longitude,
                    accuracyMeters = estimate.cep50Meters,
                    placeName = estimate.placeName,
                    sourceKey = estimate.primarySource.storageKey,
                    confirmedAtMillis = System.currentTimeMillis()
                )
            )
        )

        val mediaList = allMedia?.takeIf { it.isNotEmpty() }
            ?: runCatching { MediaCatalogCache.read(appCtx).orEmpty() }.getOrDefault(emptyList())
        if (mediaList.isEmpty()) return@withContext emptyList()

        val cached = cache.loadAll()
        val unlocated = mediaList.filter { m ->
            val pt = cached[m.uri]?.point
            pt == null || (pt.latitude == 0.0 && pt.longitude == 0.0)
        }
        if (unlocated.isEmpty()) return@withContext emptyList()

        val vectors = runCatching {
            SemanticEmbeddingStore.getInstance(appCtx)
                .getAllQuantizedVectors(SemanticSearchConstants.MODEL_ID)
        }.getOrDefault(emptyMap())
        if (vectors.isEmpty()) return@withContext emptyList()

        AiLocationSignalExtractors.findVisuallyMatchingUnlocatedPhotos(
            seedUri = estimate.mediaUri,
            allVectors = vectors,
            unlocatedItems = unlocated
        )
    }

    /**
     * Applies a user-confirmed location to visually matching unlocated photos and promotes them
     * to verified anchors as well.
     */
    suspend fun propagateConfirmedLocationToMatches(
        context: Context,
        seedEstimate: AiLocationEstimate,
        matchedItems: List<MediaItem>
    ): Int = withContext(Dispatchers.IO) {
        if (matchedItems.isEmpty()) return@withContext 0
        val appCtx = context.applicationContext
        val cache = PhotoMapLocationCache.getInstance(appCtx)
        val now = System.currentTimeMillis()
        val cacheEntries = matchedItems.map { m ->
            m.uri to PhotoMapLocationCache.CachedLocation(
                point = GeoPoint(seedEstimate.latitude, seedEstimate.longitude),
                source = "user_confirmed_ai_vpr",
                accuracyMeters = maxOf(35.0, seedEstimate.cep50Meters)
            )
        }
        cache.saveBatch(cacheEntries)
        UserConfirmedAnchorStore.getInstance(appCtx).recordConfirmations(
            matchedItems.map { m ->
                UserConfirmedAnchorStore.ConfirmedAnchorRecord(
                    mediaUri = m.uri,
                    latitude = seedEstimate.latitude,
                    longitude = seedEstimate.longitude,
                    accuracyMeters = maxOf(35.0, seedEstimate.cep50Meters),
                    placeName = seedEstimate.placeName,
                    sourceKey = "vpr_propagated",
                    confirmedAtMillis = now
                )
            }
        )
        matchedItems.size
    }

    /**
     * Background Stage 2 indexing pass invoked by [PhotoMapBackgroundIndexer] after EXIF GPS scanning.
     *
     * Runs 100% offline with [AiLocationEstimationOptions.strictPrecisionMode] enabled (zero VLM/network calls),
     * uses both real EXIF GPS and user-confirmed ground-truth anchors, and saves unconfirmed results as
     * `estimated_ai_*` (so unconfirmed guesses never chain-propagate).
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

        val anchorStore = UserConfirmedAnchorStore.getInstance(appCtx)
        val confirmedAnchors = anchorStore.loadAllConfirmed()
        val rejectionsByUri = anchorStore.loadAllRejectionsByUri()
        val cameraSigs = loadCameraSignatures(appCtx)
        val customPlaces = CustomPlaceStore.getInstance(appCtx).getPlaces()
        val realAnchors = AiLocationSignalExtractors.buildRealAnchors(
            mediaItems = mediaItems,
            cachedLocations = cachedLocations,
            filterMultipathSpikes = true,
            cameraSignatureByUri = cameraSigs,
            confirmedAnchors = confirmedAnchors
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
                rejections = rejectionsByUri[item.uri].orEmpty(),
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
        val anchorStore = UserConfirmedAnchorStore.getInstance(appCtx)
        val confirmedAnchors = anchorStore.loadAllConfirmed()
        val rejections = anchorStore.loadRejectionsForMedia(item.uri)
        val cameraSigs = if (options.enableCameraAwarePairing) loadCameraSignatures(appCtx) else emptyMap()
        val realAnchors = AiLocationSignalExtractors.buildRealAnchors(
            mediaItems = mediaList,
            cachedLocations = cachedLocations,
            filterMultipathSpikes = options.enablePhysicsVerification,
            cameraSignatureByUri = cameraSigs,
            confirmedAnchors = confirmedAnchors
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
            rejections = rejections,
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
                val anchorStore = UserConfirmedAnchorStore.getInstance(appCtx)
                val confirmedAnchors = anchorStore.loadAllConfirmed()
                val rejectionsByUri = anchorStore.loadAllRejectionsByUri()
                val cameraSigs = if (opts.enableCameraAwarePairing) loadCameraSignatures(appCtx) else emptyMap()
                val realAnchors = AiLocationSignalExtractors.buildRealAnchors(
                    mediaItems = mediaItems,
                    cachedLocations = cachedLocations,
                    filterMultipathSpikes = opts.enablePhysicsVerification,
                    cameraSignatureByUri = cameraSigs,
                    confirmedAnchors = confirmedAnchors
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
                        rejections = rejectionsByUri[item.uri].orEmpty(),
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
     * Applies user-confirmed [estimates] either to Emre's map cache (`user_confirmed_ai_*`)
     * or to `.xmp`/EXIF via [TrajectoryLocationEstimator.applyEstimatesToMedia], promoting all
     * confirmed items into [UserConfirmedAnchorStore] as ground-truth visual anchors for future photos.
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
                val now = System.currentTimeMillis()
                val summaryText = if (writeToFileMode == null) {
                    val cache = PhotoMapLocationCache.getInstance(appCtx)
                    val entries = estimates.map { est ->
                        est.mediaUri to PhotoMapLocationCache.CachedLocation(
                            point = GeoPoint(est.latitude, est.longitude),
                            source = "user_confirmed_ai_${est.primarySource.storageKey}",
                            accuracyMeters = est.cep50Meters
                        )
                    }
                    cache.saveBatch(entries)
                    "Confirmed ${estimates.size} verified location${if (estimates.size == 1) "" else "s"} on map"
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

                // Promote all user-confirmed items into Ground-Truth Visual Anchor store
                UserConfirmedAnchorStore.getInstance(appCtx).recordConfirmations(
                    estimates.map { est ->
                        UserConfirmedAnchorStore.ConfirmedAnchorRecord(
                            mediaUri = est.mediaUri,
                            latitude = est.latitude,
                            longitude = est.longitude,
                            accuracyMeters = est.cep50Meters,
                            placeName = est.placeName,
                            sourceKey = est.primarySource.storageKey,
                            confirmedAtMillis = now
                        )
                    }
                )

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
        rejections: List<UserConfirmedAnchorStore.RejectedLocationRecord>,
        allowOnlineGeocoder: Boolean,
        forceVisualOnSingle: Boolean,
        onVlmUsed: (() -> Unit)? = null
    ): AiLocationEstimate? {
        val eligibility = AiLocationSignalExtractors.classifyEligibility(item)
        val allowTemporal = !options.skipScreenshotsAndDownloads || eligibility.eligibleForTemporalAndSocial
        val allowVisual = forceVisualOnSingle || !options.skipScreenshotsAndDownloads || eligibility.eligibleForVisualAndVlm

        val signals = ArrayList<LocationSignalCandidate>(6)
        fun addIfNotRejected(candidate: LocationSignalCandidate?) {
            if (candidate == null) return
            if (UserConfirmedAnchorStore.isLocationRejected(candidate.latitude, candidate.longitude, rejections)) return
            signals.add(candidate)
        }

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

        // Signal 1: Camera-aware, velocity-constrained Temporal Anchors (including Building Entry-Exit Dwell)
        if (options.enableTemporalAnchors && allowTemporal && captureTs != null) {
            addIfNotRejected(
                AiLocationSignalExtractors.estimateFromTemporalAnchors(
                    targetTimestampMs = captureTs,
                    sortedAnchors = realAnchors,
                    customPlaces = customPlaces,
                    maxGapMinutes = options.maxTemporalGapMinutes,
                    targetCameraSignature = targetCamSig
                )
            )
        }

        // Signal 2: Visual Place Recognition (real EXIF + user-confirmed ground-truth anchors)
        if (options.enableVisualVpr && allowVisual && vectors.isNotEmpty()) {
            addIfNotRejected(
                AiLocationSignalExtractors.estimateFromVisualPlaceRecognition(
                    targetUri = item.uri,
                    allVectors = vectors,
                    realGeoByUri = realGeoByUri,
                    customPlaces = customPlaces,
                    targetTimestampMs = if (allowTemporal) captureTs else null,
                    sortedAnchors = if (allowTemporal && options.enablePhysicsVerification) realAnchors else emptyList()
                )
            )
        }

        // Signal 3: Offline Zero-Shot Visual Geolocation (on-device CLIP/SigLIP2 landmark prototypes)
        if (options.enableOfflineZeroShot && allowVisual && vectors.isNotEmpty()) {
            addIfNotRejected(
                OfflineZeroShotGeolocator.estimateOffline(
                    context = context,
                    queryVector = vectors[item.uri],
                    targetTimestampMs = if (allowTemporal) captureTs else null,
                    sortedAnchors = if (allowTemporal && options.enablePhysicsVerification) realAnchors else emptyList()
                )
            )
        }

        // Signal 4: Offline GeoNames + OCR / AI-description / Folder place clues
        if (options.enableOcrClues && allowVisual) {
            addIfNotRejected(
                AiLocationSignalExtractors.estimateFromTextAndMetadataClues(
                    context = context,
                    item = item,
                    customPlaces = customPlaces,
                    allowOnlineGeocoder = allowOnlineGeocoder,
                    priorLat = regionalPrior?.first,
                    priorLon = regionalPrior?.second
                )
            )
        }

        // Signal 5: People / Social co-occurrence prior
        if (options.enableSocialCooccurrence && allowTemporal && captureTs != null) {
            addIfNotRejected(
                AiLocationSignalExtractors.estimateFromSocialCooccurrence(
                    context = context,
                    item = item,
                    targetTimestampMs = captureTs,
                    realGeoByUri = realGeoByUri
                )
            )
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
            addIfNotRejected(
                AiVlmGeolocator.estimateWithVlm(
                    context = context,
                    item = item,
                    config = visionConfig,
                    coarsePriorHint = coarseHint,
                    targetTimestampMs = if (allowTemporal) captureTs else null,
                    sortedAnchors = if (allowTemporal && options.enablePhysicsVerification) realAnchors else emptyList(),
                    priorLat = preliminary?.latitude ?: regionalPrior?.first,
                    priorLon = preliminary?.longitude ?: regionalPrior?.second
                )
            )
        }

        val fused = AiLocationFusionEngine.fuse(
            mediaUri = item.uri,
            rawSignals = signals,
            minConfidence = options.minConfidenceToKeep,
            targetTimestampMs = if (allowTemporal) captureTs else null,
            sortedAnchors = if (allowTemporal && options.enablePhysicsVerification) realAnchors else emptyList(),
            enablePhysicsVerification = options.enablePhysicsVerification,
            strictPrecisionMode = options.strictPrecisionMode
        ) ?: return null

        if (UserConfirmedAnchorStore.isLocationRejected(fused.latitude, fused.longitude, rejections)) {
            return null
        }
        return fused
    }
}
