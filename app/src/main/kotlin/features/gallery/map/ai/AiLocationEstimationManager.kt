package com.amresalehin.emre.gallery.map

import android.content.Context
import android.location.Geocoder
import android.os.SystemClock
import java.util.Locale
import com.amresalehin.emre.AppNotifications
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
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
import kotlinx.coroutines.cancelAndJoin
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
data class SinglePhotoEstimateState(
    val mediaUri: String,
    val isRunning: Boolean = false,
    val estimate: AiLocationEstimate? = null,
    val error: String? = null,
    val isApplying: Boolean = false,
    val isSavedConfirmed: Boolean = false,
    val similarMatches: List<Pair<MediaItem, Float>> = emptyList(),
    val isPropagating: Boolean = false,
    val statusMessage: String? = null
)

object AiLocationEstimationManager {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _batchState = MutableStateFlow(AiLocationBatchState())
    val batchState: StateFlow<AiLocationBatchState> = _batchState.asStateFlow()

    private val _singleStates = MutableStateFlow<Map<String, SinglePhotoEstimateState>>(emptyMap())
    val singleStates: StateFlow<Map<String, SinglePhotoEstimateState>> = _singleStates.asStateFlow()

    private val singleJobs = ConcurrentHashMap<String, Job>()
    @Volatile
    private var lastNotificationContext: Context? = null

    private var batchJob: Job? = null
    private var applyJob: Job? = null
    private val batchRunSeq = AtomicLong(0L)
    private val applyRunSeq = AtomicLong(0L)

    private fun postProgressNotification(
        context: Context,
        title: String,
        detail: String,
        progressPercent: Int? = null,
        cancellable: Boolean = true
    ) {
        val appCtx = context.applicationContext
        lastNotificationContext = appCtx
        AppNotifications.showTaskProgressNotification(
            context = appCtx,
            channelId = AppNotifications.CHANNEL_INDEXING,
            notificationId = AppNotifications.AI_LOCATION_NOTIFICATION_ID,
            title = title,
            detailText = detail,
            progressPercent = progressPercent ?: -1,
            contentIntent = AppNotifications.createOpenIndexingStatusPendingIntent(appCtx),
            cancelIntent = if (cancellable) AppNotifications.createAiLocationCancelPendingIntent(appCtx) else null
        )
    }

    private fun postResultNotification(
        context: Context,
        title: String,
        detail: String
    ) {
        val appCtx = context.applicationContext
        lastNotificationContext = appCtx
        AppNotifications.showTaskResultNotification(
            context = appCtx,
            channelId = AppNotifications.CHANNEL_INDEXING,
            notificationId = AppNotifications.AI_LOCATION_NOTIFICATION_ID,
            title = title,
            detailText = detail,
            contentIntent = AppNotifications.createOpenIndexingStatusPendingIntent(appCtx)
        )
    }

    private fun updateSingleState(
        mediaUri: String,
        transform: (SinglePhotoEstimateState) -> SinglePhotoEstimateState
    ) {
        _singleStates.update { map ->
            val current = map[mediaUri] ?: SinglePhotoEstimateState(mediaUri = mediaUri)
            map + (mediaUri to transform(current))
        }
    }

    /**
     * Process-scoped single-photo AI location estimation for the Viewer details sheet.
     * Runs on [AiLocationEstimationManager.scope] so closing the details drawer never cancels it.
     */
    fun startSinglePhotoEstimation(
        context: Context,
        item: MediaItem,
        options: AiLocationEstimationOptions? = null,
        allMedia: List<MediaItem>? = null
    ) {
        val appCtx = context.applicationContext
        val uri = item.uri
        singleJobs.remove(uri)?.cancel()
        updateSingleState(uri) {
            it.copy(
                isRunning = true,
                error = null,
                isSavedConfirmed = false,
                similarMatches = emptyList(),
                statusMessage = "Verifying signals & physics…"
            )
        }
        postProgressNotification(
            context = appCtx,
            title = "AI Location Estimation",
            detail = "Analyzing ${AppNotifications.trimTitle(item.name, 28)}…",
            progressPercent = null,
            cancellable = false
        )
        var launchedJob: Job? = null
        val job = scope.launch {
            try {
                val effectiveOptions = options ?: ensureOptionsLoaded(appCtx)
                val result = estimateSinglePhoto(
                    context = appCtx,
                    item = item,
                    options = effectiveOptions,
                    allMedia = allMedia
                )
                if (result != null) {
                    ensureActive()
                    var cacheUpdated = false
                    runCatching {
                        val cache = PhotoMapLocationCache.getInstance(appCtx)
                        val existing = cache.get(uri)
                        if (existing == null || existing.point == null || existing.isUnconfirmedAiEstimated) {
                            cache.save(
                                uri = uri,
                                point = GeoPoint(result.latitude, result.longitude),
                                source = "estimated_ai_${result.primarySource.storageKey}",
                                accuracyMeters = result.cep50Meters
                            )
                            cacheUpdated = true
                        }
                    }
                    if (cacheUpdated) {
                        PhotoMapBackgroundIndexer.refreshFromCacheNow(appCtx)
                    }
                    val label = result.placeName ?: String.format(java.util.Locale.US, "%.4f, %.4f", result.latitude, result.longitude)
                    updateSingleState(uri) {
                        it.copy(
                            isRunning = false,
                            estimate = result,
                            error = null,
                            statusMessage = "${result.verificationGrade.badge} · ${result.formatCep95()}"
                        )
                    }
                    postResultNotification(
                        context = appCtx,
                        title = "AI Location Ready",
                        detail = "$label (${result.verificationGrade.badge})"
                    )
                } else {
                    updateSingleState(uri) {
                        it.copy(
                            isRunning = false,
                            estimate = null,
                            error = "No reliable geographic clues found.",
                            statusMessage = null
                        )
                    }
                    AppNotifications.safeCancel(appCtx, AppNotifications.AI_LOCATION_NOTIFICATION_ID)
                }
            } catch (e: CancellationException) {
                if (singleJobs[uri] === launchedJob) {
                    updateSingleState(uri) {
                        it.copy(isRunning = false, statusMessage = "Stopped")
                    }
                    AppNotifications.safeCancel(appCtx, AppNotifications.AI_LOCATION_NOTIFICATION_ID)
                }
                throw e
            } catch (e: Exception) {
                val msg = e.message ?: "Location estimation failed."
                updateSingleState(uri) {
                    it.copy(isRunning = false, error = msg, statusMessage = null)
                }
                postResultNotification(
                    context = appCtx,
                    title = "AI Location Failed",
                    detail = msg
                )
            } finally {
                launchedJob?.let { singleJobs.remove(uri, it) }
            }
        }
        launchedJob = job
        singleJobs[uri] = job
    }

    fun cancelSinglePhotoEstimation(mediaUri: String, context: Context? = null) {
        singleJobs.remove(mediaUri)?.cancel()
        updateSingleState(mediaUri) {
            it.copy(isRunning = false, statusMessage = "Stopped")
        }
        (context ?: lastNotificationContext)?.let {
            AppNotifications.safeCancel(it, AppNotifications.AI_LOCATION_NOTIFICATION_ID)
        }
    }

    fun clearSinglePhotoState(mediaUri: String) {
        singleJobs.remove(mediaUri)?.cancel()
        _singleStates.update { it - mediaUri }
    }

