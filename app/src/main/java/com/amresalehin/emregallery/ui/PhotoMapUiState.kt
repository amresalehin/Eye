package com.amresalehin.emregallery.ui

import androidx.compose.runtime.saveable.Saver
import com.amresalehin.emregallery.data.CustomMapPlace
import com.amresalehin.emregallery.data.CustomPlaceShape
import com.amresalehin.emregallery.data.CustomPlaceStore
import com.amresalehin.emregallery.data.PlaceVertex
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.data.PlaceLocationResolver
import org.json.JSONArray
import org.json.JSONObject
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.round

val CUSTOM_PLACE_RADIUS_PRESETS_METERS: List<Double> = listOf(
    100.0,
    250.0,
    500.0,
    1_000.0,
    2_000.0,
    5_000.0
)

private val CUSTOM_PLACE_RADIUS_STEPS_METERS: List<Double> = listOf(
    50.0, 100.0, 150.0, 200.0, 250.0, 300.0, 400.0, 500.0, 750.0,
    1_000.0, 1_500.0, 2_000.0, 3_000.0, 5_000.0, 7_500.0,
    10_000.0, 15_000.0, 25_000.0, 50_000.0
)

/**
 * Immutable snapshot of geometry state pushed onto the editor's undo stack.
 */
data class PlaceEditorSnapshot(
    val shape: CustomPlaceShape,
    val latitude: Double,
    val longitude: Double,
    val radiusMeters: Double,
    val vertices: List<PlaceVertex>
)

/**
 * Interactive editor state for creating or editing a custom place directly on the Photo Map.
 */
