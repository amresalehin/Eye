package com.amresalehin.emregallery.ui

import com.amresalehin.emregallery.data.CustomMapPlace
import com.amresalehin.emregallery.data.CustomPlaceStore
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.data.PlaceLocationResolver
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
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
 * Interactive editor state for creating or editing a custom place directly on the Photo Map.
 */
data class CustomPlaceEditorState(
    val editingPlaceId: String? = null,
    val name: String = "",
    val latitude: Double,
    val longitude: Double,
    val radiusMeters: Double = 500.0
) {
    val isEditing: Boolean get() = editingPlaceId != null
    val center: GeoPoint get() = GeoPoint(latitude, longitude)
}

fun formatPlaceRadius(radiusMeters: Double): String {
    val clamped = radiusMeters.coerceIn(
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
    val clamped = radiusMeters.coerceIn(minR, maxR)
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
    val clamped = currentRadiusMeters.coerceIn(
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
 * Unified place card model for the Map Places section, covering both
 * user-created custom places (center + radius) and automatically reverse-geocoded places.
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
    val focusedCustomPlaceId: String? = null
) {
    val focusedCustomPlace: CustomMapPlace?
        get() = focusedCustomPlaceId?.let { id -> customPlaces.firstOrNull { it.id == id } }

    val hasActiveFilters: Boolean
        get() = mediaTypeFilter != "all" || selectedYear != null

    val customPlaceItems: List<MapPlaceItem> by lazy {
        customPlaces.map { place ->
            val matching = locatedMedia
                .filter { (_, pt) -> place.contains(pt.latitude, pt.longitude) }
                .sortedByDescending { (item, _) ->
                    if (item.dateTakenMillis > 0L) item.dateTakenMillis else (item.dateAddedSeconds * 1000L)
                }
            val radiusLabel = formatPlaceRadius(place.radiusMeters)
            val areaName = PlaceLocationResolver.getCachedPlaceForPoint(place.latitude, place.longitude)
            val subtitle = if (!areaName.isNullOrBlank() && !areaName.equals(place.name, ignoreCase = true)) {
                "$areaName · $radiusLabel"
            } else {
                "$radiusLabel radius"
            }
            MapPlaceItem(
                id = "custom_${place.id}",
                name = place.name,
                subtitle = subtitle,
                latitude = place.latitude,
                longitude = place.longitude,
                mediaItems = matching,
                isCustom = true,
                customPlace = place
            )
        }.sortedWith(
            compareByDescending<MapPlaceItem> { it.count }
                .thenBy { it.name.lowercase(Locale.ROOT) }
        )
    }

    val allPlaces: List<MapPlaceItem> by lazy {
        customPlaceItems + geocodedPlaces
    }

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
     * Viewport photos grouped by actual day and sorted chronologically descending.
     */
    val dayGroups: List<Pair<String, List<Pair<MediaItem, GeoPoint>>>> by lazy {
        if (viewportMedia.isEmpty()) return@lazy emptyList()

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

        // Sort viewport media chronologically descending
        val sortedMedia = viewportMedia.sortedByDescending { (item, _) ->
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