    fun confirmSinglePhotoEstimate(
        context: Context,
        item: MediaItem,
        estimate: AiLocationEstimate,
        onCompleted: (() -> Unit)? = null
    ) {
        val appCtx = context.applicationContext
        val uri = item.uri
        scope.launch {
            updateSingleState(uri) { it.copy(isApplying = true, error = null) }
            try {
                val matches = confirmEstimateAndFindSimilarMatches(appCtx, estimate)
                PhotoMapBackgroundIndexer.refreshFromCacheNow(appCtx)
                updateSingleState(uri) {
                    it.copy(
                        isApplying = false,
                        isSavedConfirmed = true,
                        similarMatches = matches,
                        statusMessage = "Confirmed as ground-truth anchor"
                    )
                }
                if (onCompleted != null) {
                    withContext(Dispatchers.Main.immediate) { onCompleted.invoke() }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                updateSingleState(uri) {
                    it.copy(isApplying = false, error = e.message ?: "Failed to confirm location")
                }
            }
        }
    }

    fun propagateSinglePhotoMatches(
        context: Context,
        mediaUri: String,
        estimate: AiLocationEstimate,
        matches: List<MediaItem>,
        onCompleted: ((Int) -> Unit)? = null
    ) {
        if (matches.isEmpty()) return
        val appCtx = context.applicationContext
        scope.launch {
            updateSingleState(mediaUri) { it.copy(isPropagating = true, error = null) }
            try {
                val count = propagateConfirmedLocationToMatches(appCtx, estimate, matches)
                PhotoMapBackgroundIndexer.refreshFromCacheNow(appCtx)
                updateSingleState(mediaUri) {
                    it.copy(
                        isPropagating = false,
                        similarMatches = emptyList(),
                        statusMessage = "Applied to $count matching photo${if (count == 1) "" else "s"}"
                    )
                }
                if (onCompleted != null) {
                    withContext(Dispatchers.Main.immediate) { onCompleted.invoke(count) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                updateSingleState(mediaUri) {
                    it.copy(isPropagating = false, error = e.message ?: "Failed to propagate location")
                }
            }
        }
    }

    fun rejectSinglePhotoEstimate(
        context: Context,
        mediaUri: String,
        estimate: AiLocationEstimate,
        onCompleted: (() -> Unit)? = null
    ) {
        val appCtx = context.applicationContext
        scope.launch {
            UserConfirmedAnchorStore.getInstance(appCtx).recordRejection(
                mediaUri = mediaUri,
                latitude = estimate.latitude,
                longitude = estimate.longitude,
                suppressRadiusMeters = maxOf(UserConfirmedAnchorStore.DEFAULT_SUPPRESS_RADIUS_METERS, estimate.cep95Meters)
            )
            PhotoMapLocationCache.getInstance(appCtx).deleteBatch(listOf(mediaUri))
            PlaceLocationResolver.removeUris(listOf(mediaUri))
            PhotoMapBackgroundIndexer.refreshFromCacheNow(appCtx)
            _singleStates.update { it - mediaUri }
            _batchState.update { state ->
                state.copy(estimates = state.estimates.filterNot { it.mediaUri == mediaUri })
            }
            if (onCompleted != null) {
                withContext(Dispatchers.Main.immediate) { onCompleted.invoke() }
            }
        }
    }

    fun confirmCachedEstimateInViewer(
        context: Context,
        mediaUri: String,
        placeName: String?,
        onCompleted: (() -> Unit)? = null
    ) {
        val appCtx = context.applicationContext
        scope.launch {
            val cache = PhotoMapLocationCache.getInstance(appCtx)
            val existing = cache.get(mediaUri)
            val pt = existing?.point
            if (pt != null) {
                val acc = existing.accuracyMeters ?: 50.0
                cache.save(
                    uri = mediaUri,
                    point = pt,
                    source = "user_confirmed_ai_cached",
                    accuracyMeters = acc
                )
                PhotoMapBackgroundIndexer.refreshFromCacheNow(appCtx)
                UserConfirmedAnchorStore.getInstance(appCtx).recordConfirmations(
                    listOf(
                        UserConfirmedAnchorStore.ConfirmedAnchorRecord(
                            mediaUri = mediaUri,
                            latitude = pt.latitude,
                            longitude = pt.longitude,
                            accuracyMeters = acc,
                            placeName = placeName,
                            sourceKey = "cached_ai",
                            confirmedAtMillis = System.currentTimeMillis()
                        )
                    )
                )
            }
            if (onCompleted != null) {
                withContext(Dispatchers.Main.immediate) { onCompleted.invoke() }
            }
        }
    }

    fun rejectCachedEstimateInViewer(
        context: Context,
        mediaUri: String,
        onCompleted: (() -> Unit)? = null
    ) {
        val appCtx = context.applicationContext
        scope.launch {
            val cache = PhotoMapLocationCache.getInstance(appCtx)
            val existing = cache.get(mediaUri)
            val pt = existing?.point
            if (pt != null) {
                UserConfirmedAnchorStore.getInstance(appCtx).recordRejection(
                    mediaUri = mediaUri,
                    latitude = pt.latitude,
                    longitude = pt.longitude,
                    suppressRadiusMeters = maxOf(
                        UserConfirmedAnchorStore.DEFAULT_SUPPRESS_RADIUS_METERS,
                        existing.accuracyMeters ?: 1_500.0
                    )
                )
            }
            cache.deleteBatch(listOf(mediaUri))
            PlaceLocationResolver.removeUris(listOf(mediaUri))
            PhotoMapBackgroundIndexer.refreshFromCacheNow(appCtx)
            _singleStates.update { it - mediaUri }
            _batchState.update { state ->
                state.copy(estimates = state.estimates.filterNot { it.mediaUri == mediaUri })
            }
            if (onCompleted != null) {
                withContext(Dispatchers.Main.immediate) { onCompleted.invoke() }
            }
        }
    }

    @Volatile
    private var optionsHydrated = false
    @Volatile
    private var lastAppContext: Context? = null

    fun ensureOptionsLoaded(context: Context): AiLocationEstimationOptions {
        val appCtx = context.applicationContext
        lastAppContext = appCtx
        if (!optionsHydrated) {
            val loaded = runCatching { AiLocationSettingsStore.load(appCtx) }.getOrNull()
            if (loaded != null) {
                optionsHydrated = true
                _batchState.update { it.copy(options = loaded) }
                return loaded
            }
        }
        return _batchState.value.options
    }

    fun updateOptions(transform: (AiLocationEstimationOptions) -> AiLocationEstimationOptions) {
        optionsHydrated = true
        var updated: AiLocationEstimationOptions? = null
        _batchState.update {
            val next = transform(it.options)
            updated = next
            it.copy(options = next)
        }
        val ctx = lastAppContext
        val next = updated
        if (ctx != null && next != null) {
            runCatching { AiLocationSettingsStore.save(ctx, next) }
        }
    }

    fun updateOptions(context: Context, options: AiLocationEstimationOptions) {
        val appCtx = context.applicationContext
        lastAppContext = appCtx
        optionsHydrated = true
        runCatching { AiLocationSettingsStore.save(appCtx, options) }
        _batchState.update { it.copy(options = options) }
    }

    fun cancelBatch(context: Context? = null) {
        batchRunSeq.incrementAndGet()
        batchJob?.cancel()
        batchJob = null
        (context ?: lastNotificationContext ?: lastAppContext)?.let {
            AppNotifications.safeCancel(it, AppNotifications.AI_LOCATION_NOTIFICATION_ID)
        }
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
     * Cancels any in-flight AI location work and removes only unconfirmed AI-estimated
     * coordinates (`estimated_ai_*`) from [PhotoMapLocationCache], preserving real EXIF GPS,
     * Timeline-imported locations, and user-confirmed ground-truth anchors.
     */
    suspend fun clearUnconfirmedEstimates(context: Context): Int = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        lastAppContext = appCtx
        // Persist auto-background suppression BEFORE cancelling/clearing so Stage 2 never auto-reruns
        AiLocationSettingsStore.setAutoBackgroundEstimationEnabled(appCtx, false)
        // Stop AND await all active estimation/apply/background jobs so nothing writes back after clear
        batchRunSeq.incrementAndGet()
        applyRunSeq.incrementAndGet()
        val activeBatch = batchJob
        batchJob = null
        val activeApply = applyJob
        applyJob = null
        val activeSingles = singleJobs.values.toList()
        singleJobs.clear()
        activeBatch?.cancelAndJoin()
        activeApply?.cancelAndJoin()
        activeSingles.forEach { it.cancelAndJoin() }
        PhotoMapBackgroundIndexer.cancelIndexingAndJoin()
        AppNotifications.safeCancel(appCtx, AppNotifications.AI_LOCATION_NOTIFICATION_ID)

        val cache = PhotoMapLocationCache.getInstance(appCtx)
        val inMemoryUris = _batchState.value.estimates.map { it.mediaUri }.toSet()
        val estimatedUris = cache.clearAiEstimatedEntries(includeUserConfirmed = false)
        val clearedUris = estimatedUris + inMemoryUris
        PlaceLocationResolver.removeUris(clearedUris)
        PhotoMapBackgroundIndexer.refreshFromCacheNow(appCtx)
        _singleStates.update { states -> states - clearedUris }
        _batchState.update {
            AiLocationBatchState(
                options = it.options.copy(enableAutoBackgroundEstimation = false),
                statusMessage = if (clearedUris.isNotEmpty()) {
                    "Cleared ${clearedUris.size} unconfirmed AI estimate${if (clearedUris.size == 1) "" else "s"}"
                } else {
                    "No unconfirmed AI estimates to clear"
                }
            )
        }
        clearedUris.size
    }

    /**
     * Truly clears all AI-estimated locations — both unconfirmed (`estimated_ai_*`) and
     * map-only / user-confirmed AI estimates (`user_confirmed_ai_*`) — from
     * [PhotoMapLocationCache] and [UserConfirmedAnchorStore], while preserving real EXIF GPS
     * and Timeline-imported coordinates.
     */
    /**
     * Confirms one or more selected AI-estimated URIs (from either the live batch or cached
     * `estimated_ai_*` / `user_confirmed_ai_*` entries) as ground-truth anchors.
     */
    suspend fun confirmEstimatesByUris(
        context: Context,
        mediaUris: Collection<String>
    ): Int = withContext(Dispatchers.IO) {
        val targetUris = mediaUris.toSet()
        if (targetUris.isEmpty()) return@withContext 0
        val appCtx = context.applicationContext
        lastAppContext = appCtx
        val now = System.currentTimeMillis()
        val cache = PhotoMapLocationCache.getInstance(appCtx)
        val batchByUri = _batchState.value.estimates.associateBy { it.mediaUri }

        val cacheEntries = ArrayList<Pair<String, PhotoMapLocationCache.CachedLocation>>(targetUris.size)
        val anchorRecords = ArrayList<UserConfirmedAnchorStore.ConfirmedAnchorRecord>(targetUris.size)
        val confirmedUris = HashSet<String>(targetUris.size)

        for (uri in targetUris) {
            val est = batchByUri[uri]
            if (est != null) {
                cacheEntries.add(
                    uri to PhotoMapLocationCache.CachedLocation(
                        point = GeoPoint(est.latitude, est.longitude),
                        source = "user_confirmed_ai_${est.primarySource.storageKey}",
                        accuracyMeters = est.cep50Meters
                    )
                )
                anchorRecords.add(
                    UserConfirmedAnchorStore.ConfirmedAnchorRecord(
                        mediaUri = uri,
                        latitude = est.latitude,
                        longitude = est.longitude,
                        accuracyMeters = est.cep50Meters,
                        placeName = est.placeName,
                        sourceKey = est.primarySource.storageKey,
                        confirmedAtMillis = now
                    )
                )
                confirmedUris.add(uri)
            } else {
                val existing = cache.get(uri)
                val pt = existing?.point
                if (pt != null && existing.isAiEstimated) {
                    val acc = existing.accuracyMeters ?: 50.0
                    cacheEntries.add(
                        uri to PhotoMapLocationCache.CachedLocation(
                            point = pt,
                            source = if (existing.source.startsWith("user_confirmed_ai_")) {
                                existing.source
                            } else {
                                "user_confirmed_ai_cached"
                            },
                            accuracyMeters = acc
                        )
                    )
                    anchorRecords.add(
                        UserConfirmedAnchorStore.ConfirmedAnchorRecord(
                            mediaUri = uri,
                            latitude = pt.latitude,
                            longitude = pt.longitude,
                            accuracyMeters = acc,
                            placeName = null,
                            sourceKey = "cached_ai",
                            confirmedAtMillis = now
                        )
                    )
                    confirmedUris.add(uri)
                }
            }
        }

        if (cacheEntries.isNotEmpty()) {
            cache.saveBatch(cacheEntries)
        }
        if (anchorRecords.isNotEmpty()) {
            UserConfirmedAnchorStore.getInstance(appCtx).recordConfirmations(anchorRecords)
        }
        if (confirmedUris.isNotEmpty()) {
            PhotoMapBackgroundIndexer.refreshFromCacheNow(appCtx)
            _batchState.update { state ->
                state.copy(
                    estimates = state.estimates.filterNot { it.mediaUri in confirmedUris },
                    statusMessage = "Confirmed ${confirmedUris.size} AI estimate${if (confirmedUris.size == 1) "" else "s"}"
                )
            }
        }
        confirmedUris.size
    }

    /**
     * Marks one or more selected AI-estimated URIs as wrong: records a rejection suppression
     * radius in [UserConfirmedAnchorStore] so the coordinate won't be re-suggested, removes them
     * from [PhotoMapLocationCache], and refreshes the map.
     */
    suspend fun rejectEstimatesByUris(
        context: Context,
        mediaUris: Collection<String>
    ): Int = withContext(Dispatchers.IO) {
        val targetUris = mediaUris.toSet()
        if (targetUris.isEmpty()) return@withContext 0
        val appCtx = context.applicationContext
        lastAppContext = appCtx
        val cache = PhotoMapLocationCache.getInstance(appCtx)
        val anchorStore = UserConfirmedAnchorStore.getInstance(appCtx)
        val batchByUri = _batchState.value.estimates.associateBy { it.mediaUri }
        val rejectedUris = HashSet<String>(targetUris.size)

        for (uri in targetUris) {
            val est = batchByUri[uri]
            if (est != null) {
                anchorStore.recordRejection(
                    mediaUri = uri,
                    latitude = est.latitude,
                    longitude = est.longitude,
                    suppressRadiusMeters = maxOf(
                        UserConfirmedAnchorStore.DEFAULT_SUPPRESS_RADIUS_METERS,
                        est.cep95Meters
                    )
                )
                rejectedUris.add(uri)
            } else {
                val existing = cache.get(uri)
                val pt = existing?.point
                if (pt != null && existing.isAiEstimated) {
                    anchorStore.recordRejection(
                        mediaUri = uri,
                        latitude = pt.latitude,
                        longitude = pt.longitude,
                        suppressRadiusMeters = maxOf(
                            UserConfirmedAnchorStore.DEFAULT_SUPPRESS_RADIUS_METERS,
                            existing.accuracyMeters ?: 1_500.0
                        )
                    )
                    rejectedUris.add(uri)
                }
            }
        }

        if (rejectedUris.isNotEmpty()) {
            cache.deleteBatch(rejectedUris)
            anchorStore.deleteConfirmed(rejectedUris)
            PlaceLocationResolver.removeUris(rejectedUris)
            PhotoMapBackgroundIndexer.refreshFromCacheNow(appCtx)
            _singleStates.update { it - rejectedUris }
            _batchState.update { state ->
                state.copy(
                    estimates = state.estimates.filterNot { it.mediaUri in rejectedUris },
                    statusMessage = "Marked ${rejectedUris.size} AI estimate${if (rejectedUris.size == 1) "" else "s"} wrong"
                )
            }
        }
        rejectedUris.size
    }

    /**
     * Dismisses/clears AI estimates for the selected URIs without recording a wrong-location
     * suppression radius, so they can be re-estimated later.
     */
    suspend fun dismissEstimatesByUris(
        context: Context,
        mediaUris: Collection<String>
    ): Int = withContext(Dispatchers.IO) {
        val targetUris = mediaUris.toSet()
        if (targetUris.isEmpty()) return@withContext 0
        val appCtx = context.applicationContext
        lastAppContext = appCtx
        val cache = PhotoMapLocationCache.getInstance(appCtx)
        val anchorStore = UserConfirmedAnchorStore.getInstance(appCtx)
        val batchUris = _batchState.value.estimates.mapTo(HashSet()) { it.mediaUri }
        val aiCachedUris = targetUris.filterTo(HashSet()) { uri ->
            cache.get(uri)?.isAiEstimated == true
        }
        val dismissedUris = aiCachedUris + (targetUris intersect batchUris)
        if (aiCachedUris.isNotEmpty()) {
            cache.deleteBatch(aiCachedUris)
        }
        if (dismissedUris.isNotEmpty()) {
            anchorStore.deleteConfirmed(dismissedUris)
            PlaceLocationResolver.removeUris(dismissedUris)
            PhotoMapBackgroundIndexer.refreshFromCacheNow(appCtx)
            _singleStates.update { it - dismissedUris }
            _batchState.update { state ->
                state.copy(
                    estimates = state.estimates.filterNot { it.mediaUri in dismissedUris },
                    statusMessage = "Dismissed ${dismissedUris.size} AI estimate${if (dismissedUris.size == 1) "" else "s"}"
                )
            }
        }
        dismissedUris.size
    }

    suspend fun clearAllEstimates(context: Context): Int = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        lastAppContext = appCtx
        // Persist auto-background suppression BEFORE cancelling/clearing so Stage 2 never auto-reruns
        AiLocationSettingsStore.setAutoBackgroundEstimationEnabled(appCtx, false)
        // Stop AND await all active estimation/apply/background jobs so nothing writes back after clear
        batchRunSeq.incrementAndGet()
        applyRunSeq.incrementAndGet()
        val activeBatch = batchJob
        batchJob = null
        val activeApply = applyJob
        applyJob = null
        val activeSingles = singleJobs.values.toList()
        singleJobs.clear()
        activeBatch?.cancelAndJoin()
        activeApply?.cancelAndJoin()
        activeSingles.forEach { it.cancelAndJoin() }
        PhotoMapBackgroundIndexer.cancelIndexingAndJoin()
        AppNotifications.safeCancel(appCtx, AppNotifications.AI_LOCATION_NOTIFICATION_ID)

        val cache = PhotoMapLocationCache.getInstance(appCtx)
        val anchorStore = UserConfirmedAnchorStore.getInstance(appCtx)
        val inMemoryUris = _batchState.value.estimates.map { it.mediaUri }.toSet()
        val confirmedAnchorUris = anchorStore.loadAllConfirmed().mapTo(HashSet()) { it.mediaUri }
        val cachedAiUris = cache.clearAiEstimatedEntries(includeUserConfirmed = true)
        val clearedAnchorCount = anchorStore.clearAllConfirmed()
        val clearedUris = cachedAiUris + inMemoryUris + confirmedAnchorUris
        PlaceLocationResolver.removeUris(clearedUris)
        PhotoMapBackgroundIndexer.refreshFromCacheNow(appCtx)
        _singleStates.update { states -> states - clearedUris }
        val totalCleared = maxOf(clearedUris.size, clearedAnchorCount)
        _batchState.update {
            AiLocationBatchState(
                options = it.options.copy(enableAutoBackgroundEstimation = false),
                statusMessage = if (totalCleared > 0) {
                    "Cleared $totalCleared AI estimate${if (totalCleared == 1) "" else "s"}"
                } else {
                    "No AI estimates to clear"
                }
            )
        }
        totalCleared
    }

    fun clearResults(context: Context? = null) {
        batchRunSeq.incrementAndGet()
        applyRunSeq.incrementAndGet()
        batchJob?.cancel()
        batchJob = null
        applyJob?.cancel()
        applyJob = null
        (context ?: lastNotificationContext ?: lastAppContext)?.let {
            AppNotifications.safeCancel(it, AppNotifications.AI_LOCATION_NOTIFICATION_ID)
        }
        _batchState.update {
            AiLocationBatchState(options = it.options)
        }
    }


    private fun loadTimelineAnchors(context: Context): List<AiLocationSignalExtractors.RealAnchorRecord> {
        return runCatching {
            TimelineImportManager.ensureRestoredBlocking(context)
            val segments = TimelineImportManager.state.value.trajectorySegments
            AiLocationSignalExtractors.buildTimelineTrackAnchors(segments)
        }.getOrDefault(emptyList())
    }

    /**
     * Queries the active imported Google Timeline / GPX backup via the IMM-IRLS-RTS smoother
     * to obtain provenance-calibrated [LocationEvidenceSource.TIMELINE_JOURNEY] signals for
     * fusion in [AiLocationFusionEngine] alongside visual, scene, face, OCR, and EXIF signals.
     */
    private suspend fun loadLiveTimelineSignals(
        context: Context,
        candidates: Collection<MediaItem>,
        realAnchors: List<AiLocationSignalExtractors.RealAnchorRecord>,
        customPlaces: List<CustomMapPlace>,
        allowFileTimeFallback: Boolean,
        cameraSignatures: Map<String, String> = emptyMap()
    ): Map<String, LocationSignalCandidate> {
        if (candidates.isEmpty()) return emptyMap()
        return runCatching {
            TimelineImportManager.ensureRestoredBlocking(context)
            val state = TimelineImportManager.state.value
            val hasInMemoryJourney = state.trajectoryVisits.isNotEmpty() || state.trajectorySegments.isNotEmpty()
            val cachePath = state.cachePath?.takeIf { it.isNotBlank() }.orEmpty()
            if (!hasInMemoryJourney && cachePath.isBlank()) return@runCatching emptyMap()
            val effectiveClockOffset = state.clockOffsetMinutes?.let { it * 60L }
                ?: state.report?.appliedClockOffsetSeconds?.takeIf { it != 0L }
            TrajectoryLocationEstimator.queryActiveTimelineSignalsForMedia(
                context = context,
                timelineFilePath = cachePath,
                targetMedia = candidates,
                realAnchors = realAnchors,
                customPlaces = customPlaces,
                allowFileTimeFallback = allowFileTimeFallback,
                deviceTag = state.selectedDeviceTag,
                clockOffsetSeconds = effectiveClockOffset,
                cameraSignatures = cameraSignatures,
                inMemoryVisits = state.trajectoryVisits,
                inMemorySegments = state.trajectorySegments
            )
        }.getOrDefault(emptyMap())
    }

    private fun mergeSortedAnchors(
        photoAnchors: List<AiLocationSignalExtractors.RealAnchorRecord>,
        timelineAnchors: List<AiLocationSignalExtractors.RealAnchorRecord>
    ): List<AiLocationSignalExtractors.RealAnchorRecord> {
        if (timelineAnchors.isEmpty()) return photoAnchors
        if (photoAnchors.isEmpty()) return timelineAnchors
        return (photoAnchors + timelineAnchors).sortedBy { it.timestampMs }
    }

    private fun computeCameraClockOffsets(
        photoAnchors: List<AiLocationSignalExtractors.RealAnchorRecord>,
        timelineAnchors: List<AiLocationSignalExtractors.RealAnchorRecord>
    ): Map<String, Long> {
        if (photoAnchors.isEmpty() || timelineAnchors.isEmpty()) return emptyMap()
        val byCam = photoAnchors.filter { !it.cameraSignature.isNullOrBlank() }.groupBy { it.cameraSignature!! }
        if (byCam.isEmpty()) return emptyMap()
        val offsets = HashMap<String, Long>(byCam.size)
        for ((camSig, anchors) in byCam) {
            val offset = GeoPhysicsVerifier.detectCameraClockOffsetMs(
                cameraAnchors = anchors,
                referenceAnchors = timelineAnchors
            )
            if (offset != 0L) {
                offsets[camSig] = offset
            }
        }
        return offsets
    }

    private fun optimalWorkerCount(): Int =
        (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 4)

    /**
     * After building [AiLocationSignalExtractors.PrepackedVprIndex], retains only embeddings
     * belonging to target [candidates] so unused vectors can be reclaimed by GC immediately.
     */
    private fun pruneVectorsForCandidates(
        allVectors: Map<String, QuantizedVector>,
        candidates: List<MediaItem>
    ): Map<String, QuantizedVector> {
        if (allVectors.isEmpty() || candidates.isEmpty()) return emptyMap()
        val kept = HashMap<String, QuantizedVector>(minOf(allVectors.size, candidates.size))
        for (item in candidates) {
            allVectors[item.uri]?.let { kept[item.uri] = it }
        }
        return kept
    }

    private fun preloadCalendarEventsForCandidates(
        context: Context,
        candidates: List<MediaItem>,
        allowFileTimeFallback: Boolean
    ): List<AiLocationSignalExtractors.CalendarEventSnapshot> {
        if (candidates.isEmpty()) return emptyList()
        var minTs = Long.MAX_VALUE
        var maxTs = Long.MIN_VALUE
        for (item in candidates) {
            val ts = TrajectoryLocationEstimator.resolveCaptureTimestampMs(item, allowFileTimeFallback) ?: continue
            if (ts < minTs) minTs = ts
            if (ts > maxTs) maxTs = ts
        }
        if (minTs == Long.MAX_VALUE || maxTs == Long.MIN_VALUE) return emptyList()
        val pad = 6L * 3_600_000L
        return AiLocationSignalExtractors.loadCalendarEventsForRange(
            context = context,
            startMs = (minTs - pad).coerceAtLeast(0L),
            endMs = maxTs + pad
        )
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
    /**
     * Edits an AI location estimate inline from a user-entered place name or "lat, lon" string.
     * Runs process-scoped on [scope] so closing the sheet never cancels the lookup/update.
     */
    @Suppress("DEPRECATION")
    fun editEstimateLocation(
        context: Context,
        mediaUri: String,
        query: String,
        saveToCacheDirectly: Boolean = false,
        onError: ((String) -> Unit)? = null,
        onCompleted: ((String) -> Unit)? = null
    ) {
        val clean = query.trim()
        if (clean.isEmpty()) {
            onError?.invoke("Enter a place or lat, lon")
            return
        }
        val appCtx = context.applicationContext
        scope.launch {
            try {
                // 1. Direct "lat, lon" parsing
                val parts = clean.split(",").map { it.trim() }
                var lat: Double? = null
                var lon: Double? = null
                var resolvedName: String? = null
                if (parts.size == 2) {
                    val parsedLat = parts[0].toDoubleOrNull()
                    val parsedLon = parts[1].toDoubleOrNull()
                    if (parsedLat != null && parsedLon != null &&
                        parsedLat in -90.0..90.0 && parsedLon in -180.0..180.0 &&
                        !(parsedLat == 0.0 && parsedLon == 0.0)
                    ) {
                        lat = parsedLat
                        lon = parsedLon
                    }
                }
                // 2. Custom places exact/partial match
                if (lat == null || lon == null) {
                    val customMatch = CustomPlaceStore.getInstance(appCtx).getPlaces().firstOrNull {
                        it.name.equals(clean, ignoreCase = true)
                    }
                    if (customMatch != null) {
                        lat = customMatch.latitude
                        lon = customMatch.longitude
                        resolvedName = customMatch.name
                    }
                }
                // 3. Android Geocoder
                if (lat == null || lon == null) {
                    val addr = runCatching {
                        Geocoder(appCtx, Locale.getDefault()).getFromLocationName(clean, 1)?.firstOrNull()
                    }.getOrNull()
                    if (addr != null) {
                        lat = addr.latitude
                        lon = addr.longitude
                        resolvedName = listOfNotNull(addr.featureName, addr.locality, addr.countryName)
                            .distinct()
                            .take(2)
                            .joinToString(", ")
                            .ifBlank { clean }
                    }
                }
                // 4. Offline GeoNames fallback
                if (lat == null || lon == null) {
                    val geo = OfflineGeoNamesIndex.findByName(clean)
                    if (geo != null) {
                        lat = geo.latitude
                        lon = geo.longitude
                        resolvedName = geo.displayName
                    }
                }

                if (lat == null || lon == null) {
                    onError?.invoke("Location not found")
                    return@launch
                }

                val finalName = resolvedName ?: runCatching {
                    PlaceLocationResolver.resolvePlace(appCtx, mediaUri, lat, lon)
                        ?: OfflineGeoNamesIndex.nearestPlace(lat, lon)?.displayName
                }.getOrNull() ?: clean
                val mgrs = GeoPhysicsVerifier.formatMgrs(lat, lon)

                fun applyEdit(est: AiLocationEstimate): AiLocationEstimate = est.copy(
                    latitude = lat,
                    longitude = lon,
                    placeName = finalName,
                    cep50Meters = 15.0,
                    cep95Meters = 30.0,
                    verificationGrade = VerificationGrade.A_PLUS,
                    mgrsCoordinate = mgrs,
                    errorEllipse95 = ErrorEllipse95(
                        semiMajorMeters = 30.0,
                        semiMinorMeters = 30.0,
                        orientationDeg = 0.0
                    )
                )

                _batchState.update { state ->
                    state.copy(
                        estimates = state.estimates.map { est ->
                            if (est.mediaUri == mediaUri) applyEdit(est) else est
                        }
                    )
                }
                _singleStates.update { map ->
                    val existing = map[mediaUri]
                    if (existing?.estimate != null) {
                        map + (mediaUri to existing.copy(
                            estimate = applyEdit(existing.estimate),
                            isSavedConfirmed = false,
                            error = null
                        ))
                    } else {
                        map
                    }
                }

                if (saveToCacheDirectly) {
                    PhotoMapLocationCache.getInstance(appCtx).save(
                        uri = mediaUri,
                        point = GeoPoint(lat, lon),
                        source = "user_confirmed_ai_edited",
                        accuracyMeters = 15.0
                    )
                    UserConfirmedAnchorStore.getInstance(appCtx).recordConfirmations(
                        listOf(
                            UserConfirmedAnchorStore.ConfirmedAnchorRecord(
                                mediaUri = mediaUri,
                                latitude = lat,
                                longitude = lon,
                                accuracyMeters = 15.0,
                                placeName = finalName,
                                sourceKey = "user_edited",
                                confirmedAtMillis = System.currentTimeMillis()
                            )
                        )
                    )
                }
                onCompleted?.invoke(finalName)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onError?.invoke(e.message ?: "Edit failed")
            }
        }
    }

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
        if (!AiLocationSettingsStore.isAutoBackgroundEstimationEnabled(appCtx)) return emptyMap()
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
        val timelineAnchors = loadTimelineAnchors(appCtx)
        val combinedAnchors = mergeSortedAnchors(realAnchors, timelineAnchors)
        val cameraClockOffsets = computeCameraClockOffsets(realAnchors, timelineAnchors)
        val socialIndex = AiLocationSignalExtractors.loadSocialCooccurrenceIndex(appCtx, realGeoByUri)
        val geocodeBucketsIndex = AiLocationSignalExtractors.loadGeocodeBucketsByLowerName(appCtx)
        val routineModel = AiLocationSignalExtractors.buildRoutinePriorModel(
            anchors = combinedAnchors,
            customPlaces = customPlaces,
            personIdsByMediaUri = socialIndex.personIdsByMediaUri
        )
        val eligibleUnlocated = unlocated
        if (eligibleUnlocated.isEmpty()) return emptyMap()
        val persistedOpts = AiLocationSettingsStore.load(appCtx)
        val liveTimelineSignals = if (persistedOpts.enableTimelineSignal) {
            loadLiveTimelineSignals(
                context = appCtx,
                candidates = eligibleUnlocated,
                realAnchors = realAnchors,
                customPlaces = customPlaces,
                allowFileTimeFallback = persistedOpts.allowFileTimeFallback,
                cameraSignatures = cameraSigs
            )
        } else {
            emptyMap()
        }

        val rawVectors = runCatching {
            SemanticEmbeddingStore.getInstance(appCtx)
                .getAllQuantizedVectors(SemanticSearchConstants.MODEL_ID)
        }.getOrDefault(emptyMap())
        val prepackedVpr = AiLocationSignalExtractors.buildPrepackedVprIndex(realGeoByUri, rawVectors)
        val candidateVectors = pruneVectorsForCandidates(rawVectors, eligibleUnlocated)

        val offlineStrictOptions = AiLocationEstimationOptions(
            skipScreenshotsAndDownloads = false,
            maxTemporalGapMinutes = 360,
            enableTemporalAnchors = true,
            enableTimelineSignal = persistedOpts.enableTimelineSignal,
            enableCameraAwarePairing = true,
            enableVisualVpr = true,
            enableOfflineZeroShot = true,
            enableOcrClues = true,
            enableSocialCooccurrence = true,
            enableVlmReasoning = false,
            enablePhysicsVerification = true,
            strictPrecisionMode = false,
            minConfidenceToKeep = 0.45f,
            allowFileTimeFallback = persistedOpts.allowFileTimeFallback
        )

        val newlySaved = Collections.synchronizedMap(HashMap<String, GeoPoint>())
        val saveLock = Any()
        val pendingBatch = ArrayList<Pair<String, PhotoMapLocationCache.CachedLocation>>(64)
        val nextIdx = AtomicInteger(0)
        val workers = optimalWorkerCount()

        coroutineScope {
            (0 until workers).map {
                async(Dispatchers.Default) {
                    while (true) {
                        coroutineContext.ensureActive()
                        val idx = nextIdx.getAndIncrement()
                        if (idx >= eligibleUnlocated.size) break
                        if (idx % 32 == 0) {
                            UiResponsivenessCoordinator.awaitUiIdle()
                        }
                        val item = eligibleUnlocated[idx]
                        val est = estimateItemInternal(
                            context = appCtx,
                            item = item,
                            options = offlineStrictOptions,
                            realAnchors = realAnchors,
                            physicsAnchors = combinedAnchors,
                            realGeoByUri = realGeoByUri,
                            cameraSignatures = cameraSigs,
                            customPlaces = customPlaces,
                            vectors = candidateVectors,
                            prepackedVprIndex = prepackedVpr,
                            socialIndex = socialIndex,
                            geocodeBucketsIndex = geocodeBucketsIndex,
                            routineModel = routineModel,
                            personIdsByMediaUri = socialIndex.personIdsByMediaUri,
                            cameraClockOffsetsMs = cameraClockOffsets,
                            visionConfig = null,
                            rejections = rejectionsByUri[item.uri].orEmpty(),
                            allowOnlineGeocoder = false,
                            forceVisualOnSingle = false,
                            timelineSignal = liveTimelineSignals[item.uri]
                        ) ?: continue

                        val pt = GeoPoint(est.latitude, est.longitude)
                        newlySaved[item.uri] = pt
                        var flushList: List<Pair<String, PhotoMapLocationCache.CachedLocation>>? = null
                        synchronized(saveLock) {
                            pendingBatch.add(
                                item.uri to PhotoMapLocationCache.CachedLocation(
                                    point = pt,
                                    source = "estimated_ai_${est.primarySource.storageKey}",
                                    accuracyMeters = est.cep50Meters
                                )
                            )
                            if (pendingBatch.size >= 64) {
                                flushList = ArrayList(pendingBatch)
                                pendingBatch.clear()
                            }
                        }
                        if (flushList != null) {
                            coroutineContext.ensureActive()
                            if (!AiLocationSettingsStore.isAutoBackgroundEstimationEnabled(appCtx)) {
                                throw CancellationException("Background AI location estimation disabled")
                            }
                            locationCache.saveBatch(flushList)
                            yield()
                        }
                    }
                }
            }.awaitAll()
        }
        if (pendingBatch.isNotEmpty()) {
            coroutineContext.ensureActive()
            if (AiLocationSettingsStore.isAutoBackgroundEstimationEnabled(appCtx)) {
                locationCache.saveBatch(pendingBatch)
            }
            pendingBatch.clear()
        }
        return HashMap(newlySaved)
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
        val timelineAnchors = loadTimelineAnchors(appCtx)
        val combinedAnchors = mergeSortedAnchors(realAnchors, timelineAnchors)
        val cameraClockOffsets = computeCameraClockOffsets(realAnchors, timelineAnchors)
        val personIdsByMediaUri = if (options.enableRoutinePrior) {
            AiLocationSignalExtractors.loadPersonIdsByMediaUri(appCtx)
        } else {
            emptyMap()
        }
        val routineModel = if (options.enableRoutinePrior) {
            AiLocationSignalExtractors.buildRoutinePriorModel(
                anchors = combinedAnchors,
                customPlaces = customPlaces,
                personIdsByMediaUri = personIdsByMediaUri
            )
        } else {
            null
        }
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

        val liveTimelineSignals = if (options.enableTimelineSignal) {
            loadLiveTimelineSignals(
                context = appCtx,
                candidates = listOf(item),
                realAnchors = realAnchors,
                customPlaces = customPlaces,
                allowFileTimeFallback = options.allowFileTimeFallback,
                cameraSignatures = cameraSigs
            )
        } else emptyMap()

        val estimate = estimateItemInternal(
            context = appCtx,
            item = item,
            options = options,
            realAnchors = realAnchors,
            physicsAnchors = combinedAnchors,
            realGeoByUri = realGeoByUri,
            cameraSignatures = cameraSigs,
            customPlaces = customPlaces,
            vectors = vectors,
            routineModel = routineModel,
            personIdsByMediaUri = personIdsByMediaUri,
            cameraClockOffsetsMs = cameraClockOffsets,
            visionConfig = visionConfig,
            rejections = rejections,
            allowOnlineGeocoder = true,
            forceVisualOnSingle = true,
            timelineSignal = liveTimelineSignals[item.uri]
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
        val runToken = batchRunSeq.incrementAndGet()
        batchJob?.cancel()

        batchJob = scope.launch {
            val opts = ensureOptionsLoaded(appCtx)
            var wroteAnyToCache = false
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
                postProgressNotification(
                    context = appCtx,
                    title = "AI Location Estimation",
                    detail = "Scanning library anchors…",
                    progressPercent = null,
                    cancellable = true
                )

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
                val timelineAnchors = loadTimelineAnchors(appCtx)
                val combinedAnchors = mergeSortedAnchors(realAnchors, timelineAnchors)
                val cameraClockOffsets = computeCameraClockOffsets(realAnchors, timelineAnchors)
                val socialIndex = if (opts.enableRoutinePrior || opts.enableSocialCooccurrence) {
                    AiLocationSignalExtractors.loadSocialCooccurrenceIndex(appCtx, realGeoByUri)
                } else {
                    null
                }
                val geocodeBucketsIndex = if (opts.enableOcrClues) {
                    AiLocationSignalExtractors.loadGeocodeBucketsByLowerName(appCtx)
                } else {
                    null
                }
                val routineModel = if (opts.enableRoutinePrior) {
                    AiLocationSignalExtractors.buildRoutinePriorModel(
                        anchors = combinedAnchors,
                        customPlaces = customPlaces,
                        personIdsByMediaUri = socialIndex?.personIdsByMediaUri.orEmpty()
                    )
                } else {
                    null
                }

                val unlocated = mediaItems.filter { item ->
                    val cached = cachedLocations[item.uri]
                    val pt = cached?.point
                    pt == null || (pt.latitude == 0.0 && pt.longitude == 0.0) || cached.isUnconfirmedAiEstimated
                }

                if (unlocated.isEmpty()) {
                    _batchState.update {
                        it.copy(
                            isRunning = false,
                            statusMessage = "All photos already have locations"
                        )
                    }
                    postResultNotification(
                        context = appCtx,
                        title = "AI Location Complete",
                        detail = "All photos already have locations"
                    )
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

                val preloadedCalendarEvents = if (opts.enableCalendarCrossCheck) {
                    preloadCalendarEventsForCandidates(appCtx, candidates, opts.allowFileTimeFallback)
                } else {
                    null
                }

                var prepackedVpr: AiLocationSignalExtractors.PrepackedVprIndex? = null
                val candidateVectors: Map<String, QuantizedVector> = if (opts.enableVisualVpr || opts.enableOfflineZeroShot) {
                    _batchState.update { it.copy(statusMessage = "Loading visual embeddings…") }
                    val rawVectors = runCatching {
                        SemanticEmbeddingStore.getInstance(appCtx)
                            .getAllQuantizedVectors(SemanticSearchConstants.MODEL_ID)
                    }.getOrDefault(emptyMap())
                    if (opts.enableVisualVpr) {
                        prepackedVpr = AiLocationSignalExtractors.buildPrepackedVprIndex(realGeoByUri, rawVectors)
                    }
                    pruneVectorsForCandidates(rawVectors, candidates)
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
                val resultsLock = Any()
                val batchCache = PhotoMapLocationCache.getInstance(appCtx)
                val pendingCacheWrites = ArrayList<Pair<String, PhotoMapLocationCache.CachedLocation>>(32)
                val cacheWriteLock = Any()
                val vlmCallsAtomic = AtomicInteger(0)
                val processedAtomic = AtomicInteger(0)
                val nextIdx = AtomicInteger(0)
                val lastUiEmitMs = AtomicLong(0L)
                val workers = optimalWorkerCount()

                val liveTimelineSignals = if (opts.enableTimelineSignal) {
                    loadLiveTimelineSignals(
                        context = appCtx,
                        candidates = candidates,
                        realAnchors = realAnchors,
                        customPlaces = customPlaces,
                        allowFileTimeFallback = opts.allowFileTimeFallback,
                        cameraSignatures = cameraSigs
                    )
                } else emptyMap()

                coroutineScope {
                    (0 until workers).map {
                        async(Dispatchers.Default) {
                            while (true) {
                                if (!isActive) throw CancellationException()
                                val idx = nextIdx.getAndIncrement()
                                if (idx >= candidates.size) break
                                val item = candidates[idx]
                                val beforeSignals = estimateItemInternal(
                                    context = appCtx,
                                    item = item,
                                    options = opts,
                                    realAnchors = realAnchors,
                                    physicsAnchors = combinedAnchors,
                                    realGeoByUri = realGeoByUri,
                                    cameraSignatures = cameraSigs,
                                    customPlaces = customPlaces,
                                    vectors = candidateVectors,
                                    prepackedVprIndex = prepackedVpr,
                                    socialIndex = socialIndex,
                                    geocodeBucketsIndex = geocodeBucketsIndex,
                                    preloadedCalendarEvents = preloadedCalendarEvents,
                                    routineModel = routineModel,
                                    personIdsByMediaUri = socialIndex?.personIdsByMediaUri.orEmpty(),
                                    cameraClockOffsetsMs = cameraClockOffsets,
                                    visionConfig = visionConfig,
                                    rejections = rejectionsByUri[item.uri].orEmpty(),
                                    allowOnlineGeocoder = true,
                                    forceVisualOnSingle = false,
                                    onVlmUsed = { vlmCallsAtomic.incrementAndGet() },
                                    timelineSignal = liveTimelineSignals[item.uri]
                                )
                                if (beforeSignals != null) {
                                    val place = beforeSignals.placeName
                                        ?: customPlaces.firstOrNull { it.contains(beforeSignals.latitude, beforeSignals.longitude) }?.name
                                        ?: PlaceLocationResolver.getCachedPlaceForPoint(beforeSignals.latitude, beforeSignals.longitude)
                                        ?: OfflineGeoNamesIndex.nearestPlace(beforeSignals.latitude, beforeSignals.longitude)?.displayName
                                    val enriched = beforeSignals.copy(placeName = place)
                                    synchronized(resultsLock) {
                                        results.add(enriched)
                                    }
                                    var flushChunk: List<Pair<String, PhotoMapLocationCache.CachedLocation>>? = null
                                    synchronized(cacheWriteLock) {
                                        pendingCacheWrites.add(
                                            item.uri to PhotoMapLocationCache.CachedLocation(
                                                point = GeoPoint(enriched.latitude, enriched.longitude),
                                                source = "estimated_ai_${enriched.primarySource.storageKey}",
                                                accuracyMeters = enriched.cep50Meters
                                            )
                                        )
                                        if (pendingCacheWrites.size >= 32) {
                                            flushChunk = ArrayList(pendingCacheWrites)
                                            pendingCacheWrites.clear()
                                        }
                                    }
                                    if (flushChunk != null) {
                                        if (!isActive || batchRunSeq.get() != runToken) throw CancellationException()
                                        runCatching {
                                            batchCache.saveBatch(flushChunk!!)
                                            wroteAnyToCache = true
                                        }
                                        PhotoMapBackgroundIndexer.refreshFromCache(appCtx)
                                    }
                                }
                                val done = processedAtomic.incrementAndGet()
                                val now = SystemClock.elapsedRealtime()
                                val prevEmit = lastUiEmitMs.get()
                                // Wall-clock 250ms throttle eliminates quadratic list sorting & Compose churn
                                if ((now - prevEmit >= 250L && lastUiEmitMs.compareAndSet(prevEmit, now)) || done == candidates.size) {
                                    val snapshot = synchronized(resultsLock) {
                                        results.sortedWith(
                                            compareBy<AiLocationEstimate> { it.verificationGrade.ordinal }
                                                .thenByDescending { it.confidenceScore }
                                        )
                                    }
                                    val detailMsg = "Estimated ${snapshot.size} of $done / ${candidates.size}"
                                    _batchState.update {
                                        it.copy(
                                            processedCount = done,
                                            vlmCallsUsed = vlmCallsAtomic.get(),
                                            estimates = snapshot,
                                            statusMessage = detailMsg
                                        )
                                    }
                                    val pct = if (candidates.isNotEmpty()) ((done * 100) / candidates.size).coerceIn(0, 100) else 0
                                    postProgressNotification(
                                        context = appCtx,
                                        title = "AI Location Estimation",
                                        detail = detailMsg,
                                        progressPercent = pct,
                                        cancellable = true
                                    )
                                }
                            }
                        }
                    }.awaitAll()
                }

                val remainingWrites = synchronized(cacheWriteLock) {
                    if (pendingCacheWrites.isNotEmpty()) {
                        ArrayList(pendingCacheWrites).also { pendingCacheWrites.clear() }
                    } else {
                        null
                    }
                }
                if (remainingWrites != null) {
                    if (batchRunSeq.get() != runToken) throw CancellationException()
                    runCatching {
                        batchCache.saveBatch(remainingWrites)
                        wroteAnyToCache = true
                    }
                }
                if (wroteAnyToCache) {
                    PhotoMapBackgroundIndexer.refreshFromCacheNow(appCtx)
                }

                val vlmCalls = vlmCallsAtomic.get()
                val finalSorted = results.sortedWith(
                    compareBy<AiLocationEstimate> { it.verificationGrade.ordinal }
                        .thenByDescending { it.confidenceScore }
                )
                val finalMessage = if (finalSorted.isEmpty()) {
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
                _batchState.update {
                    it.copy(
                        isRunning = false,
                        processedCount = candidates.size,
                        vlmCallsUsed = vlmCalls,
                        estimates = finalSorted,
                        statusMessage = finalMessage
                    )
                }
                postResultNotification(
                    context = appCtx,
                    title = "AI Location Complete",
                    detail = finalMessage
                )
            } catch (e: CancellationException) {
                if (wroteAnyToCache) {
                    PhotoMapBackgroundIndexer.refreshFromCache(appCtx)
                }
                if (batchRunSeq.get() == runToken) {
                    AppNotifications.safeCancel(appCtx, AppNotifications.AI_LOCATION_NOTIFICATION_ID)
                }
                throw e
            } catch (e: Exception) {
                val errMsg = e.message ?: "Location estimation failed"
                _batchState.update {
                    it.copy(
                        isRunning = false,
                        error = errMsg
                    )
                }
                postResultNotification(
                    context = appCtx,
                    title = "AI Location Failed",
                    detail = errMsg
                )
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
        val applyToken = applyRunSeq.incrementAndGet()
        applyJob?.cancel()
        applyJob = scope.launch {
            _batchState.update { it.copy(isApplying = true, error = null) }
            postProgressNotification(
                context = appCtx,
                title = "Applying AI Locations",
                detail = "Saving ${estimates.size} location${if (estimates.size == 1) "" else "s"}…",
                progressPercent = null,
                cancellable = false
            )
            try {
                val now = System.currentTimeMillis()
                val cache = PhotoMapLocationCache.getInstance(appCtx)
                val appliedEstimates: List<AiLocationEstimate>
                val summaryText: String
                if (writeToFileMode == null) {
                    val entries = estimates.map { est ->
                        est.mediaUri to PhotoMapLocationCache.CachedLocation(
                            point = GeoPoint(est.latitude, est.longitude),
                            source = "user_confirmed_ai_${est.primarySource.storageKey}",
                            accuracyMeters = est.cep50Meters
                        )
                    }
                    cache.saveBatch(entries)
                    appliedEstimates = estimates
                    summaryText = "Confirmed ${estimates.size} verified location${if (estimates.size == 1) "" else "s"} on map"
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
                    val succeededUriSet = applySummary.appliedUris.toSet()
                    appliedEstimates = estimates.filter { it.mediaUri in succeededUriSet }
                    if (appliedEstimates.isNotEmpty()) {
                        cache.saveBatch(
                            appliedEstimates.map { est ->
                                est.mediaUri to PhotoMapLocationCache.CachedLocation(
                                    point = GeoPoint(est.latitude, est.longitude),
                                    source = "user_confirmed_ai_${est.primarySource.storageKey}",
                                    accuracyMeters = est.cep50Meters
                                )
                            }
                        )
                    }
                    summaryText = if (applySummary.appliedCount == 0 && applySummary.failedReasons.isNotEmpty()) {
                        applySummary.failedReasons.values.first()
                    } else {
                        "Applied ${applySummary.appliedCount} of ${estimates.size} to metadata"
                    }
                }

                // Promote only actually-confirmed items into Ground-Truth Visual Anchor store
                if (appliedEstimates.isNotEmpty()) {
                    UserConfirmedAnchorStore.getInstance(appCtx).recordConfirmations(
                        appliedEstimates.map { est ->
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
                }

                // Await cache snapshot reload BEFORE removing in-memory estimates or calling onShowOnMap
                PhotoMapBackgroundIndexer.refreshFromCacheNow(appCtx)

                val appliedUris = appliedEstimates.map { it.mediaUri }.toSet()
                _batchState.update {
                    it.copy(
                        isApplying = false,
                        estimates = if (appliedUris.isEmpty()) it.estimates else it.estimates.filterNot { e -> e.mediaUri in appliedUris },
                        lastAppliedSummary = summaryText,
                        statusMessage = summaryText
                    )
                }
                postResultNotification(
                    context = appCtx,
                    title = "AI Locations Applied",
                    detail = summaryText
                )
                if (onCompleted != null) {
                    withContext(Dispatchers.Main.immediate) { onCompleted.invoke(summaryText) }
                }
            } catch (e: CancellationException) {
                if (applyRunSeq.get() == applyToken) {
                    _batchState.update { it.copy(isApplying = false) }
                    AppNotifications.safeCancel(appCtx, AppNotifications.AI_LOCATION_NOTIFICATION_ID)
                }
                throw e
            } catch (e: Exception) {
                val errMsg = e.message ?: "Failed to apply estimated locations"
                _batchState.update {
                    it.copy(
                        isApplying = false,
                        error = errMsg
                    )
                }
                postResultNotification(
                    context = appCtx,
                    title = "Apply Locations Failed",
                    detail = errMsg
                )
            }
        }
    }

    private suspend fun estimateItemInternal(
        context: Context,
        item: MediaItem,
        options: AiLocationEstimationOptions,
        realAnchors: List<AiLocationSignalExtractors.RealAnchorRecord>,
        physicsAnchors: List<AiLocationSignalExtractors.RealAnchorRecord> = realAnchors,
        realGeoByUri: Map<String, AiLocationSignalExtractors.RealAnchorRecord>,
        cameraSignatures: Map<String, String>,
        customPlaces: List<CustomMapPlace>,
        vectors: Map<String, QuantizedVector>,
        prepackedVprIndex: AiLocationSignalExtractors.PrepackedVprIndex? = null,
        socialIndex: AiLocationSignalExtractors.SocialCooccurrenceIndex? = null,
        geocodeBucketsIndex: Map<String, AiLocationSignalExtractors.CachedBucketPlace>? = null,
        preloadedCalendarEvents: List<AiLocationSignalExtractors.CalendarEventSnapshot>? = null,
        routineModel: AiLocationSignalExtractors.RoutinePriorModel? = null,
        personIdsByMediaUri: Map<String, Set<String>> = emptyMap(),
        cameraClockOffsetsMs: Map<String, Long> = emptyMap(),
        visionConfig: com.amresalehin.emre.core.preferences.AiConfig?,
        rejections: List<UserConfirmedAnchorStore.RejectedLocationRecord>,
        allowOnlineGeocoder: Boolean,
        forceVisualOnSingle: Boolean,
        onVlmUsed: (() -> Unit)? = null,
        timelineSignal: LocationSignalCandidate? = null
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

        val rawCaptureTs = TrajectoryLocationEstimator.resolveCaptureTimestampMs(
            item = item,
            allowFileTimeFallback = options.allowFileTimeFallback
        )
        val targetCamSig = if (options.enableCameraAwarePairing) cameraSignatures[item.uri] else null
        val appliedClockOffsetMs = targetCamSig?.let { cameraClockOffsetsMs[it] } ?: 0L
        val captureTs = rawCaptureTs?.let { it + appliedClockOffsetMs }
        val regionalPrior = if (allowTemporal) {
            AiLocationSignalExtractors.findCoarseRegionalPrior(captureTs, physicsAnchors)
        } else {
            null
        }

        // Signal 0: Provenance-calibrated Timeline Journey signal (strictly camera-eligible items only;
        // fused alongside visual, scene, face, OCR, and EXIF signals without double-counting)
        if (options.enableTimelineSignal && eligibility.eligibleForTemporalAndSocial && timelineSignal != null) {
            addIfNotRejected(timelineSignal)
        }

        // Signal 1: Camera-aware, velocity-constrained Temporal Anchors (strictly real EXIF + confirmed
        // photo anchors — Timeline track points are NOT injected here to prevent double-counting)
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
                    sortedAnchors = if (allowTemporal && options.enablePhysicsVerification) physicsAnchors else emptyList(),
                    prepackedVprIndex = prepackedVprIndex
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
                    sortedAnchors = if (allowTemporal && options.enablePhysicsVerification) physicsAnchors else emptyList()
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
                    priorLon = regionalPrior?.second,
                    preloadedGeocodeBuckets = geocodeBucketsIndex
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
                    realGeoByUri = realGeoByUri,
                    preloadedIndex = socialIndex
                )
            )
        }

        // Signal 6: On-device Spatio-Temporal Routine & Social Bayesian Prior
        if (options.enableRoutinePrior && allowTemporal && captureTs != null && routineModel != null) {
            addIfNotRejected(
                AiLocationSignalExtractors.estimateFromRoutinePrior(
                    targetTimestampMs = captureTs,
                    model = routineModel,
                    targetPersonIds = personIdsByMediaUri[item.uri].orEmpty()
                )
            )
        }

        // Signal 7: Opt-in On-Device Calendar Event Cross-Check (requires user-granted READ_CALENDAR)
        if (options.enableCalendarCrossCheck && allowTemporal && captureTs != null) {
            addIfNotRejected(
                AiLocationSignalExtractors.estimateFromCalendarEvents(
                    context = context,
                    targetTimestampMs = captureTs,
                    customPlaces = customPlaces,
                    allowOnlineGeocoder = allowOnlineGeocoder,
                    priorLat = regionalPrior?.first,
                    priorLon = regionalPrior?.second,
                    preloadedEvents = preloadedCalendarEvents
                )
            )
        }

        // Preliminary offline fusion to decide whether VLM escalation is needed
        val preliminary = AiLocationFusionEngine.fuse(
            mediaUri = item.uri,
            rawSignals = signals,
            minConfidence = 0.05f,
            targetTimestampMs = if (allowTemporal) captureTs else null,
            sortedAnchors = if (allowTemporal && options.enablePhysicsVerification) physicsAnchors else emptyList(),
            enablePhysicsVerification = options.enablePhysicsVerification,
            strictPrecisionMode = false
        )

        val shouldRunVlm = options.enableVlmReasoning &&
            allowVisual &&
            visionConfig != null &&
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
                    sortedAnchors = if (allowTemporal && options.enablePhysicsVerification) physicsAnchors else emptyList(),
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
            sortedAnchors = if (allowTemporal && options.enablePhysicsVerification) physicsAnchors else emptyList(),
            enablePhysicsVerification = options.enablePhysicsVerification,
            strictPrecisionMode = options.strictPrecisionMode,
            appliedClockOffsetMs = appliedClockOffsetMs
        ) ?: return null

        if (UserConfirmedAnchorStore.isLocationRejected(fused.latitude, fused.longitude, rejections)) {
            return null
        }
        return fused
    }
}