data class CustomPlaceEditorState(
    val editingPlaceId: String? = null,
    val name: String = "",
    val latitude: Double,
    val longitude: Double,
    val radiusMeters: Double = 500.0,
    val shape: CustomPlaceShape = CustomPlaceShape.CIRCLE,
    val vertices: List<PlaceVertex> = emptyList(),
    val savedVerticesByShape: Map<CustomPlaceShape, List<PlaceVertex>> = emptyMap(),
    val undoHistory: List<PlaceEditorSnapshot> = emptyList(),
    val initialName: String = name,
    val initialShape: CustomPlaceShape = shape,
    val initialLatitude: Double = latitude,
    val initialLongitude: Double = longitude,
    val initialRadiusMeters: Double = radiusMeters,
    val initialVertices: List<PlaceVertex> = vertices
) {
    val isEditing: Boolean get() = editingPlaceId != null

    val geometryValidationError: String?
        get() = toPreviewPlace().geometryValidationError()

    val hasValidGeometry: Boolean
        get() = geometryValidationError == null

    val canSave: Boolean get() = name.isNotBlank() && hasValidGeometry

    val canUndo: Boolean get() = undoHistory.isNotEmpty() || vertices.isNotEmpty()

    val hasUnsavedChanges: Boolean
        get() = if (isEditing) {
            name.trim() != initialName.trim() ||
                shape != initialShape ||
                vertices != initialVertices ||
                abs(radiusMeters - initialRadiusMeters) > 0.5 ||
                abs(latitude - initialLatitude) > 1e-6 ||
                abs(longitude - initialLongitude) > 1e-6
        } else {
            name.isNotBlank() ||
                vertices.isNotEmpty() ||
                shape != CustomPlaceShape.CIRCLE ||
                abs(radiusMeters - initialRadiusMeters) > 0.5 ||
                abs(latitude - initialLatitude) > 1e-5 ||
                abs(longitude - initialLongitude) > 1e-5
        }

    val center: GeoPoint
        get() {
            val c = if (shape != CustomPlaceShape.CIRCLE) {
                CustomMapPlace.computeLabelPoint(vertices, shape)
            } else null
            return if (c != null) GeoPoint(c.latitude, c.longitude) else GeoPoint(latitude, longitude)
        }

    fun toPreviewPlace(): CustomMapPlace {
        val c = center
        return CustomMapPlace(
            id = editingPlaceId ?: "preview_place",
            name = name.trim().ifBlank { "New place" },
            latitude = c.latitude,
            longitude = c.longitude,
            radiusMeters = radiusMeters,
            shape = shape,
            vertices = vertices
        )
    }

    fun pushUndoSnapshot(): List<PlaceEditorSnapshot> {
        val snap = PlaceEditorSnapshot(shape, latitude, longitude, radiusMeters, vertices)
        return (undoHistory + snap).takeLast(MAX_UNDO_HISTORY)
    }

    /**
     * Switches shape without losing previous drawings:
     * - Saves current vertices under [shape] so switching back restores them.
     * - Polygon -> Box computes the bounding corners instead of truncating to 2 vertices.
     * - Box -> Polygon expands the box to its 4 perimeter corners if no polygon was saved.
     */
    fun switchShape(nextShape: CustomPlaceShape): CustomPlaceEditorState {
        if (shape == nextShape) return this
        val updatedSaved = if (shape != CustomPlaceShape.CIRCLE && vertices.isNotEmpty()) {
            savedVerticesByShape + (shape to vertices)
        } else {
            savedVerticesByShape
        }
        val nextVertices = when (nextShape) {
            CustomPlaceShape.CIRCLE -> emptyList()
            CustomPlaceShape.BOX -> {
                updatedSaved[CustomPlaceShape.BOX]?.takeIf { it.isNotEmpty() }
                    ?: when {
                        shape == CustomPlaceShape.POLYGON && vertices.size >= 2 -> {
                            val bounds = CustomMapPlace.computeBoxBounds(vertices)
                            if (bounds != null) {
                                listOf(
                                    PlaceVertex(bounds.minLat, bounds.westLon),
                                    PlaceVertex(bounds.maxLat, bounds.eastLon)
                                )
                            } else {
                                vertices.take(2)
                            }
                        }
                        else -> emptyList()
                    }
            }
            CustomPlaceShape.POLYGON -> {
                updatedSaved[CustomPlaceShape.POLYGON]?.takeIf { it.isNotEmpty() }
                    ?: when {
                        shape == CustomPlaceShape.BOX && vertices.size >= 2 -> {
                            toPreviewPlace().resolvedBoundaryVertices()
                        }
                        else -> emptyList()
                    }
            }
        }
        val nextCenter = if (nextShape == CustomPlaceShape.CIRCLE) {
            center
        } else {
            CustomMapPlace.computeLabelPoint(nextVertices, nextShape)
                ?.let { GeoPoint(it.latitude, it.longitude) }
                ?: center
        }
        return copy(
            shape = nextShape,
            vertices = nextVertices,
            latitude = nextCenter.latitude,
            longitude = nextCenter.longitude,
            savedVerticesByShape = updatedSaved,
            undoHistory = pushUndoSnapshot()
        )
    }

    /**
     * Handles a map tap while drawing a BOX:
     * - First 2 taps place opposite corners.
     * - Subsequent taps adjust the nearest corner rather than wiping the box.
     */
    fun applyBoxTap(pt: PlaceVertex): CustomPlaceEditorState {
        val nextVertices = if (vertices.size < 2) {
            vertices + pt
        } else {
            val d0 = CustomMapPlace.haversineMeters(vertices[0].latitude, vertices[0].longitude, pt.latitude, pt.longitude)
            val d1 = CustomMapPlace.haversineMeters(vertices[1].latitude, vertices[1].longitude, pt.latitude, pt.longitude)
            if (d0 <= d1) listOf(pt, vertices[1]) else listOf(vertices[0], pt)
        }
        val nextCenter = CustomMapPlace.computeLabelPoint(nextVertices, CustomPlaceShape.BOX)
        return copy(
            vertices = nextVertices,
            latitude = nextCenter?.latitude ?: latitude,
            longitude = nextCenter?.longitude ?: longitude,
            undoHistory = pushUndoSnapshot()
        )
    }

    fun addPolygonVertex(pt: PlaceVertex): CustomPlaceEditorState {
        if (vertices.size >= CustomPlaceStore.MAX_POLYGON_VERTICES) return this
        val nextVertices = vertices + pt
        val nextCenter = CustomMapPlace.computeLabelPoint(nextVertices, CustomPlaceShape.POLYGON)
        return copy(
            vertices = nextVertices,
            latitude = nextCenter?.latitude ?: latitude,
            longitude = nextCenter?.longitude ?: longitude,
            undoHistory = pushUndoSnapshot()
        )
    }

    fun moveVertex(index: Int, pt: PlaceVertex, recordUndo: Boolean = false): CustomPlaceEditorState {
        if (index !in vertices.indices) return this
        val nextVertices = vertices.toMutableList().apply { set(index, pt) }
        val nextCenter = CustomMapPlace.computeLabelPoint(nextVertices, shape)
        return copy(
            vertices = nextVertices,
            latitude = nextCenter?.latitude ?: latitude,
            longitude = nextCenter?.longitude ?: longitude,
            undoHistory = if (recordUndo) pushUndoSnapshot() else undoHistory
        )
    }

    fun insertPolygonVertex(afterIndex: Int, pt: PlaceVertex): CustomPlaceEditorState {
        if (shape != CustomPlaceShape.POLYGON || vertices.size >= CustomPlaceStore.MAX_POLYGON_VERTICES) return this
        val insertAt = (afterIndex + 1).coerceIn(0, vertices.size)
        val nextVertices = vertices.toMutableList().apply { add(insertAt, pt) }
        val nextCenter = CustomMapPlace.computeLabelPoint(nextVertices, CustomPlaceShape.POLYGON)
        return copy(
            vertices = nextVertices,
            latitude = nextCenter?.latitude ?: latitude,
            longitude = nextCenter?.longitude ?: longitude,
            undoHistory = pushUndoSnapshot()
        )
    }

    fun deleteVertex(index: Int): CustomPlaceEditorState {
        if (index !in vertices.indices) return this
        val nextVertices = vertices.toMutableList().apply { removeAt(index) }
        val nextCenter = CustomMapPlace.computeLabelPoint(nextVertices, shape)
        return copy(
            vertices = nextVertices,
            latitude = nextCenter?.latitude ?: latitude,
            longitude = nextCenter?.longitude ?: longitude,
            undoHistory = pushUndoSnapshot()
        )
    }

    fun clearVertices(): CustomPlaceEditorState {
        if (vertices.isEmpty()) return this
        return copy(
            vertices = emptyList(),
            savedVerticesByShape = savedVerticesByShape - shape,
            undoHistory = pushUndoSnapshot()
        )
    }

    fun undo(): CustomPlaceEditorState {
        if (undoHistory.isNotEmpty()) {
            val prev = undoHistory.last()
            return copy(
                shape = prev.shape,
                latitude = prev.latitude,
                longitude = prev.longitude,
                radiusMeters = prev.radiusMeters,
                vertices = prev.vertices,
                undoHistory = undoHistory.dropLast(1)
            )
        }
        if (vertices.isNotEmpty()) {
            val nextVertices = vertices.dropLast(1)
            val nextCenter = CustomMapPlace.computeLabelPoint(nextVertices, shape)
            return copy(
                vertices = nextVertices,
                latitude = nextCenter?.latitude ?: latitude,
                longitude = nextCenter?.longitude ?: longitude
            )
        }
        return this
    }

    companion object {
        private const val MAX_UNDO_HISTORY = 32
    }
}

