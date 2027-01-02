package com.amresalehin.emre.search

import android.content.Context
import android.location.Geocoder
import com.amresalehin.emre.gallery.map.CustomPlaceStore
import com.amresalehin.emre.gallery.map.PhotoMapLocationCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import com.amresalehin.emre.core.catalog.MediaItem
import kotlinx.coroutines.CancellationException

/**
 * Cache and helper for geocoded place names associated with MediaItem URIs.
 */
object PlaceLocationResolver {
    private const val NEGATIVE_CACHE_SENTINEL = ""
    private val uriToPlaceCache = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val coordBucketToPlaceCache = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val coordBucketToSubtitleCache = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val placeToUrisCache =
        java.util.concurrent.ConcurrentHashMap<String, MutableSet<String>>()
    @Volatile
    private var hydratedFromDisk = false

    fun coordinateBucket(lat: Double, lon: Double): String {
        val latBucket = kotlin.math.round(lat * 100.0).toInt()
        val lonBucket = kotlin.math.round(lon * 100.0).toInt()
        return "$latBucket,$lonBucket"
    }

    fun hasCachedBucket(lat: Double, lon: Double): Boolean =
        coordBucketToPlaceCache.containsKey(coordinateBucket(lat, lon))

    fun getCachedPlaceForPoint(lat: Double, lon: Double): String? {
        val cached = coordBucketToPlaceCache[coordinateBucket(lat, lon)] ?: return null
        return cached.takeIf { it != NEGATIVE_CACHE_SENTINEL && it.isNotBlank() }
    }

    fun getCachedSubtitle(lat: Double, lon: Double): String? {
        val sub = coordBucketToSubtitleCache[coordinateBucket(lat, lon)] ?: return null
        return sub.takeIf { it.isNotBlank() }
    }

    fun bindCachedUriToPlace(uri: String, place: String) {
        cachePlace(uri, place)
    }

    fun hydrateFromDisk(context: Context) {
        if (hydratedFromDisk) return
        synchronized(this) {
            if (hydratedFromDisk) return
            val cache = PhotoMapLocationCache.getInstance(context.applicationContext)
            val buckets = runCatching {
                cache.loadAllGeocodeBuckets()
            }.getOrDefault(emptyMap())
            for ((bucket, entry) in buckets) {
                coordBucketToPlaceCache.putIfAbsent(bucket, entry.placeName)
                if (entry.subtitle.isNotBlank()) {
                    coordBucketToSubtitleCache.putIfAbsent(bucket, entry.subtitle)
                }
            }
            if (coordBucketToPlaceCache.isNotEmpty()) {
                val cachedLocations = runCatching {
                    cache.loadAll()
                }.getOrDefault(emptyMap())
                for ((uri, cached) in cachedLocations) {
                    val point = cached.point ?: continue
                    val place = getCachedPlaceForPoint(point.latitude, point.longitude) ?: continue
                    if (!uriToPlaceCache.containsKey(uri)) {
                        cachePlace(uri, place)
                    }
                }
            }
            hydratedFromDisk = true
        }
    }

    fun clearInMemoryCache() {
        synchronized(this) {
            uriToPlaceCache.clear()
            coordBucketToPlaceCache.clear()
            coordBucketToSubtitleCache.clear()
            placeToUrisCache.clear()
            hydratedFromDisk = false
        }
    }

    fun removeUris(uris: Collection<String>) {
        if (uris.isEmpty()) return
        synchronized(this) {
            for (uri in uris) {
                val place = uriToPlaceCache.remove(uri)
                if (place != null) {
                    val set = placeToUrisCache[place]
                    if (set != null) {
                        set.remove(uri)
                        if (set.isEmpty()) {
                            placeToUrisCache.remove(place)
                        }
                    }
                }
            }
        }
    }

    private fun cachePlace(uri: String, place: String) {
        val normalized = place.trim()
        if (normalized.isEmpty()) return
        val previous = uriToPlaceCache.put(uri, normalized)
        if (previous != null && previous != normalized) {
            placeToUrisCache[previous]?.remove(uri)
        }
        placeToUrisCache.computeIfAbsent(normalized) {
            java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        }.add(uri)
    }

    suspend fun resolvePlace(context: Context, uri: String, lat: Double, lon: Double): String? {
        uriToPlaceCache[uri]?.let { return it }
        hydrateFromDisk(context)
        val bucket = coordinateBucket(lat, lon)
        coordBucketToPlaceCache[bucket]?.let { cached ->
            if (cached == NEGATIVE_CACHE_SENTINEL) return null
            cachePlace(uri, cached)
            return cached
        }
        return withContext(Dispatchers.IO) {
            try {
                if (Geocoder.isPresent()) {
                    val geocoder = Geocoder(context, Locale.getDefault())
                    @Suppress("DEPRECATION")
                    val addresses = geocoder.getFromLocation(lat, lon, 1)
                    val addr = addresses?.firstOrNull()
                    if (addr != null) {
                        val placeName = addr.locality
                            ?: addr.subAdminArea
                            ?: addr.adminArea
                            ?: addr.featureName
                            ?: addr.countryName
                        if (!placeName.isNullOrBlank()) {
                            val trimmed = placeName.trim()
                            val subtitle = listOfNotNull(
                                addr.adminArea?.trim()?.takeIf { it.isNotBlank() && !it.equals(trimmed, ignoreCase = true) },
                                addr.countryName?.trim()?.takeIf { it.isNotBlank() && !it.equals(trimmed, ignoreCase = true) }
                            ).distinct().joinToString(", ")
                            coordBucketToPlaceCache[bucket] = trimmed
                            if (subtitle.isNotBlank()) {
                                coordBucketToSubtitleCache[bucket] = subtitle
                            }
                            cachePlace(uri, trimmed)
                            PhotoMapLocationCache.getInstance(context.applicationContext)
                                .saveGeocodeBucket(bucket, trimmed, subtitle)
                            return@withContext trimmed
                        }
                    }
                }
                coordBucketToPlaceCache.putIfAbsent(bucket, NEGATIVE_CACHE_SENTINEL)
                PhotoMapLocationCache.getInstance(context.applicationContext)
                    .saveGeocodeBucket(bucket, NEGATIVE_CACHE_SENTINEL, "")
                null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                coordBucketToPlaceCache.putIfAbsent(bucket, NEGATIVE_CACHE_SENTINEL)
                null
            }
        }
    }

