package com.amresalehin.emre.gallery.map

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.search.PlaceLocationResolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint

/**
 * ViewModel coordinating the Photo Map screen's UI state, background GPS indexing observation,
 * reverse-geocoded places, and custom place management.
 */
class PhotoMapViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val locationCache get() = PhotoMapLocationCache.getInstance(appContext)
    private var observeJob: Job? = null
    private var currentMedia: List<MediaItem> = emptyList()
    private var lastObservedMediaLocationPermission: Boolean? = null

    private val customPlaceStore = CustomPlaceStore.getInstance(appContext)
    private val _uiState = MutableStateFlow(PhotoMapUiState(customPlaces = customPlaceStore.getPlaces()))
    val uiState: StateFlow<PhotoMapUiState> = _uiState.asStateFlow()

    private val geocodingCoordinator = PhotoMapPlaceGeocodingCoordinator(
        appContext = appContext,
        scope = viewModelScope,
        customPlaceStore = customPlaceStore,
        uiState = _uiState
    )
    private val customPlaceController = PhotoMapCustomPlaceController(
        scope = viewModelScope,
        customPlaceStore = customPlaceStore,
        uiState = _uiState
    )

    init {
        customPlaceController.startObserving()
        viewModelScope.launch {
            com.amresalehin.emre.backup.BackupRestoreEvents.restoreCompleted.collect {
                geocodingCoordinator.clearPlaceNameCache()
                PlaceLocationResolver.clearInMemoryCache()
                customPlaceStore.reloadFromDisk()
                if (currentMedia.isNotEmpty()) {
                    loadAndScanMedia(currentMedia, forceRescan = false)
                } else {
                    _uiState.update { it.copy(locatedMedia = emptyList(), geocodedPlaces = emptyList()) }
                    customPlaceController.refreshCustomPlaceItems()
                }
            }
        }
        viewModelScope.launch {
            var first = true
            PhotoMapLocationCache.cacheVersion.collect {
                if (first) {
                    first = false
                } else if (currentMedia.isNotEmpty()) {
                    PhotoMapBackgroundIndexer.refreshFromCache(appContext)
                }
            }
        }
    }

    suspend fun getLocationForMedia(context: Context, item: MediaItem): GeoPoint? =
        geocodingCoordinator.getLocationForMedia(context, item)

    suspend fun getPlaceName(point: GeoPoint): String? =
        geocodingCoordinator.getPlaceName(point)

    suspend fun getAreaDisplayName(point: GeoPoint): String? =
        geocodingCoordinator.getAreaDisplayName(point)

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
                val (located, aiLocated) = withContext(Dispatchers.Default) {
                    val all = items.mapNotNull { item -> snap.cachedLocations[item.uri]?.let { item to it } }
                    val ai = items.mapNotNull { item -> snap.aiEstimatedLocations[item.uri]?.let { item to it } }
                    all to ai
                }
                _uiState.update {
                    it.copy(
                        locatedMedia = located,
                        aiEstimatedMedia = aiLocated,
                        unconfirmedAiEstimatedCount = snap.aiEstimatedCount,
                        scanProgress = snap.scanProgress,
                        scanTotal = snap.scanTotal,
                        loading = snap.isIndexing
                    )
                }
                customPlaceController.refreshCustomPlaceItems()
                geocodingCoordinator.refreshGeocodedPlaces(located, resolveUncached = !snap.isIndexing)
            }
        }
    }

    /** Stops UI-scoped observation and place-geocoding jobs while background indexing continues. */
    fun stopObserving() {
        observeJob?.cancel()
        observeJob = null
        geocodingCoordinator.cancelGeocoding()
    }

    /** Kept for compatibility; background map indexing now continues when leaving the Map screen. */
    fun cancelIndexing() {
        stopObserving()
    }

    fun refreshFromCache() {
        PhotoMapBackgroundIndexer.refreshFromCache(appContext)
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
        customPlaceController.refreshCustomPlaceItems()
    }

    fun setYearFilter(year: Int?) {
        _uiState.update { it.copy(selectedYear = if (it.selectedYear == year) null else year) }
        customPlaceController.refreshCustomPlaceItems()
    }

    fun focusCustomPlace(placeId: String?) = customPlaceController.focusCustomPlace(placeId)

    fun openPlaceAlbum(placeId: String?) = customPlaceController.openPlaceAlbum(placeId)

    fun addCustomPlace(
        name: String,
        latitude: Double,
        longitude: Double,
        radiusMeters: Double,
        shape: CustomPlaceShape = CustomPlaceShape.CIRCLE,
        vertices: List<PlaceVertex> = emptyList()
    ): CustomMapPlace = customPlaceController.addCustomPlace(name, latitude, longitude, radiusMeters, shape, vertices)

    fun updateCustomPlace(place: CustomMapPlace) = customPlaceController.updateCustomPlace(place)

    fun restoreCustomPlace(place: CustomMapPlace) = customPlaceController.restoreCustomPlace(place)

    fun deleteCustomPlace(placeId: String) = customPlaceController.deleteCustomPlace(placeId)

    fun undoLastDeletedCustomPlace(): CustomMapPlace? = customPlaceController.undoLastDeletedCustomPlace()

    fun clearFilters() {
        _uiState.update { it.copy(mediaTypeFilter = "all", selectedYear = null) }
        customPlaceController.refreshCustomPlaceItems()
    }
}