/**
 * Saver for [CustomPlaceEditorState] so in-progress place drafts survive configuration changes / rotation.
 */
val CustomPlaceEditorStateSaver: Saver<CustomPlaceEditorState?, Any> = Saver(
    save = { state ->
        if (state == null) {
            ""
        } else {
            runCatching {
                fun encodeVertices(list: List<PlaceVertex>): JSONArray = JSONArray().apply {
                    list.forEach { v -> put(JSONObject().put("lat", v.latitude).put("lon", v.longitude)) }
                }
                JSONObject().apply {
                    put("editingPlaceId", state.editingPlaceId ?: JSONObject.NULL)
                    put("name", state.name)
                    put("lat", state.latitude)
                    put("lon", state.longitude)
                    put("radius", state.radiusMeters)
                    put("shape", state.shape.name)
                    put("vertices", encodeVertices(state.vertices))
                    put("initialName", state.initialName)
                    put("initialShape", state.initialShape.name)
                    put("initialLat", state.initialLatitude)
                    put("initialLon", state.initialLongitude)
                    put("initialRadius", state.initialRadiusMeters)
                    put("initialVertices", encodeVertices(state.initialVertices))
                    val savedObj = JSONObject()
                    state.savedVerticesByShape.forEach { (k, v) -> savedObj.put(k.name, encodeVertices(v)) }
                    put("savedVerticesByShape", savedObj)
                }.toString()
            }.getOrDefault("")
        }
    },
    restore = { raw ->
        val str = raw as? String
        if (str.isNullOrBlank()) {
            null
        } else {
            runCatching {
                fun decodeVertices(arr: JSONArray?): List<PlaceVertex> {
                    if (arr == null) return emptyList()
                    return buildList(arr.length()) {
                        for (i in 0 until arr.length()) {
                            val o = arr.optJSONObject(i) ?: continue
                            val lat = o.optDouble("lat", Double.NaN)
                            val lon = o.optDouble("lon", Double.NaN)
                            if (CustomMapPlace.isValidCoordinate(lat, lon)) {
                                add(PlaceVertex(lat, lon))
                            }
                        }
                    }
                }
                val obj = JSONObject(str)
                val savedMap = mutableMapOf<CustomPlaceShape, List<PlaceVertex>>()
                val savedObj = obj.optJSONObject("savedVerticesByShape")
                if (savedObj != null) {
                    CustomPlaceShape.entries.forEach { sh ->
                        val arr = savedObj.optJSONArray(sh.name)
                        if (arr != null) savedMap[sh] = decodeVertices(arr)
                    }
                }
                val editingId = if (obj.isNull("editingPlaceId")) null else obj.optString("editingPlaceId").ifBlank { null }
                CustomPlaceEditorState(
                    editingPlaceId = editingId,
                    name = obj.optString("name", ""),
                    latitude = obj.optDouble("lat", 0.0),
                    longitude = obj.optDouble("lon", 0.0),
                    radiusMeters = obj.optDouble("radius", 500.0),
                    shape = CustomPlaceShape.fromStorage(obj.optString("shape", "CIRCLE")),
                    vertices = decodeVertices(obj.optJSONArray("vertices")),
                    savedVerticesByShape = savedMap,
                    initialName = obj.optString("initialName", ""),
                    initialShape = CustomPlaceShape.fromStorage(obj.optString("initialShape", "CIRCLE")),
                    initialLatitude = obj.optDouble("initialLat", 0.0),
                    initialLongitude = obj.optDouble("initialLon", 0.0),
                    initialRadiusMeters = obj.optDouble("initialRadius", 500.0),
                    initialVertices = decodeVertices(obj.optJSONArray("initialVertices"))
                )
            }.getOrNull()
        }
    }
)