    /**
     * Reverse-geocodes raw coordinates into a human-readable `(placeName, subtitle)` pair using
     * persisted geocode buckets first and Android [Geocoder] (including sub-locality/neighborhood
     * detail when available) as a fallback, without requiring a media URI.
     */
    suspend fun resolveCoordinatePlace(
        context: Context,
        lat: Double,
        lon: Double
    ): Pair<String, String?>? {
        hydrateFromDisk(context)
        val bucket = coordinateBucket(lat, lon)
        coordBucketToPlaceCache[bucket]?.let { cached ->
            if (cached == NEGATIVE_CACHE_SENTINEL || cached.isBlank()) return null
            return cached to getCachedSubtitle(lat, lon)
        }
        return withContext(Dispatchers.IO) {
            try {
                if (Geocoder.isPresent()) {
                    val geocoder = Geocoder(context, Locale.getDefault())
                    @Suppress("DEPRECATION")
                    val addresses = geocoder.getFromLocation(lat, lon, 1)
                    val addr = addresses?.firstOrNull()
                    if (addr != null) {
                        val subLocality = addr.subLocality?.trim()?.takeIf { it.isNotBlank() }
                        val locality = (addr.locality ?: addr.subAdminArea)?.trim()?.takeIf { it.isNotBlank() }
                        val primary = when {
                            subLocality != null && locality != null && !subLocality.equals(locality, ignoreCase = true) ->
                                "$subLocality, $locality"
                            locality != null -> locality
                            subLocality != null -> subLocality
                            else -> (addr.adminArea ?: addr.featureName ?: addr.countryName)?.trim()?.takeIf { it.isNotBlank() }
                        }
                        if (!primary.isNullOrBlank()) {
                            val subtitle = listOfNotNull(
                                addr.adminArea?.trim()?.takeIf { it.isNotBlank() && !primary.contains(it, ignoreCase = true) },
                                addr.countryName?.trim()?.takeIf { it.isNotBlank() && !primary.contains(it, ignoreCase = true) }
                            ).distinct().joinToString(", ")
                            coordBucketToPlaceCache[bucket] = primary
                            if (subtitle.isNotBlank()) {
                                coordBucketToSubtitleCache[bucket] = subtitle
                            }
                            PhotoMapLocationCache.getInstance(context.applicationContext)
                                .saveGeocodeBucket(bucket, primary, subtitle)
                            return@withContext primary to subtitle.takeIf { it.isNotBlank() }
                        }
                    }
                }
                coordBucketToPlaceCache.putIfAbsent(bucket, NEGATIVE_CACHE_SENTINEL)
                PhotoMapLocationCache.getInstance(context.applicationContext)
                    .saveGeocodeBucket(bucket, NEGATIVE_CACHE_SENTINEL, "")
                null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                coordBucketToPlaceCache.putIfAbsent(bucket, NEGATIVE_CACHE_SENTINEL)
                null
            }
        }
    }

    fun getCachedPlace(uri: String): String? = uriToPlaceCache[uri]

    /**
     * Resolves the best display place name for a media item, treating user-defined
     * custom places as first-class peers (preferred over reverse-geocoded city names).
     */
    fun getCachedEffectivePlace(
        context: Context,
        uri: String,
        cachedLocations: Map<String, PhotoMapLocationCache.CachedLocation>? = null
    ): String? {
        val point = cachedLocations?.get(uri)?.point
        if (point != null) {
            CustomPlaceStore.getInstance(context).findMatchingPlace(point.latitude, point.longitude)
                ?.name?.let { return it }
            getCachedPlace(uri)?.let { return it }
            return getCachedPlaceForPoint(point.latitude, point.longitude)?.also {
                cachePlace(uri, it)
            }
        }
        return getCachedPlace(uri)
    }

    /**
     * Returns all known place names across both reverse-geocoded places and user-defined custom places.
     */
    fun getAllKnownPlaceNames(context: Context): Set<String> {
        val out = LinkedHashSet<String>()
        CustomPlaceStore.getInstance(context).getPlaces().forEach { cp ->
            if (cp.name.isNotBlank()) out.add(cp.name)
        }
        out.addAll(placeToUrisCache.keys)
        for (place in coordBucketToPlaceCache.values) {
            if (place.isNotBlank()) out.add(place)
        }
        return out
    }

    fun searchCachedPlaces(query: String): Map<String, List<String>> {
        val q = query.trim()
        if (q.isEmpty()) return emptyMap()
        val scored = ArrayList<Triple<String, List<String>, Int>>()
        placeToUrisCache.forEach { (place, uris) ->
            if (uris.isNotEmpty()) {
                val matchScore = FuzzySearchMatcher.score(place, q)
                if (matchScore > 0) {
                    scored.add(Triple(place, uris.toList(), matchScore))
                }
            }
        }
        scored.sortByDescending { it.third }
        val matches = LinkedHashMap<String, List<String>>(scored.size)
        for ((place, uris, _) in scored) {
            matches[place] = uris
        }
        return matches
    }
}
