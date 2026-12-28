package com.amresalehin.emregallery.gallery.map

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineScope

/**
 * Manages user-defined custom map places, off-main-thread membership recomputation,
 * focus/album selection, CRUD mutations, and the deleted-places undo stack.
 */
internal class PhotoMapCustomPlaceController(
    private val scope: CoroutineScope,
    private val customPlaceStore: CustomPlaceStore,
    private val uiState: MutableStateFlow<PhotoMapUiState>
) {
    private var customPlaceMembershipJob: Job? = null
    private val deletedPlacesUndoStack = ArrayDeque<CustomMapPlace>()

    fun startObserving() {
        scope.launch {
            customPlaceStore.places.collect { places ->
                uiState.update { state ->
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
    }

    /**
     * Recomputes custom place membership counts off the main thread whenever media, filters,
     * or custom places change — never on map pan/zoom [PhotoMapUiState.visibleBounds] updates.
     */
    fun refreshCustomPlaceItems() {
        customPlaceMembershipJob?.cancel()
        val snap = uiState.value
        val places = snap.customPlaces
        val filtered = snap.filteredLocatedMedia
        customPlaceMembershipJob = scope.launch(Dispatchers.Default) {
            val computed = computeCustomPlaceItems(places, filtered)
            uiState.update { it.copy(precomputedCustomPlaceItems = computed) }
        }
    }

    fun focusCustomPlace(placeId: String?) {
        uiState.update { it.copy(focusedCustomPlaceId = placeId) }
    }

    fun openPlaceAlbum(placeId: String?) {
        uiState.update {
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
        uiState.update { it.copy(focusedCustomPlaceId = created.id) }
        return created
    }

    fun updateCustomPlace(place: CustomMapPlace) {
        customPlaceStore.updatePlace(place)
        uiState.update { it.copy(focusedCustomPlaceId = place.id) }
    }

    fun restoreCustomPlace(place: CustomMapPlace) {
        customPlaceStore.restorePlace(place)
        uiState.update { it.copy(focusedCustomPlaceId = place.id) }
    }

    fun deleteCustomPlace(placeId: String) {
        val existing = customPlaceStore.getPlaceById(placeId)
        if (customPlaceStore.deletePlace(placeId) && existing != null) {
            deletedPlacesUndoStack.addLast(existing)
            while (deletedPlacesUndoStack.size > 20) deletedPlacesUndoStack.removeFirst()
            uiState.update { it.copy(deletedPlacesUndoCount = deletedPlacesUndoStack.size) }
        }
    }

    fun undoLastDeletedCustomPlace(): CustomMapPlace? {
        val place = deletedPlacesUndoStack.removeLastOrNull() ?: return null
        customPlaceStore.restorePlace(place)
        uiState.update {
            it.copy(
                focusedCustomPlaceId = place.id,
                deletedPlacesUndoCount = deletedPlacesUndoStack.size
            )
        }
        return place
    }
}