fun formatPlaceArea(areaSquareMeters: Double): String {
    if (!areaSquareMeters.isFinite() || areaSquareMeters <= 0.0) return "0 m²"
    val safe = areaSquareMeters.coerceAtLeast(1.0)
    return if (safe >= 1_000_000.0) {
        val km2 = safe / 1_000_000.0
        if (km2 >= 10.0) {
            String.format(Locale.US, "%.1f km²", km2)
        } else {
            String.format(Locale.US, "%.2f km²", km2)
        }
    } else if (safe >= 10_000.0) {
        val ha = safe / 10_000.0
        String.format(Locale.US, "%.1f ha", ha)
    } else {
        "${safe.toInt()} m²"
    }
}

fun countMediaInCustomPlace(
    locatedMedia: List<Pair<MediaItem, GeoPoint>>,
    place: CustomMapPlace
): Int = locatedMedia.count { (_, pt) -> place.contains(pt.latitude, pt.longitude) }

fun formatPlaceRadius(radiusMeters: Double): String {
    val safe = if (radiusMeters.isFinite()) radiusMeters else CustomPlaceStore.DEFAULT_RADIUS_METERS
    val clamped = safe.coerceIn(
        CustomPlaceStore.MIN_RADIUS_METERS,
        CustomPlaceStore.MAX_RADIUS_METERS
    )
    return if (clamped >= 1000.0) {
        val km = clamped / 1000.0
        val roundedTenth = round(km * 10.0) / 10.0
        if (roundedTenth % 1.0 == 0.0) {
            "${roundedTenth.toInt()} km"
        } else {
            String.format(Locale.US, "%.1f km", roundedTenth)
        }
    } else {
        "${clamped.toInt()} m"
    }
}

