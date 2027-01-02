package com.amresalehin.emre.gallery.map

import android.content.Context
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.search.PlaceLocationResolver
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import org.osmdroid.util.GeoPoint
import com.amresalehin.emre.core.ui.UiResponsivenessCoordinator

data class MapBackgroundIndexSnapshot(
    val cachedLocations: Map<String, GeoPoint> = emptyMap(),
    val aiEstimatedLocations: Map<String, GeoPoint> = emptyMap(),
    val isIndexing: Boolean = false,
    val scanProgress: Int = 0,
    val scanTotal: Int = 0,
    val aiEstimatedCount: Int = 0,
    val version: Long = 0L
)

/**
 * Process-scoped background GPS indexer so map location indexing runs continuously
 * in the background even when the Map screen is not open.
 *
 * Stage 1: Extracts real EXIF/video GPS coordinates into [PhotoMapLocationCache].
 * Stage 2: Runs strictly offline, Grade A/A+ verified AI location estimation on remaining
 *          unlocated camera photos (zero cloud/VLM calls, yields to UI idle).
 */
object PhotoMapBackgroundIndexer {
    private val scope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + UiResponsivenessCoordinator.backgroundIndexingDispatcher
    )
    private val lock = Any()
    private var indexingJob: Job? = null
    private var lastSubmittedCount = -1
    private var lastSubmittedFirstUri: String? = null
    private var lastCompletedCount = -1
    private var lastCompletedFirstUri: String? = null

    private val _snapshot = MutableStateFlow(MapBackgroundIndexSnapshot())
    val snapshot: StateFlow<MapBackgroundIndexSnapshot> = _snapshot.asStateFlow()

    fun cancelIndexing() {
        synchronized(lock) {
            indexingJob?.cancel()
            indexingJob = null
            _snapshot.update { prev ->
                if (prev.isIndexing) prev.copy(isIndexing = false, version = prev.version + 1L) else prev
            }
        }
    }

    suspend fun cancelIndexingAndJoin() {
        val jobToJoin: Job? = synchronized(lock) {
            val active = indexingJob
            indexingJob = null
            _snapshot.update { prev ->
                if (prev.isIndexing) prev.copy(isIndexing = false, version = prev.version + 1L) else prev
            }
            active
        }
        jobToJoin?.cancelAndJoin()
    }

    fun resetForRestore() {
        synchronized(lock) {
            indexingJob?.cancel()
            indexingJob = null
            lastSubmittedCount = -1
            lastSubmittedFirstUri = null
            lastCompletedCount = -1
            lastCompletedFirstUri = null
            _snapshot.update { prev ->
                MapBackgroundIndexSnapshot(version = prev.version + 1L)
            }
        }
    }

    suspend fun refreshFromCacheNow(context: Context) {
        val appContext = context.applicationContext
        kotlinx.coroutines.withContext(UiResponsivenessCoordinator.backgroundIndexingDispatcher) {
            val cached = runCatching {
                PhotoMapLocationCache.getInstance(appContext).loadAll()
            }.getOrDefault(emptyMap())
            val locatedMap = HashMap<String, GeoPoint>(cached.size)
            val aiMap = HashMap<String, GeoPoint>()
            var unconfirmedAiCount = 0
            for ((uri, entry) in cached) {
                entry.point?.let { pt ->
                    locatedMap[uri] = pt
                    if (entry.isUnconfirmedAiEstimated) unconfirmedAiCount++
                    if (entry.isAiEstimated) aiMap[uri] = pt
                }
            }
            _snapshot.update { prev ->
                prev.copy(
                    cachedLocations = locatedMap,
                    aiEstimatedLocations = aiMap,
                    aiEstimatedCount = unconfirmedAiCount,
                    version = prev.version + 1L
                )
            }
        }
    }

    fun refreshFromCache(context: Context) {
        val appContext = context.applicationContext
        scope.launch {
            refreshFromCacheNow(appContext)
        }
    }

    fun ensureIndexing(
        context: Context,
        media: List<MediaItem>,
        forceRescan: Boolean = false
    ) {
        if (media.isEmpty()) return
        val appContext = context.applicationContext
        val firstUri = media.firstOrNull()?.uri
        var shouldJustRefresh = false
        synchronized(lock) {
            if (!forceRescan &&
                media.size == lastSubmittedCount &&
                firstUri == lastSubmittedFirstUri &&
                indexingJob?.isActive == true
            ) {
                return
            }
            if (!forceRescan &&
                media.size == lastCompletedCount &&
                firstUri == lastCompletedFirstUri
            ) {
                shouldJustRefresh = true
            } else {
                if (forceRescan) {
                    lastCompletedCount = -1
                    lastCompletedFirstUri = null
                }
                lastSubmittedCount = media.size
                lastSubmittedFirstUri = firstUri
                indexingJob?.cancel()
            }
        }
        if (shouldJustRefresh) {
            refreshFromCache(appContext)
            return
        }
        synchronized(lock) {
            indexingJob = scope.launch {
                runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND) }
                val locationCache = PhotoMapLocationCache.getInstance(appContext)
                if (forceRescan) {
                    locationCache.clearAll()
                    PlaceLocationResolver.clearInMemoryCache()
                }
                val hasLocationPermission = locationCache.prepareForMediaLocationPermission(appContext)
                val cached = locationCache.loadAll()
                val locatedMap = HashMap<String, GeoPoint>(cached.size)
                val aiEstimatedMap = HashMap<String, GeoPoint>()
                var existingAiCount = 0
                for ((uri, entry) in cached) {
                    entry.point?.let {
                        locatedMap[uri] = it
                        if (entry.isUnconfirmedAiEstimated) existingAiCount++
                        if (entry.isAiEstimated) aiEstimatedMap[uri] = it
                    }
                }
                val containsContentUris = media.any {
                    android.net.Uri.parse(it.uri).scheme == android.content.ContentResolver.SCHEME_CONTENT
                }
                if (!hasLocationPermission && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q && containsContentUris) {
                    // Never cache redacted Android 10+ EXIF reads as "no GPS" while permission is denied.
                    _snapshot.update { prev ->
                        prev.copy(
                            cachedLocations = HashMap(locatedMap),
                            aiEstimatedLocations = HashMap(aiEstimatedMap),
                            isIndexing = false,
                            scanProgress = 0,
                            scanTotal = 0,
                            aiEstimatedCount = existingAiCount,
                            version = prev.version + 1L
                        )
                    }
                    return@launch
                }
                val uncachedItems = if (forceRescan) media else media.filterNot { cached.containsKey(it.uri) }
                ensureActive()
                _snapshot.update { prev ->
                    prev.copy(
                        cachedLocations = HashMap(locatedMap),
                        isIndexing = uncachedItems.isNotEmpty(),
                        scanProgress = 0,
                        scanTotal = uncachedItems.size,
                        aiEstimatedCount = existingAiCount,
                        version = prev.version + 1L
                    )
                }

                if (uncachedItems.isNotEmpty()) {
                    var scanned = 0
                    val chunkSize = 64
                    val workerCount = 4
                    for (chunk in uncachedItems.chunked(chunkSize)) {
                        ensureActive()
                        // Yield once per chunk rather than stalling on every individual file.
                        UiResponsivenessCoordinator.awaitUiIdle()
                        val subChunkSize = ((chunk.size + workerCount - 1) / workerCount).coerceAtLeast(1)
                        val extracted = coroutineScope {
                            chunk.chunked(subChunkSize).map { subChunk ->
                                async(UiResponsivenessCoordinator.backgroundIndexingDispatcher) {
                                    runCatching {
                                        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
                                    }
                                    subChunk.map { item ->
                                        ensureActive()
                                        item.uri to PhotoMapLocationCache.extractLocationWithMeta(
                                            appContext,
                                            item.uri,
                                            isVideo = item.isVideo
                                        )
                                    }
                                }
                            }.awaitAll().flatten()
                        }
                        // Commit all 64 extracted results in a single SQLite transaction.
                        locationCache.saveBatch(extracted)
                        for ((uri, loc) in extracted) {
                            if (loc?.point != null) {
                                locatedMap[uri] = loc.point
                            }
                        }
                        scanned += chunk.size
                        ensureActive()
                        val copyMap = HashMap(locatedMap)
                        val currentScanned = scanned
                        _snapshot.update { prev ->
                            prev.copy(
                                cachedLocations = copyMap,
                                aiEstimatedLocations = HashMap(aiEstimatedMap),
                                isIndexing = currentScanned < uncachedItems.size,
                                scanProgress = currentScanned,
                                scanTotal = uncachedItems.size,
                                aiEstimatedCount = existingAiCount,
                                version = prev.version + 1L
                            )
                        }
                        yield()
                    }
                }

                // Stage 2: Strictly offline, Grade A/A+ verified AI location estimation pass
                // Skipped when automatic background AI estimation has been disabled (e.g. after user clear/reset).
                ensureActive()
                val newlyEstimated = if (AiLocationSettingsStore.isAutoBackgroundEstimationEnabled(appContext)) {
                    runCatching {
                        AiLocationEstimationManager.runBackgroundOfflineEstimationStage(
                            context = appContext,
                            mediaItems = media,
                            locationCache = locationCache
                        )
                    }.getOrDefault(emptyMap())
                } else {
                    emptyMap()
                }

                if (newlyEstimated.isNotEmpty()) {
                    for ((uri, pt) in newlyEstimated) {
                        locatedMap[uri] = pt
                        aiEstimatedMap[uri] = pt
                    }
                    existingAiCount += newlyEstimated.size
                }

                ensureActive()
                synchronized(lock) {
                    lastCompletedCount = media.size
                    lastCompletedFirstUri = firstUri
                }
                _snapshot.update { prev ->
                    prev.copy(
                        cachedLocations = HashMap(locatedMap),
                        aiEstimatedLocations = HashMap(aiEstimatedMap),
                        isIndexing = false,
                        scanProgress = uncachedItems.size,
                        scanTotal = uncachedItems.size,
                        aiEstimatedCount = existingAiCount,
                        version = prev.version + 1L
                    )
                }
            }
        }
    }
}
