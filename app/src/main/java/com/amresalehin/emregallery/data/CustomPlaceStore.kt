package com.amresalehin.emregallery.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import kotlin.math.*

data class CustomMapPlace(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val radiusMeters: Double = 500.0
) {
    fun contains(lat: Double, lon: Double): Boolean =
        haversineMeters(latitude, longitude, lat, lon) <= radiusMeters

    companion object {
        fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val r = 6_371_000.0
            val dLat = Math.toRadians(lat2 - lat1)
            val dLon = Math.toRadians(lon2 - lon1)
            val a = sin(dLat / 2).pow(2) +
                cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
            return 2.0 * r * atan2(sqrt(a), sqrt((1.0 - a).coerceAtLeast(0.0)))
        }
    }
}

/**
 * Local-first store for Ente-style named custom places on the Photo Map (center + radius).
 */
class CustomPlaceStore private constructor(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _places = MutableStateFlow(loadFromPrefs())
    val places: StateFlow<List<CustomMapPlace>> = _places.asStateFlow()

    fun getPlaces(): List<CustomMapPlace> = _places.value

    fun addPlace(name: String, latitude: Double, longitude: Double, radiusMeters: Double = 500.0): CustomMapPlace {
        val cleanName = name.trim().ifBlank { "Custom Place" }
        val place = CustomMapPlace(
            name = cleanName,
            latitude = latitude,
            longitude = longitude,
            radiusMeters = radiusMeters.coerceIn(MIN_RADIUS_METERS, MAX_RADIUS_METERS)
        )
        val updated = _places.value + place
        persist(updated)
        return place
    }

    fun updatePlace(updatedPlace: CustomMapPlace) {
        val updated = _places.value.map {
            if (it.id == updatedPlace.id) {
                updatedPlace.copy(
                    name = updatedPlace.name.trim().ifBlank { it.name },
                    radiusMeters = updatedPlace.radiusMeters.coerceIn(MIN_RADIUS_METERS, MAX_RADIUS_METERS)
                )
            } else it
        }
        persist(updated)
    }

    fun restorePlace(place: CustomMapPlace) {
        val sanitized = place.copy(
            name = place.name.trim().ifBlank { "Custom Place" },
            radiusMeters = place.radiusMeters.coerceIn(MIN_RADIUS_METERS, MAX_RADIUS_METERS)
        )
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
            .minByOrNull { it.radiusMeters }

    fun findAllMatchingPlaces(latitude: Double, longitude: Double): List<CustomMapPlace> =
        _places.value
            .filter { it.contains(latitude, longitude) }
            .sortedBy { it.radiusMeters }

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
                    if (lat.isFinite() && lon.isFinite()) {
                        add(
                            CustomMapPlace(
                                id = id,
                                name = name,
                                latitude = lat,
                                longitude = lon,
                                radiusMeters = radius.coerceIn(MIN_RADIUS_METERS, MAX_RADIUS_METERS)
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