fun radiusMetersToSliderFraction(radiusMeters: Double): Float {
    val minR = CustomPlaceStore.MIN_RADIUS_METERS
    val maxR = CustomPlaceStore.MAX_RADIUS_METERS
    val safe = if (radiusMeters.isFinite()) radiusMeters else CustomPlaceStore.DEFAULT_RADIUS_METERS
    val clamped = safe.coerceIn(minR, maxR)
    val fraction = ln(clamped / minR) / ln(maxR / minR)
    return fraction.toFloat().coerceIn(0f, 1f)
}

fun sliderFractionToRadiusMeters(fraction: Float): Double {
    val minR = CustomPlaceStore.MIN_RADIUS_METERS
    val maxR = CustomPlaceStore.MAX_RADIUS_METERS
    val clampedFraction = fraction.coerceIn(0f, 1f).toDouble()
    val raw = minR * exp(clampedFraction * ln(maxR / minR))
    val step = when {
        raw < 500.0 -> 10.0
        raw < 2_000.0 -> 50.0
        raw < 10_000.0 -> 100.0
        else -> 500.0
    }
    val snapped = round(raw / step) * step
    return snapped.coerceIn(minR, maxR)
}

fun stepCustomPlaceRadius(currentRadiusMeters: Double, increase: Boolean): Double {
    val safe = if (currentRadiusMeters.isFinite()) currentRadiusMeters else CustomPlaceStore.DEFAULT_RADIUS_METERS
    val clamped = safe.coerceIn(
        CustomPlaceStore.MIN_RADIUS_METERS,
        CustomPlaceStore.MAX_RADIUS_METERS
    )
    return if (increase) {
        CUSTOM_PLACE_RADIUS_STEPS_METERS.firstOrNull { it > clamped + 0.5 }
            ?: CustomPlaceStore.MAX_RADIUS_METERS
    } else {
        CUSTOM_PLACE_RADIUS_STEPS_METERS.lastOrNull { it < clamped - 0.5 }
            ?: CustomPlaceStore.MIN_RADIUS_METERS
    }
}

fun countMediaInRadius(
    locatedMedia: List<Pair<MediaItem, GeoPoint>>,
    latitude: Double,
    longitude: Double,
    radiusMeters: Double
): Int = locatedMedia.count { (_, pt) ->
    CustomMapPlace.haversineMeters(latitude, longitude, pt.latitude, pt.longitude) <= radiusMeters
}

/**
 * Pure helper to build [MapPlaceItem] cards for custom places against a filtered media list.
 * Called off the main thread in [PhotoMapViewModel] so map panning never triggers O(n*m) UI scans.
 */
