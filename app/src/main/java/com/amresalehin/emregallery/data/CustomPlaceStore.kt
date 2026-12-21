package com.amresalehin.emregallery.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import kotlin.math.*

enum class CustomPlaceShape {
    CIRCLE,
    BOX,
    POLYGON;

    companion object {
        fun fromStorage(raw: String?): CustomPlaceShape =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: CIRCLE
    }
}

data class PlaceVertex(
    val latitude: Double,
    val longitude: Double
)

data class CustomMapPlace(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val radiusMeters: Double = 500.0,
    val shape: CustomPlaceShape = CustomPlaceShape.CIRCLE,
    val vertices: List<PlaceVertex> = emptyList()
) {
    val effectiveShape: CustomPlaceShape
        get() = when (shape) {
            CustomPlaceShape.CIRCLE -> CustomPlaceShape.CIRCLE
            CustomPlaceShape.BOX -> if (vertices.size >= 2) CustomPlaceShape.BOX else CustomPlaceShape.CIRCLE
            CustomPlaceShape.POLYGON -> if (vertices.size >= 3) CustomPlaceShape.POLYGON else CustomPlaceShape.CIRCLE
        }

    /**
     * Returns the ordered perimeter vertices for [CustomPlaceShape.BOX] (4 corners)
     * or [CustomPlaceShape.POLYGON] (3+ vertices), or empty for [CustomPlaceShape.CIRCLE].
     */
    fun resolvedBoundaryVertices(): List<PlaceVertex> = when (effectiveShape) {
        CustomPlaceShape.CIRCLE -> emptyList()
        CustomPlaceShape.BOX -> {
            val minLat = vertices.minOf { it.latitude }
            val maxLat = vertices.maxOf { it.latitude }
            val minLon = vertices.minOf { it.longitude }
            val maxLon = vertices.maxOf { it.longitude }
            listOf(
                PlaceVertex(maxLat, minLon),
                PlaceVertex(maxLat, maxLon),
                PlaceVertex(minLat, maxLon),
                PlaceVertex(minLat, minLon)
            )
        }
        CustomPlaceShape.POLYGON -> vertices
    }

    fun contains(lat: Double, lon: Double): Boolean {
        if (!lat.isFinite() || !lon.isFinite()) return false
        return when (effectiveShape) {
            CustomPlaceShape.CIRCLE -> haversineMeters(latitude, longitude, lat, lon) <= radiusMeters
            CustomPlaceShape.BOX -> {
                val minLat = vertices.minOf { it.latitude }
                val maxLat = vertices.maxOf { it.latitude }
                val minLon = vertices.minOf { it.longitude }
                val maxLon = vertices.maxOf { it.longitude }
                lat in minLat..maxLat && lon in minLon..maxLon
            }
            CustomPlaceShape.POLYGON -> pointInPolygon(lat, lon, vertices)
        }
    }

    /**
     * Approximate footprint area in square meters, used for UI labels and ranking nested places
     * so more specific areas take precedence over broader regions.
     */
    fun estimatedAreaSquareMeters(): Double = when (effectiveShape) {
        CustomPlaceShape.CIRCLE -> PI * radiusMeters * radiusMeters
        CustomPlaceShape.BOX -> {
            val minLat = vertices.minOf { it.latitude }
            val maxLat = vertices.maxOf { it.latitude }
            val minLon = vertices.minOf { it.longitude }
            val maxLon = vertices.maxOf { it.longitude }
            val midLat = 0.5 * (minLat + maxLat)
            val heightM = haversineMeters(minLat, minLon, maxLat, minLon)
            val widthM = haversineMeters(midLat, minLon, midLat, maxLon)
            (widthM * heightM).coerceAtLeast(1.0)
        }
        CustomPlaceShape.POLYGON -> polygonAreaSquareMeters(vertices).coerceAtLeast(1.0)
    }

    companion object {
        fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val r = 6_371_000.0
            val dLat = Math.toRadians(lat2 - lat1)
            val dLon = Math.toRadians(lon2 - lon1)
            val a = sin(dLat / 2).pow(2) +
                cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
            return 2.0 * r * atan2(sqrt(a), sqrt((1.0 - a).coerceAtLeast(0.0)))
        }

        fun computeCentroid(vertices: List<PlaceVertex>): PlaceVertex? {
            if (vertices.isEmpty()) return null
            val avgLat = vertices.sumOf { it.latitude } / vertices.size
            val avgLon = vertices.sumOf { it.longitude } / vertices.size
            return PlaceVertex(avgLat, avgLon)
        }

        /**
         * Ray-casting point-in-polygon check with a fast bounding-box pre-filter.
         */
        fun pointInPolygon(lat: Double, lon: Double, polygon: List<PlaceVertex>): Boolean {
            if (polygon.size < 3) return false
            var minLat = Double.POSITIVE_INFINITY
            var maxLat = Double.NEGATIVE_INFINITY
            var minLon = Double.POSITIVE_INFINITY
            var maxLon = Double.NEGATIVE_INFINITY
            for (v in polygon) {
                if (v.latitude < minLat) minLat = v.latitude
                if (v.latitude > maxLat) maxLat = v.latitude
                if (v.longitude < minLon) minLon = v.longitude
                if (v.longitude > maxLon) maxLon = v.longitude
            }
            if (lat < minLat || lat > maxLat || lon < minLon || lon > maxLon) return false

            var inside = false
            var j = polygon.lastIndex
            for (i in polygon.indices) {
                val yi = polygon[i].latitude
                val xi = polygon[i].longitude
                val yj = polygon[j].latitude
                val xj = polygon[j].longitude
                val intersects = ((yi > lat) != (yj > lat)) &&
                    (lon < (xj - xi) * (lat - yi) / ((yj - yi).takeIf { abs(it) > 1e-12 } ?: 1e-12) + xi)
                if (intersects) inside = !inside
                j = i
            }
            return inside
        }

        /**
         * Shoelace area in local equirectangular meters around the polygon's centroid.
         */
        fun polygonAreaSquareMeters(polygon: List<PlaceVertex>): Double {
            if (polygon.size < 3) return 0.0
            val refLat = polygon.sumOf { it.latitude } / polygon.size
            val refLon = polygon.sumOf { it.longitude } / polygon.size
            val cosRef = cos(Math.toRadians(refLat)).coerceAtLeast(0.05)
            val metersPerDegLat = 111_320.0
            val metersPerDegLon = 111_320.0 * cosRef
            var sum = 0.0
            for (i in polygon.indices) {
                val p1 = polygon[i]
                val p2 = polygon[(i + 1) % polygon.size]
                val x1 = (p1.longitude - refLon) * metersPerDegLon
                val y1 = (p1.latitude - refLat) * metersPerDegLat
                val x2 = (p2.longitude - refLon) * metersPerDegLon
                val y2 = (p2.latitude - refLat) * metersPerDegLat
                sum += (x1 * y2) - (x2 * y1)
            }
            return abs(sum) * 0.5
        }
    }
}

