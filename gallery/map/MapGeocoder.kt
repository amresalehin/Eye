package com.amresalehin.emregallery.gallery.map

import android.content.Context
import com.amresalehin.emregallery.core.catalog.MediaItem
import com.amresalehin.emregallery.search.PlaceLocationResolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.osmdroid.util.GeoPoint
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import com.amresalehin.emregallery.core.media.getPlaceDisplayName
import com.amresalehin.emregallery.core.media.reverseGeocodeLocation
import kotlinx.coroutines.CoroutineScope

/**
 * Handles per-media GPS lookup, coordinate-to-place display name resolution,
 * and progressive SQLite-backed reverse geocoding for [PhotoMapViewModel].
 */
internal class PhotoMapPlaceGeocodingCoordinator(
    private val appContext: Context,
    private val scope: CoroutineScope,
    private val customPlaceStore: CustomPlaceStore,
    private val uiState: MutableStateFlow<PhotoMapUiState>
) {
    private val locationCache get() = PhotoMapLocationCache.getInstance(appContext)
    private val placeNameCache = ConcurrentHashMap<String, String>()
    private var geocodePlacesJob: Job? = null

    fun clearPlaceNameCache() {
        placeNameCache.clear()
    }

    fun cancelGeocoding() {
        geocodePlacesJob?.cancel()
        geocodePlacesJob = null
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

        val resolved = getPlaceDisplayName(appContext, point.latitude, point.longitude)
            ?: reverseGeocodeLocation(appContext, point.latitude, point.longitude)
        if (!resolved.isNullOrBlank()) {
            placeNameCache[cacheKey] = resolved
        }
        resolved
    }

    /**
     * Builds reverse-geocoded place groups from [located] using coordinate-bucket caching
     * backed by SQLite so previously resolved places appear immediately and new locations
     * stream in progressively without blocking the UI.
     */
    fun refreshGeocodedPlaces(
        located: List<Pair<MediaItem, GeoPoint>>,
        resolveUncached: Boolean = true
    ) {
        geocodePlacesJob?.cancel()
        if (located.isEmpty()) {
            uiState.update { it.copy(geocodedPlaces = emptyList(), isResolvingPlaces = false) }
            return
        }
        geocodePlacesJob = scope.launch(Dispatchers.IO) {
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
            uiState.update {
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
                uiState.update {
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
}