fun computeCustomPlaceItems(
    customPlaces: List<CustomMapPlace>,
    media: List<Pair<MediaItem, GeoPoint>>
): List<MapPlaceItem> {
    return customPlaces.map { place ->
        val matching = media
            .filter { (_, pt) -> place.contains(pt.latitude, pt.longitude) }
            .sortedByDescending { (item, _) ->
                if (item.dateTakenMillis > 0L) item.dateTakenMillis else (item.dateAddedSeconds * 1000L)
            }
        val areaM2 = place.rawAreaSquareMeters()
        val shapeDetail = when (place.effectiveShape) {
            CustomPlaceShape.CIRCLE -> "${formatPlaceRadius(place.radiusMeters)} radius"
            CustomPlaceShape.BOX -> "Box · ${formatPlaceArea(areaM2)}"
            CustomPlaceShape.POLYGON -> "Polygon · ${formatPlaceArea(areaM2)}"
        }
        val shortDetail = when (place.effectiveShape) {
            CustomPlaceShape.CIRCLE -> formatPlaceRadius(place.radiusMeters)
            CustomPlaceShape.BOX -> "Box · ${formatPlaceArea(areaM2)}"
            CustomPlaceShape.POLYGON -> "Polygon · ${formatPlaceArea(areaM2)}"
        }
        val labelPt = place.labelPoint()
        val areaName = PlaceLocationResolver.getCachedPlaceForPoint(labelPt.latitude, labelPt.longitude)
        val subtitle = if (!areaName.isNullOrBlank() && !areaName.equals(place.name, ignoreCase = true)) {
            "$areaName · $shortDetail"
        } else {
            shapeDetail
        }
        MapPlaceItem(
            id = "custom_${place.id}",
            name = place.name,
            subtitle = subtitle,
            latitude = labelPt.latitude,
            longitude = labelPt.longitude,
            mediaItems = matching,
            isCustom = true,
            customPlace = place
        )
    }.sortedWith(
        compareByDescending<MapPlaceItem> { it.count }
            .thenBy { it.name.lowercase(Locale.ROOT) }
    )
}

/**
 * Unified place card model for the Map Places section, covering both
 * user-created custom places and automatically reverse-geocoded places.
 */
data class MapPlaceItem(
    val id: String,
    val name: String,
    val subtitle: String,
    val latitude: Double,
    val longitude: Double,
    val mediaItems: List<Pair<MediaItem, GeoPoint>>,
    val isCustom: Boolean,
    val customPlace: CustomMapPlace? = null
) {
    val count: Int get() = mediaItems.size
    val coverMedia: MediaItem? get() = mediaItems.firstOrNull()?.first
}

/**
 * State representing the Photo Map screen.
 */