/**
 * Local-first store for named custom places on the Photo Map (circle, box, or polygon).
 */
class CustomPlaceStore private constructor(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _places = MutableStateFlow(loadFromPrefs())
    val places: StateFlow<List<CustomMapPlace>> = _places.asStateFlow()

    fun getPlaces(): List<CustomMapPlace> = _places.value

    fun addPlace(
        name: String,
        latitude: Double,
        longitude: Double,
        radiusMeters: Double = 500.0,
        shape: CustomPlaceShape = CustomPlaceShape.CIRCLE,
        vertices: List<PlaceVertex> = emptyList()
    ): CustomMapPlace {
        val sanitized = sanitizePlace(
            CustomMapPlace(
                name = name,
                latitude = latitude,
                longitude = longitude,
                radiusMeters = radiusMeters,
                shape = shape,
                vertices = vertices
            )
        )
        val updated = _places.value + sanitized
        persist(updated)
        return sanitized
    }

    fun updatePlace(updatedPlace: CustomMapPlace) {
        val updated = _places.value.map {
            if (it.id == updatedPlace.id) {
                sanitizePlace(updatedPlace, fallbackName = it.name)
            } else it
        }
        persist(updated)
    }

    fun restorePlace(place: CustomMapPlace) {
        val sanitized = sanitizePlace(place)
        val existing = _places.value
        val updated = if (existing.any { it.id == sanitized.id }) {
            existing.map { if (it.id == sanitized.id) sanitized else it }
        } else {
            existing + sanitized
        }
        persist(updated)
    }

    fun deletePlace(placeId: String) {
        persist(_places.value.filterNot { it.id == placeId })
    }

    fun findMatchingPlace(latitude: Double, longitude: Double): CustomMapPlace? =
        _places.value
            .filter { it.contains(latitude, longitude) }
            .minByOrNull { it.estimatedAreaSquareMeters() }

    fun findAllMatchingPlaces(latitude: Double, longitude: Double): List<CustomMapPlace> =
        _places.value
            .filter { it.contains(latitude, longitude) }
            .sortedBy { it.estimatedAreaSquareMeters() }

    fun searchByName(query: String): List<CustomMapPlace> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        return _places.value
            .mapNotNull { place ->
                val score = FuzzySearchMatcher.score(place.name, q)
                if (score > 0 || place.name.contains(q, ignoreCase = true)) {
                    place to maxOf(score, 1)
                } else {
                    null
                }
            }
            .sortedByDescending { it.second }
            .map { it.first }
    }

    private fun sanitizePlace(place: CustomMapPlace, fallbackName: String = "Custom Place"): CustomMapPlace {
        val cleanName = place.name.trim().ifBlank { fallbackName }
        val cleanVertices = place.vertices.filter { it.latitude.isFinite() && it.longitude.isFinite() }
        val effective = when (place.shape) {
            CustomPlaceShape.CIRCLE -> CustomPlaceShape.CIRCLE
            CustomPlaceShape.BOX -> if (cleanVertices.size >= 2) CustomPlaceShape.BOX else CustomPlaceShape.CIRCLE
            CustomPlaceShape.POLYGON -> if (cleanVertices.size >= 3) CustomPlaceShape.POLYGON else CustomPlaceShape.CIRCLE
        }
        val storedVertices = when (effective) {
            CustomPlaceShape.CIRCLE -> emptyList()
            CustomPlaceShape.BOX -> {
                val minLat = cleanVertices.minOf { it.latitude }
                val maxLat = cleanVertices.maxOf { it.latitude }
                val minLon = cleanVertices.minOf { it.longitude }
                val maxLon = cleanVertices.maxOf { it.longitude }
                listOf(PlaceVertex(minLat, minLon), PlaceVertex(maxLat, maxLon))
            }
            CustomPlaceShape.POLYGON -> cleanVertices
        }
        val centroid = if (effective != CustomPlaceShape.CIRCLE) {
            CustomMapPlace.computeCentroid(storedVertices)
        } else null
        return place.copy(
            name = cleanName,
            latitude = centroid?.latitude ?: place.latitude,
            longitude = centroid?.longitude ?: place.longitude,
            radiusMeters = place.radiusMeters.coerceIn(MIN_RADIUS_METERS, MAX_RADIUS_METERS),
            shape = effective,
            vertices = storedVertices
        )
    }

    private fun loadFromPrefs(): List<CustomMapPlace> {
        val raw = prefs.getString(KEY_PLACES_JSON, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id", "").ifBlank { UUID.randomUUID().toString() }
                    val name = obj.optString("name", "").trim()
                    if (name.isEmpty()) continue
                    val lat = obj.optDouble("lat", Double.NaN)
                    val lon = obj.optDouble("lon", Double.NaN)
                    val radius = obj.optDouble("radius", 500.0)
                    val shape = CustomPlaceShape.fromStorage(obj.optString("shape", "CIRCLE"))
                    val verticesArr = obj.optJSONArray("vertices")
                    val vertices = if (verticesArr != null) {
                        buildList(verticesArr.length()) {
                            for (j in 0 until verticesArr.length()) {
                                val v = verticesArr.optJSONObject(j) ?: continue
                                val vLat = v.optDouble("lat", Double.NaN)
                                val vLon = v.optDouble("lon", Double.NaN)
                                if (vLat.isFinite() && vLon.isFinite()) {
                                    add(PlaceVertex(vLat, vLon))
                                }
                            }
                        }
                    } else emptyList()

                    if (lat.isFinite() && lon.isFinite()) {
                        add(
                            sanitizePlace(
                                CustomMapPlace(
                                    id = id,
                                    name = name,
                                    latitude = lat,
                                    longitude = lon,
                                    radiusMeters = radius.coerceIn(MIN_RADIUS_METERS, MAX_RADIUS_METERS),
                                    shape = shape,
                                    vertices = vertices
                                ),
                                fallbackName = name
                            )
                        )
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun persist(list: List<CustomMapPlace>) {
        val arr = JSONArray()
        for (p in list) {
            arr.put(
                JSONObject().apply {
                    put("id", p.id)
                    put("name", p.name)
                    put("lat", p.latitude)
                    put("lon", p.longitude)
                    put("radius", p.radiusMeters)
                    put("shape", p.effectiveShape.name)
                    if (p.vertices.isNotEmpty()) {
                        val vArr = JSONArray()
                        for (v in p.vertices) {
                            vArr.put(
                                JSONObject()
                                    .put("lat", v.latitude)
                                    .put("lon", v.longitude)
                            )
                        }
                        put("vertices", vArr)
                    }
                }
            )
        }
        prefs.edit().putString(KEY_PLACES_JSON, arr.toString()).apply()
        _places.value = list
    }

    companion object {
        const val MIN_RADIUS_METERS = 50.0
        const val MAX_RADIUS_METERS = 50_000.0

        private const val PREFS_NAME = "emre_custom_map_places"
        private const val KEY_PLACES_JSON = "places_json"

        @Volatile
        private var instance: CustomPlaceStore? = null

        fun getInstance(context: Context): CustomPlaceStore {
            return instance ?: synchronized(this) {
                instance ?: CustomPlaceStore(context.applicationContext).also { instance = it }
            }
        }
    }
}
