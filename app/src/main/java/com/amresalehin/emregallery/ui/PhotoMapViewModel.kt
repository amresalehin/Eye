package com.amresalehin.emregallery.ui

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.amresalehin.emregallery.data.CustomMapPlace
import com.amresalehin.emregallery.data.CustomPlaceShape
import com.amresalehin.emregallery.data.CustomPlaceStore
import com.amresalehin.emregallery.data.PlaceVertex
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.data.PhotoMapLocationCache
import com.amresalehin.emregallery.data.PlaceLocationResolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * ViewModel managing the photo GPS indexing, location cache, reverse-geocoded places,
 * and UI state for the Photo Map screen.
 */
data class MapBackgroundIndexSnapshot(
    val cachedLocations: Map<String, GeoPoint> = emptyMap(),
    val isIndexing: Boolean = false,
    val scanProgress: Int = 0,
    val scanTotal: Int = 0,
    val version: Long = 0L
)

/**
 * Process-scoped background GPS indexer so map location indexing runs continuously
 * in the background even when the Map screen is not open.
 */
object PhotoMapBackgroundIndexer {
    private val scope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + UiResponsivenessCoordinator.backgroundIndexingDispatcher
    )
    private val lock = Any()
    private var indexingJob: Job? = null
    private var lastSubmittedCount = -1
    private var lastSubmittedFirstUri: String? = null

    private val _snapshot = MutableStateFlow(MapBackgroundIndexSnapshot())
    val snapshot: StateFlow<MapBackgroundIndexSnapshot> = _snapshot.asStateFlow()

    fun resetForRestore() {
        synchronized(lock) {
            indexingJob?.cancel()
            indexingJob = null
            lastSubmittedCount = -1
            lastSubmittedFirstUri = null
            _snapshot.update { prev ->
                MapBackgroundIndexSnapshot(version = prev.version + 1L)
            }
        }
    }

    fun ensureIndexing(
        context: Context,
        media: List<MediaItem>,
        forceRescan: Boolean = false
    ) {
        if (media.isEmpty()) return
        val appContext = context.applicationContext
        synchronized(lock) {
            if (!forceRescan &&
                indexingJob?.isActive == true &&
                media.size == lastSubmittedCount &&
                media.firstOrNull()?.uri == lastSubmittedFirstUri
            ) {
                return
            }
            lastSubmittedCount = media.size
            lastSubmittedFirstUri = media.firstOrNull()?.uri
            indexingJob?.cancel()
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
                for ((uri, entry) in cached) {
                    entry.point?.let { locatedMap[uri] = it }
                }
                val containsContentUris = media.any {
                    android.net.Uri.parse(it.uri).scheme == android.content.ContentResolver.SCHEME_CONTENT
                }
                if (!hasLocationPermission && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q && containsContentUris) {
                    // Never cache redacted Android 10+ EXIF reads as "no GPS" while permission is denied.
                    _snapshot.update { prev ->
                        prev.copy(
                            cachedLocations = HashMap(locatedMap),
                            isIndexing = false,
                            scanProgress = 0,
                            scanTotal = 0,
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
                        version = prev.version + 1L
                    )
                }
                if (uncachedItems.isEmpty()) return@launch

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
                            isIndexing = currentScanned < uncachedItems.size,
                            scanProgress = currentScanned,
                            scanTotal = uncachedItems.size,
                            version = prev.version + 1L
                        )
                    }
                    yield()
                }
                ensureActive()
                _snapshot.update { prev ->
                    prev.copy(
                        cachedLocations = HashMap(locatedMap),
                        isIndexing = false,
                        scanProgress = uncachedItems.size,
                        scanTotal = uncachedItems.size,
                        version = prev.version + 1L
                    )
                }
            }
        }
    }
}

class PhotoMapViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val locationCache get() = PhotoMapLocationCache.getInstance(appContext)
    private val placeNameCache = ConcurrentHashMap<String, String>()
    private var observeJob: Job? = null
    private var geocodePlacesJob: Job? = null
    private var customPlaceMembershipJob: Job? = null
    private var currentMedia: List<MediaItem> = emptyList()
    private var lastObservedMediaLocationPermission: Boolean? = null
    private val deletedPlacesUndoStack = ArrayDeque<CustomMapPlace>()

    private val customPlaceStore = CustomPlaceStore.getInstance(appContext)
    private val _uiState = MutableStateFlow(PhotoMapUiState(customPlaces = customPlaceStore.getPlaces()))
    val uiState: StateFlow<PhotoMapUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            customPlaceStore.places.collect { places ->
                _uiState.update { state ->
                    val stillValidFocus = state.focusedCustomPlaceId?.takeIf { id -> places.any { it.id == id } }
                    val stillValidAlbum = state.activePlaceAlbumId?.takeIf { id -> places.any { it.id == id } }
                    state.copy(
                        customPlaces = places,
                        focusedCustomPlaceId = stillValidFocus,
                        activePlaceAlbumId = stillValidAlbum
                    )
                }
                refreshCustomPlaceItems()
            }
        }
        viewModelScope.launch {
            com.amresalehin.emregallery.backup.BackupRestoreEvents.restoreCompleted.collect {
                placeNameCache.clear()
                PlaceLocationResolver.clearInMemoryCache()
                customPlaceStore.reloadFromDisk()
                if (currentMedia.isNotEmpty()) {
                    loadAndScanMedia(currentMedia, forceRescan = false)
                } else {
                    _uiState.update { it.copy(locatedMedia = emptyList(), geocodedPlaces = emptyList()) }
                    refreshCustomPlaceItems()
                }
            }
        }
    }

    /**
     * Recomputes custom place membership counts off the main thread whenever media, filters,
     * or custom places change — never on map pan/zoom [visibleBounds] updates.
     */
    private fun refreshCustomPlaceItems() {
        customPlaceMembershipJob?.cancel()
        val snap = _uiState.value
        val places = snap.customPlaces
        val filtered = snap.filteredLocatedMedia
        customPlaceMembershipJob = viewModelScope.launch(Dispatchers.Default) {
            val computed = computeCustomPlaceItems(places, filtered)
            _uiState.update { it.copy(precomputedCustomPlaceItems = computed) }
        }
    }

    suspend fun getLocationForMedia(context: Context, item: MediaItem): GeoPoint? {
        return withContext(Dispatchers.IO) {
            val cached = locationCache.loadAll()[item.uri]?.point
            if (cached != null) return@withContext cached
            val extracted = PhotoMapLocationCache.extractLocation(context, item.uri, isVideo = item.isVideo)
            if (extracted != null) {
                locationCache.save(item.uri, extracted)
            }
            extracted
        }
    }

    /**
     * Resolves a human-readable place name for a selected map coordinate,
     * preferring matching user-defined custom places first.
     */
    suspend fun getPlaceName(point: GeoPoint): String? = withContext(Dispatchers.IO) {
        customPlaceStore.findMatchingPlace(point.latitude, point.longitude)?.name?.let {
            return@withContext it
        }
        getAreaDisplayName(point)
    }

    /**
     * Resolves the geographic area name for a coordinate without substituting a custom place name,
     * useful while positioning a custom place pin on the map.
     */
    suspend fun getAreaDisplayName(point: GeoPoint): String? = withContext(Dispatchers.IO) {
        PlaceLocationResolver.getCachedPlaceForPoint(point.latitude, point.longitude)?.let {
            return@withContext it
        }
        val cacheKey = String.format(Locale.US, "%.4f,%.4f", point.latitude, point.longitude)
        placeNameCache[cacheKey]?.let { return@withContext it }

        val resolved = getPlaceDisplayName(getApplication(), point.latitude, point.longitude)
            ?: reverseGeocodeLocation(getApplication(), point.latitude, point.longitude)
        if (!resolved.isNullOrBlank()) {
            placeNameCache[cacheKey] = resolved
        }
        resolved
    }

    fun loadAndScanMedia(media: List<MediaItem>, forceRescan: Boolean = false) {
        currentMedia = media
        PhotoMapBackgroundIndexer.ensureIndexing(
            context = getApplication(),
            media = media,
            forceRescan = forceRescan
        )
        observeJob?.cancel()
        observeJob = viewModelScope.launch {
            PhotoMapBackgroundIndexer.snapshot.collect { snap ->
                val items = currentMedia
                val located = withContext(Dispatchers.Default) {
                    items.mapNotNull { item -> snap.cachedLocations[item.uri]?.let { item to it } }
                }
                _uiState.update {
                    it.copy(
                        locatedMedia = located,
                        scanProgress = snap.scanProgress,
                        scanTotal = snap.scanTotal,
                        loading = snap.isIndexing
                    )
                }
                refreshCustomPlaceItems()
                refreshGeocodedPlaces(located, resolveUncached = !snap.isIndexing)
            }
        }
    }

    /**
     * Builds reverse-geocoded place groups from [located] using coordinate-bucket caching
     * backed by SQLite so previously resolved places appear immediately and new locations
     * stream in progressively without blocking the UI.
     */
    private fun refreshGeocodedPlaces(
        located: List<Pair<MediaItem, GeoPoint>>,
        resolveUncached: Boolean = true
    ) {
        geocodePlacesJob?.cancel()
        if (located.isEmpty()) {
            _uiState.update { it.copy(geocodedPlaces = emptyList(), isResolvingPlaces = false) }
            return
        }
        geocodePlacesJob = viewModelScope.launch(Dispatchers.IO) {
            PlaceLocationResolver.hydrateFromDisk(appContext)

            // Deduplicate by ~1.1 km coordinate bucket so 500 photos at the same spot = 1 Geocoder call.
            val bucketRepresentatives = LinkedHashMap<String, Pair<MediaItem, GeoPoint>>()
            for (pair in located) {
                val bucket = PlaceLocationResolver.coordinateBucket(pair.second.latitude, pair.second.longitude)
                bucketRepresentatives.putIfAbsent(bucket, pair)
            }

            // Emit immediately from already-cached buckets so the Places tab is instant.
            val initialPlaces = buildGeocodedPlaceItems(located)
            val uncachedBuckets = bucketRepresentatives.values.filterNot { (_, pt) ->
                PlaceLocationResolver.hasCachedBucket(pt.latitude, pt.longitude)
            }
            _uiState.update {
                it.copy(
                    geocodedPlaces = initialPlaces,
                    isResolvingPlaces = resolveUncached && uncachedBuckets.isNotEmpty()
                )
            }
            if (!resolveUncached || uncachedBuckets.isEmpty()) return@launch

            var resolvedCount = 0
            for (batch in uncachedBuckets.chunked(6)) {
                if (!isActive) return@launch
                coroutineScope {
                    batch.map { (item, point) ->
                        async(Dispatchers.IO) {
                            PlaceLocationResolver.resolvePlace(
                                context = appContext,
                                uri = item.uri,
                                lat = point.latitude,
                                lon = point.longitude
                            )
                        }
                    }.awaitAll()
                }
                resolvedCount += batch.size
                val updatedPlaces = buildGeocodedPlaceItems(located)
                val stillResolving = resolvedCount < uncachedBuckets.size
                _uiState.update {
                    it.copy(
                        geocodedPlaces = updatedPlaces,
                        isResolvingPlaces = stillResolving
                    )
                }
                yield()
            }
        }
    }

    private fun buildGeocodedPlaceItems(
        located: List<Pair<MediaItem, GeoPoint>>
    ): List<MapPlaceItem> {
        val grouped = LinkedHashMap<String, MutableList<Pair<MediaItem, GeoPoint>>>()
        val subtitleByPlace = HashMap<String, String>()
        for (pair in located) {
            val (item, point) = pair
            val placeName = PlaceLocationResolver.getCachedPlace(item.uri)
                ?: PlaceLocationResolver.getCachedPlaceForPoint(point.latitude, point.longitude)
                    ?.also { PlaceLocationResolver.bindCachedUriToPlace(item.uri, it) }
            if (!placeName.isNullOrBlank()) {
                grouped.getOrPut(placeName) { mutableListOf() }.add(pair)
                if (placeName !in subtitleByPlace) {
                    val sub = PlaceLocationResolver.getCachedSubtitle(point.latitude, point.longitude)
                    if (!sub.isNullOrBlank()) {
                        subtitleByPlace[placeName] = sub
                    }
                }
            }
        }
        return grouped.entries.map { (placeName, pairs) ->
            val sortedPairs = pairs.sortedByDescending { (item, _) ->
                if (item.dateTakenMillis > 0L) item.dateTakenMillis else (item.dateAddedSeconds * 1000L)
            }
            var sumLat = 0.0
            var sumLon = 0.0
            for ((_, pt) in sortedPairs) {
                sumLat += pt.latitude
                sumLon += pt.longitude
            }
            val count = sortedPairs.size.coerceAtLeast(1)
            MapPlaceItem(
                id = "geo_${placeName.lowercase(Locale.ROOT)}",
                name = placeName,
                subtitle = subtitleByPlace[placeName].orEmpty(),
                latitude = sumLat / count,
                longitude = sumLon / count,
                mediaItems = sortedPairs,
                isCustom = false,
                customPlace = null
            )
        }.sortedWith(
            compareByDescending<MapPlaceItem> { it.count }
                .thenBy { it.name.lowercase(Locale.ROOT) }
        )
    }

    /** Stops UI-scoped observation and place-geocoding jobs while background indexing continues. */
    fun stopObserving() {
        observeJob?.cancel()
        observeJob = null
        geocodePlacesJob?.cancel()
        geocodePlacesJob = null
    }

    /** Kept for compatibility; background map indexing now continues when leaving the Map screen. */
    fun cancelIndexing() {
        stopObserving()
    }

    fun rescanMedia(media: List<MediaItem>) {
        loadAndScanMedia(media, forceRescan = true)
    }

    /**
     * Reacts to runtime changes in ACCESS_MEDIA_LOCATION permission. When permission transitions
     * from denied to granted, invalidates cached unlocated entries and triggers a background rescan
     * so previously unreadable EXIF GPS tags are recovered without treating them as missing.
     */
    fun onMediaLocationPermissionChanged(granted: Boolean, media: List<MediaItem>) {
        val previous = lastObservedMediaLocationPermission
        lastObservedMediaLocationPermission = granted
        if (previous == false && granted) {
            viewModelScope.launch(Dispatchers.IO) {
                locationCache.invalidateUnlocatedEntries()
                loadAndScanMedia(media, forceRescan = true)
            }
        }
    }

    fun updateVisibleMapBounds(bounds: BoundingBox?) {
        _uiState.update { it.copy(visibleBounds = bounds) }
    }

    fun setMapLayer(layer: String) {
        _uiState.update { it.copy(mapLayer = layer, showMapLayerMenu = false) }
    }

    fun setLayerMenuExpanded(expanded: Boolean) {
        _uiState.update { it.copy(showMapLayerMenu = expanded) }
    }

    fun setMediaTypeFilter(filter: String) {
        _uiState.update { it.copy(mediaTypeFilter = filter) }
        refreshCustomPlaceItems()
    }

    fun setYearFilter(year: Int?) {
        _uiState.update { it.copy(selectedYear = if (it.selectedYear == year) null else year) }
        refreshCustomPlaceItems()
    }

    /**
     * Highlights a custom place on the map without filtering out other map pins.
     */
    fun focusCustomPlace(placeId: String?) {
        _uiState.update { it.copy(focusedCustomPlaceId = placeId) }
    }

    /**
     * Opens or closes the exact-match photo album for a custom place in the Explore drawer.
     */
    fun openPlaceAlbum(placeId: String?) {
        _uiState.update {
            it.copy(
                activePlaceAlbumId = placeId,
                focusedCustomPlaceId = placeId ?: it.focusedCustomPlaceId
            )
        }
    }

    fun addCustomPlace(
        name: String,
        latitude: Double,
        longitude: Double,
        radiusMeters: Double,
        shape: CustomPlaceShape = CustomPlaceShape.CIRCLE,
        vertices: List<PlaceVertex> = emptyList()
    ): CustomMapPlace {
        val created = customPlaceStore.addPlace(
            name = name,
            latitude = latitude,
            longitude = longitude,
            radiusMeters = radiusMeters,
            shape = shape,
            vertices = vertices
        )
        _uiState.update { it.copy(focusedCustomPlaceId = created.id) }
        return created
    }

    fun updateCustomPlace(place: CustomMapPlace) {
        customPlaceStore.updatePlace(place)
        _uiState.update { it.copy(focusedCustomPlaceId = place.id) }
    }

    fun restoreCustomPlace(place: CustomMapPlace) {
        customPlaceStore.restorePlace(place)
        _uiState.update { it.copy(focusedCustomPlaceId = place.id) }
    }

    fun deleteCustomPlace(placeId: String) {
        val existing = customPlaceStore.getPlaceById(placeId)
        if (customPlaceStore.deletePlace(placeId) && existing != null) {
            deletedPlacesUndoStack.addLast(existing)
            while (deletedPlacesUndoStack.size > 20) deletedPlacesUndoStack.removeFirst()
            _uiState.update { it.copy(deletedPlacesUndoCount = deletedPlacesUndoStack.size) }
        }
    }

    fun undoLastDeletedCustomPlace(): CustomMapPlace? {
        val place = deletedPlacesUndoStack.removeLastOrNull() ?: return null
        customPlaceStore.restorePlace(place)
        _uiState.update {
            it.copy(
                focusedCustomPlaceId = place.id,
                deletedPlacesUndoCount = deletedPlacesUndoStack.size
            )
        }
        return place
    }

    fun clearFilters() {
        _uiState.update { it.copy(mediaTypeFilter = "all", selectedYear = null) }
        refreshCustomPlaceItems()
    }
}