data class PhotoMapUiState(
    val locatedMedia: List<Pair<MediaItem, GeoPoint>> = emptyList(),
    val loading: Boolean = true,
    val scanProgress: Int = 0,
    val scanTotal: Int = 0,
    val mapLayer: String = "Standard",
    val showMapLayerMenu: Boolean = false,
    val visibleBounds: BoundingBox? = null,
    val mediaTypeFilter: String = "all",
    val selectedYear: Int? = null,
    val customPlaces: List<CustomMapPlace> = emptyList(),
    val geocodedPlaces: List<MapPlaceItem> = emptyList(),
    val isResolvingPlaces: Boolean = false,
    val focusedCustomPlaceId: String? = null,
    val activePlaceAlbumId: String? = null,
    val precomputedCustomPlaceItems: List<MapPlaceItem>? = null,
    val deletedPlacesUndoCount: Int = 0
) {
    val focusedCustomPlace: CustomMapPlace?
        get() = focusedCustomPlaceId?.let { id -> customPlaces.firstOrNull { it.id == id } }

    val activePlaceAlbum: CustomMapPlace?
        get() = activePlaceAlbumId?.let { id -> customPlaces.firstOrNull { it.id == id } }

    val hasActiveFilters: Boolean
        get() = mediaTypeFilter != "all" || selectedYear != null

    val customPlaceItems: List<MapPlaceItem>
        get() = precomputedCustomPlaceItems ?: computeCustomPlaceItems(customPlaces, filteredLocatedMedia)

    val allPlaces: List<MapPlaceItem>
        get() = customPlaceItems + geocodedPlaces

    val availableYears: List<Int> by lazy {
        if (locatedMedia.isEmpty()) return@lazy emptyList()
        val cal = Calendar.getInstance()
        val years = LinkedHashSet<Int>()
        for ((item, _) in locatedMedia) {
            val ts = if (item.dateTakenMillis > 0L) item.dateTakenMillis else (item.dateAddedSeconds * 1000L)
            if (ts > 0L) {
                cal.timeInMillis = ts
                years.add(cal.get(Calendar.YEAR))
            }
        }
        years.sortedDescending()
    }

    val filteredLocatedMedia: List<Pair<MediaItem, GeoPoint>> by lazy {
        if (!hasActiveFilters) return@lazy locatedMedia
        val cal = Calendar.getInstance()
        locatedMedia.filter { (item, _) ->
            val typeOk = when (mediaTypeFilter) {
                "photos" -> !item.isVideo
                "videos" -> item.isVideo
                else -> true
            }
            if (!typeOk) return@filter false
            val targetYear = selectedYear ?: return@filter true
            val ts = if (item.dateTakenMillis > 0L) item.dateTakenMillis else (item.dateAddedSeconds * 1000L)
            if (ts <= 0L) return@filter false
            cal.timeInMillis = ts
            cal.get(Calendar.YEAR) == targetYear
        }
    }

    /**
     * Photos currently within the active visible map viewport bounds.
     */
    val viewportMedia: List<Pair<MediaItem, GeoPoint>> by lazy {
        val source = filteredLocatedMedia
        val bounds = visibleBounds ?: return@lazy source
        source.filter { (_, point) ->
            point.latitude <= bounds.latNorth && point.latitude >= bounds.latSouth &&
                if (bounds.lonWest <= bounds.lonEast) {
                    point.longitude >= bounds.lonWest && point.longitude <= bounds.lonEast
                } else {
                    point.longitude >= bounds.lonWest || point.longitude <= bounds.lonEast
                }
        }
    }

    /**
     * Photos shown in the Explore drawer: exact geometry matches when a custom place album is open,
     * otherwise the visible map viewport media.
     */
    val drawerMedia: List<Pair<MediaItem, GeoPoint>> by lazy {
        val placeAlbum = activePlaceAlbum
        if (placeAlbum != null) {
            filteredLocatedMedia.filter { (_, pt) -> placeAlbum.contains(pt.latitude, pt.longitude) }
        } else {
            viewportMedia
        }
    }

    /**
     * Drawer photos grouped by actual day and sorted chronologically descending.
     */
    val dayGroups: List<Pair<String, List<Pair<MediaItem, GeoPoint>>>> by lazy {
        val sourceMedia = drawerMedia
        if (sourceMedia.isEmpty()) return@lazy emptyList()

        val cal = Calendar.getInstance()
        val todayCal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val todayStart = todayCal.timeInMillis
        val yesterdayStart = todayStart - (24 * 60 * 60 * 1000L)
        val currentYear = todayCal.get(Calendar.YEAR)

        val dayFormatSameYear = SimpleDateFormat("EEE, d MMM", Locale.getDefault())
        val dayFormatOtherYear = SimpleDateFormat("EEE, d MMM yyyy", Locale.getDefault())

        val groupedMap = LinkedHashMap<Long, MutableList<Pair<MediaItem, GeoPoint>>>()

        // Sort chronologically descending
        val sortedMedia = sourceMedia.sortedByDescending { (item, _) ->
            if (item.dateTakenMillis > 0) item.dateTakenMillis else (item.dateAddedSeconds * 1000L)
        }

        for (pair in sortedMedia) {
            val item = pair.first
            val timestamp = if (item.dateTakenMillis > 0) item.dateTakenMillis else (item.dateAddedSeconds * 1000L)
            val validTimestamp = if (timestamp > 0) timestamp else todayStart
            cal.timeInMillis = validTimestamp
            cal.set(Calendar.HOUR_OF_DAY, 0)
            cal.set(Calendar.MINUTE, 0)
            cal.set(Calendar.SECOND, 0)
            cal.set(Calendar.MILLISECOND, 0)
            val dayStart = cal.timeInMillis

            groupedMap.getOrPut(dayStart) { mutableListOf() }.add(pair)
        }

        groupedMap.entries
            .sortedByDescending { it.key }
            .map { (dayStart, dayItems) ->
                val label = when (dayStart) {
                    todayStart -> "Today"
                    yesterdayStart -> "Yesterday"
                    else -> {
                        cal.timeInMillis = dayStart
                        if (cal.get(Calendar.YEAR) == currentYear) {
                            dayFormatSameYear.format(Date(dayStart))
                        } else {
                            dayFormatOtherYear.format(Date(dayStart))
                        }
                    }
                }
                label to dayItems.sortedByDescending { (item, _) ->
                    if (item.dateTakenMillis > 0) item.dateTakenMillis else (item.dateAddedSeconds * 1000L)
                }
            }
    }
}
