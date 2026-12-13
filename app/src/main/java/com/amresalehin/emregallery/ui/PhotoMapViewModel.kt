package com.amresalehin.emregallery.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.data.PhotoMapLocationCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import android.content.Context
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * ViewModel managing the photo GPS indexing, location cache, and UI state for the Photo Map screen.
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
                }
                val cached = locationCache.loadAll()
                val locatedMap = HashMap<String, GeoPoint>(cached.size)
                for ((uri, entry) in cached) {
                    entry.point?.let { locatedMap[uri] = it }
                }
                val uncachedItems = if (forceRescan) media else media.filterNot { cached.containsKey(it.uri) }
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
                for (item in uncachedItems) {
                    if (!isActive) break
                    UiResponsivenessCoordinator.awaitUiIdle()
                    val point = PhotoMapLocationCache.extractLocation(appContext, item.uri, isVideo = item.isVideo)
                    locationCache.save(item.uri, point)
                    if (point != null) {
                        locatedMap[item.uri] = point
                    }
                    scanned++
                    if (scanned % 64 == 0 || scanned == uncachedItems.size) {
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
                }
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
    private var currentMedia: List<MediaItem> = emptyList()

    private val customPlaceStore = com.amresalehin.emregallery.data.CustomPlaceStore.getInstance(appContext)
    private val _uiState = MutableStateFlow(PhotoMapUiState(customPlaces = customPlaceStore.getPlaces()))
    val uiState: StateFlow<PhotoMapUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            customPlaceStore.places.collect { places ->
                _uiState.update { state ->
                    val stillValid = state.selectedCustomPlaceId?.takeIf { id -> places.any { it.id == id } }
                    state.copy(customPlaces = places, selectedCustomPlaceId = stillValid)
                }
            }
        }
        viewModelScope.launch {
            com.amresalehin.emregallery.backup.BackupRestoreEvents.restoreCompleted.collect {
                placeNameCache.clear()
                if (currentMedia.isNotEmpty()) {
                    loadAndScanMedia(currentMedia, forceRescan = false)
                } else {
                    _uiState.update { it.copy(locatedMedia = emptyList()) }
                }
            }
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
     * Resolves a human-readable place name for a selected map coordinate.
     *
     * The platform Geocoder call is synchronous on older Android APIs, so keep it
     * off the main thread. Use the application context because this operation does
     * not depend on a screen or Activity lifecycle.
     */
    suspend fun getPlaceName(point: GeoPoint): String? = withContext(Dispatchers.IO) {
        val cacheKey = String.format(Locale.US, "%.4f,%.4f", point.latitude, point.longitude)
        placeNameCache[cacheKey]?.let { return@withContext it }

        val resolved = getPlaceDisplayName(getApplication(), point.latitude, point.longitude)
            ?: reverseGeocodeLocation(getApplication(), point.latitude, point.longitude)
            ?: String.format(Locale.US, "%.3f°, %.3f°", point.latitude, point.longitude)
        placeNameCache[cacheKey] = resolved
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
            }
        }
    }

    /** Kept for compatibility; background map indexing now continues when leaving the Map screen. */
    fun cancelIndexing() {
        observeJob?.cancel()
        observeJob = null
    }

    fun rescanMedia(media: List<MediaItem>) {
        loadAndScanMedia(media, forceRescan = true)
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
    }

    fun setYearFilter(year: Int?) {
        _uiState.update { it.copy(selectedYear = if (it.selectedYear == year) null else year) }
    }

    fun selectCustomPlace(placeId: String?) {
        _uiState.update {
            it.copy(selectedCustomPlaceId = if (it.selectedCustomPlaceId == placeId) null else placeId)
        }
    }

    fun addCustomPlace(name: String, latitude: Double, longitude: Double, radiusMeters: Double): com.amresalehin.emregallery.data.CustomMapPlace {
        val created = customPlaceStore.addPlace(name, latitude, longitude, radiusMeters)
        _uiState.update { it.copy(selectedCustomPlaceId = created.id) }
        return created
    }

    fun updateCustomPlace(place: com.amresalehin.emregallery.data.CustomMapPlace) {
        customPlaceStore.updatePlace(place)
    }

    fun deleteCustomPlace(placeId: String) {
        customPlaceStore.deletePlace(placeId)
    }

    fun clearFilters() {
        _uiState.update { it.copy(mediaTypeFilter = "all", selectedYear = null, selectedCustomPlaceId = null) }
    }
}
