package com.amresalehin.emregallery.search

import android.content.Context
import android.location.Geocoder
import android.net.Uri
import android.util.Log
import com.amresalehin.emregallery.intelligence.ask.AiMediaAnalysis
import com.amresalehin.emregallery.intelligence.ask.AiMetadataStore
import com.amresalehin.emregallery.people.data.FaceClusterStore
import com.amresalehin.emregallery.people.data.FaceRecognitionSettings
import com.amresalehin.emregallery.people.data.PersonMediaIndex
import com.amresalehin.emregallery.people.data.PersonSummary
import com.amresalehin.emregallery.intelligence.ocr.TesseractOcr
import com.amresalehin.emregallery.intelligence.semantic.ClipOnnxEngine
import com.amresalehin.emregallery.intelligence.semantic.MediaKnowledgeEmbedder
import com.amresalehin.emregallery.intelligence.semantic.MediaKnowledgeStore
import com.amresalehin.emregallery.intelligence.semantic.SemanticEmbeddingStore
import com.amresalehin.emregallery.intelligence.semantic.SemanticIndexingSettings
import com.amresalehin.emregallery.intelligence.semantic.SemanticModelManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import com.amresalehin.emregallery.core.catalog.CustomAlbum
import com.amresalehin.emregallery.core.catalog.MediaColorPaletteStore
import com.amresalehin.emregallery.core.catalog.MediaItem
import com.amresalehin.emregallery.core.catalog.MediaNoteStore
import com.amresalehin.emregallery.core.catalog.MetadataNameNormalizer
import com.amresalehin.emregallery.core.catalog.RandomSortOrder
import com.amresalehin.emregallery.core.media.ExifMetadataCache
import com.amresalehin.emregallery.core.media.MediaClassifier
import com.amresalehin.emregallery.gallery.map.CustomMapPlace
import com.amresalehin.emregallery.gallery.map.CustomPlaceStore
import com.amresalehin.emregallery.gallery.map.PhotoMapLocationCache

enum class SuggestionType {
    RECENT,
    PERSON,
    PLACE,
    ALBUM,
    FILE,
    TAG,
    DOCUMENT,
    AI_MEDIA,
    OPERATOR
}

data class SearchSuggestion(
    val id: String,
    val type: SuggestionType,
    val title: String,
    val subtitle: String? = null,
    val thumbnailUri: String? = null,
    val isPersonPortrait: Boolean = false,
    val personFaceIndex: Int? = null,
    val personEngineId: String? = null,
    val targetQuery: String? = null,
    val targetFilter: SearchFilterState? = null
)

data class DiscoveryCategory(
    val id: String,
    val title: String,
    val itemCount: Int,
    val sampleUris: List<String>,
    val queryAction: String? = null,
    val filterAction: SearchFilterState? = null
)

data class DiscoveryEntityItem(
    val id: String,
    val title: String,
    val subtitle: String? = null,
    val thumbnailUri: String? = null,
    val isPerson: Boolean = false,
    val personFaceIndex: Int? = null,
    val queryAction: String? = null,
    val filterAction: SearchFilterState? = null,
    val personEngineId: String? = null
)

enum class MediaTypeFilter(val label: String) {
    ALL("All media"),
    PHOTOS("Images"),
    VIDEOS("Videos"),
    GIFS("Gifs");

    companion object {
        val IMAGES = PHOTOS
    }
}

enum class GpsFilter(val label: String) {
    ALL("All"),
    HAS_GPS("With Location"),
    NO_GPS("Without Location")
}

enum class OcrTextFilter(val label: String) {
    ALL("All"),
    HAS_TEXT("Text"),
    NO_TEXT("Without Text")
}

enum class FaceFilter(val label: String) {
    ALL("All"),
    HAS_FACE("Face"),
    NO_FACE("No Face")
}

enum class AiFilter(val label: String) {
    ALL("All"),
    AI_ANALYZED("AI Analyzed"),
    NOT_ANALYZED("Not Analyzed")
}

sealed class TimeRangeFilter(val label: String) {
    object AllTime : TimeRangeFilter("Time")
    object Last30Days : TimeRangeFilter("Last 30 days")
    object Last90Days : TimeRangeFilter("Last 90 days")
    data class Custom(val startMillis: Long, val endMillis: Long) : TimeRangeFilter("Custom date")
}

enum class SearchSortMode(val label: String) {
    RELEVANCE("Most relevant"),
    NEWEST_FIRST("Newest first"),
    OLDEST_FIRST("Oldest first"),
    NAME("Name A–Z")
}

enum class SearchViewMode(val label: String) {
    MASONRY("Masonry"),
    MOSAIC("Mosaic"),
    GRID("Square grid"),
    LIST("List")
}

enum class SearchMatchCategory(val label: String) {
    FILENAME_FOLDER("Filename & Folder"),
    TEXT_OCR("Text / OCR"),
    AI_TAGS("AI & Tags"),
    VISUAL_SEMANTIC("Visual & Knowledge"),
    PEOPLE("People"),
    LOCATION("Places"),
    NOTES("Notes"),
    COLOR("Color")
}

data class SearchFilterState(
    val mediaType: MediaTypeFilter = MediaTypeFilter.ALL,
    val timeRange: TimeRangeFilter = TimeRangeFilter.AllTime,
    val favoritesOnly: Boolean = false,
    val selectedAlbumId: String? = null,
    val selectedPersonId: String? = null,
    val selectedPlace: String? = null,
    val selectedCustomPlaceId: String? = null,
    val selectedTag: String? = null,
    val gpsFilter: GpsFilter = GpsFilter.ALL,
    val ocrTextFilter: OcrTextFilter = OcrTextFilter.ALL,
    val faceFilter: FaceFilter = FaceFilter.ALL,
    val aiFilter: AiFilter = AiFilter.ALL,
    val selectedAiCollection: String? = null,
    val selectedColor: String? = null
) {
    val isDefault: Boolean
        get() = mediaType == MediaTypeFilter.ALL &&
                timeRange is TimeRangeFilter.AllTime &&
                !favoritesOnly &&
                selectedAlbumId == null &&
                selectedPersonId == null &&
                selectedPlace == null &&
                selectedCustomPlaceId == null &&
                selectedTag == null &&
                gpsFilter == GpsFilter.ALL &&
                ocrTextFilter == OcrTextFilter.ALL &&
                faceFilter == FaceFilter.ALL &&
                aiFilter == AiFilter.ALL &&
                selectedAiCollection == null &&
                selectedColor == null

    val activeFilterCount: Int
        get() {
            var count = 0
            if (mediaType != MediaTypeFilter.ALL) count++
            if (timeRange !is TimeRangeFilter.AllTime) count++
            if (favoritesOnly) count++
            if (selectedAlbumId != null) count++
            if (selectedPersonId != null) count++
            if (selectedPlace != null || selectedCustomPlaceId != null) count++
            if (selectedTag != null) count++
            if (gpsFilter != GpsFilter.ALL) count++
            if (ocrTextFilter != OcrTextFilter.ALL) count++
            if (faceFilter != FaceFilter.ALL) count++
            if (aiFilter != AiFilter.ALL) count++
            if (selectedAiCollection != null) count++
            if (selectedColor != null) count++
            return count
        }
}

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

/**
 * Fast in-memory and database-backed search indexing and matching engine.
 */
private const val SEARCH_ENGINE_TAG = "SearchEngine"
@Volatile private var lastDiscoveryData: DiscoveryData? = null

class SearchEngine(private val context: Context) {

    private val appContext = context.applicationContext
    private val faceStore get() = FaceClusterStore.getInstance(appContext)
    private val locationCache get() = PhotoMapLocationCache.getInstance(appContext)
    private val aiStore get() = AiMetadataStore.getInstance(appContext)
    private val exifCache get() = ExifMetadataCache.getInstance(appContext)
    private val semanticStore get() = SemanticEmbeddingStore.getInstance(appContext)
    private val knowledgeStore get() = MediaKnowledgeStore.getInstance(appContext)

    private inline fun <T> runCatchingNonCancellation(block: () -> T): Result<T> =
        try {
            Result.success(block())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            Result.failure(t)
        }

    companion object {
        private const val MAX_DISCOVERY_GEOCODE_LOOKUPS = 15
        private val WHITESPACE_REGEX = Regex("\\s+")

        internal fun normalizeSemanticSimilarity(
            sim: Float,
            minSim: Float,
            maxExpectedSim: Float
        ): Float {
            if (!sim.isFinite()) return 0f
            val span = (maxExpectedSim - minSim).coerceAtLeast(0.05f)
            return ((sim - minSim) / span).coerceIn(0f, 1f)
        }

        fun clearDiscoveryCache() {
            lastDiscoveryData = null
        }

        fun isGif(item: MediaItem): Boolean = MediaClassifier.isGif(item)
    }
    /**
     * Builds real discovery sections for State A (Search opened, no query entered).
     * OMIT categories and sections for which the library has no data!
     */
    /**
     * Pure in-memory discovery pass (<3ms) for instant rendering the moment the search bar is tapped,
     * before SQLite-backed People, Places, Documents, and AI counts finish loading.
     */
    fun getInstantDiscoveryContent(
        media: List<MediaItem>,
        customAlbums: List<CustomAlbum>,
        customTagsMap: Map<String, Set<String>>,
        favourites: Set<String>
    ): DiscoveryData {
        val nonTrashMedia = media.filterNot { it.isTrashed }
        val albumItems = customAlbums.filter { it.mediaUris.isNotEmpty() }.map { album ->
            val albumCount = album.mediaUris.size
            DiscoveryEntityItem(
                id = album.id,
                title = album.name,
                subtitle = if (albumCount == 1) "1 item" else "$albumCount items",
                thumbnailUri = album.mediaUris.firstOrNull(),
                queryAction = album.name,
                filterAction = SearchFilterState(selectedAlbumId = album.id)
            )
        }
        val folderItems = nonTrashMedia.groupBy { it.relativePath.trim().trim('/') }
            .entries
            .filter { it.value.isNotEmpty() }
            .sortedWith(
                compareByDescending<Map.Entry<String, List<MediaItem>>> { it.value.size }
                    .thenBy { it.key.lowercase(Locale.ROOT) }
            )
            .map { (folderPath, folderMedia) ->
                val folderName = folderPath.substringAfterLast('/').ifBlank { "Internal storage" }
                DiscoveryEntityItem(
                    id = "folder_$folderPath",
                    title = folderName,
                    subtitle = "${folderMedia.size} items · ${folderPath.ifBlank { "Internal storage" }}",
                    thumbnailUri = folderMedia.firstOrNull()?.uri,
                    filterAction = SearchFilterState(selectedAlbumId = "folder:$folderPath")
                )
            }
        val tagCounts = mutableMapOf<String, MutableList<MediaItem>>()
        for (item in nonTrashMedia) {
            val tags = customTagsMap[item.uri] ?: continue
            for (t in tags) {
                if (t.isNotBlank()) tagCounts.getOrPut(t) { mutableListOf() }.add(item)
            }
        }
        val tagItems = tagCounts.entries.sortedByDescending { it.value.size }.take(8).map { (tag, items) ->
            DiscoveryEntityItem(
                id = "tag_$tag",
                title = tag,
                subtitle = "${items.size} items",
                thumbnailUri = items.firstOrNull()?.uri,
                queryAction = tag,
                filterAction = SearchFilterState(selectedTag = tag)
            )
        }
        val categories = mutableListOf<DiscoveryCategory>()
        val photos = nonTrashMedia.filterNot { it.isVideo || isGif(it) }
        if (photos.isNotEmpty()) {
            categories.add(
                DiscoveryCategory(
                    id = "cat_photos",
                    title = "Photos",
                    itemCount = photos.size,
                    sampleUris = photos.take(3).map { it.uri },
                    filterAction = SearchFilterState(mediaType = MediaTypeFilter.PHOTOS)
                )
            )
        }
        val videos = nonTrashMedia.filter { it.isVideo }
        if (videos.isNotEmpty()) {
            categories.add(
                DiscoveryCategory(
                    id = "cat_videos",
                    title = "Videos",
                    itemCount = videos.size,
                    sampleUris = videos.take(3).map { it.uri },
                    filterAction = SearchFilterState(mediaType = MediaTypeFilter.VIDEOS)
                )
            )
        }
        if (favourites.isNotEmpty()) {
            val favItems = nonTrashMedia.filter { it.uri in favourites }
            if (favItems.isNotEmpty()) {
                categories.add(
                    DiscoveryCategory(
                        id = "cat_favs",
                        title = "Favorites",
                        itemCount = favItems.size,
                        sampleUris = favItems.take(3).map { it.uri },
                        filterAction = SearchFilterState(favoritesOnly = true)
                    )
                )
            }
        }
        val cached = lastDiscoveryData
        return DiscoveryData(
            categories = categories,
            people = cached?.people.orEmpty(),
            places = cached?.places.orEmpty(),
            albums = albumItems,
            folders = folderItems,
            tags = tagItems
        )
    }

    suspend fun getDiscoveryContent(
        media: List<MediaItem>,
        customAlbums: List<CustomAlbum>,
        customTagsMap: Map<String, Set<String>>,
        customPeopleMap: Map<String, Set<String>>,
        favourites: Set<String>,
        faceEngineId: String = FaceRecognitionSettings.getActiveEngine(context)
    ): DiscoveryData = withContext(Dispatchers.IO) {
        val nonTrashMedia = media.filterNot { it.isTrashed }
        val photoMedia = nonTrashMedia.filterNot { it.isVideo }
        val visiblePhotoUris = photoMedia.map { it.uri }.distinct()
        // Photo counts are optional display metadata only; they never determine
        // whether a face-card person is included in Search discovery.
        val personPhotoCounts = runCatchingNonCancellation {
            faceStore.personMediaIndex(faceEngineId, visiblePhotoUris)
        }.onFailure { error ->
            Log.w(SEARCH_ENGINE_TAG, "Unable to calculate optional People photo counts", error)
        }.getOrDefault(emptyMap())

        // Use the exact people source used by AlbumsScreen's face card, honoring
        // per-person granular search privacy (`allowSearch`).
        val personSummaries = try {
            faceStore.loadVisiblePeopleCached(faceEngineId)
                .filter { it.allowSearch }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.e(SEARCH_ENGINE_TAG, "Unable to load People discovery for face engine $faceEngineId", error)
            emptyList()
        }

        val peopleItems = mutableListOf<DiscoveryEntityItem>()
        for (summary in personSummaries) {
            val photoCount = personPhotoCounts[summary.id]?.mediaUris?.size ?: 0
            peopleItems.add(
                DiscoveryEntityItem(
                    id = summary.id,
                    title = summary.displayName.takeIf { summary.isNamed }.orEmpty(),
                    subtitle = when (photoCount) {
                        1 -> "1 photo"
                        in 2..Int.MAX_VALUE -> "$photoCount photos"
                        else -> null
                    },
                    thumbnailUri = summary.portraitUri ?: summary.sampleUri,
                    isPerson = true,
                    personFaceIndex = summary.portraitFaceIndex,
                    personEngineId = summary.engineId.ifBlank { faceEngineId },
                    filterAction = SearchFilterState(selectedPersonId = summary.id)
                )
            )
        }

        // Custom people labels follow PeopleScreen's photo-only scope as well.
        val customPersonNames = customPeopleMap.values.asSequence()
            .flatten()
            .filter { it.isNotBlank() }
            .distinct()
            .toList()
        for (name in customPersonNames) {
            if (peopleItems.none { it.title.equals(name, ignoreCase = true) }) {
                val matchingPhotos = photoMedia.filter { customPeopleMap[it.uri]?.contains(name) == true }
                if (matchingPhotos.isNotEmpty()) {
                    val photoCount = matchingPhotos.size
                    peopleItems.add(
                        DiscoveryEntityItem(
                            id = "custom_person_$name",
                            title = name,
                            subtitle = if (photoCount == 1) "1 photo" else "$photoCount photos",
                            thumbnailUri = matchingPhotos.firstOrNull()?.uri,
                            isPerson = true,
                            queryAction = name,
                            filterAction = SearchFilterState(selectedPersonId = "name:$name")
                        )
                    )
                }
            }
        }

        // 2. Real Places from CustomPlaceStore (keyed by stable ID) AND PhotoMapLocationCache (reverse-geocoded)
        PlaceLocationResolver.hydrateFromDisk(context)
        val cachedLocations = runCatching { locationCache.loadAll() }.getOrDefault(emptyMap())
        val locatedMedia = nonTrashMedia.filter { item -> cachedLocations[item.uri]?.point != null }
        val placeItems = mutableListOf<DiscoveryEntityItem>()

        // 2a. User-defined custom places keyed strictly by ID (including 0-photo places so they remain discoverable,
        // and never hiding reverse-geocoded cities that happen to share the same display name).
        val customPlaces = CustomPlaceStore.getInstance(context).getPlaces()
        val customDiscoveryCandidates = customPlaces.map { cp ->
            val matching = locatedMedia.filter { item ->
                val pt = cachedLocations[item.uri]?.point ?: return@filter false
                cp.contains(pt.latitude, pt.longitude)
            }
            val countText = when (matching.size) {
                0 -> "0 items · Custom place"
                1 -> "1 item · Custom place"
                else -> "${matching.size} items · Custom place"
            }
            matching.size to DiscoveryEntityItem(
                id = "custom_place_${cp.id}",
                title = cp.name,
                subtitle = countText,
                thumbnailUri = matching.firstOrNull()?.uri,
                queryAction = cp.name,
                filterAction = SearchFilterState(selectedPlace = cp.name, selectedCustomPlaceId = cp.id)
            )
        }

        // 2b. Check reverse-geocoded places using coordinate-bucket caching and a per-pass lookup cap
        // so opening Search never stalls on hundreds of sequential Geocoder IPC calls.
        val geoPlaceGroups = LinkedHashMap<String, MutableList<MediaItem>>()
        var newGeocodeLookups = 0
        for (item in locatedMedia) {
            val point = cachedLocations[item.uri]?.point ?: continue
            val existingCached = PlaceLocationResolver.getCachedPlace(item.uri)
            val placeName = if (existingCached != null) {
                existingCached
            } else if (PlaceLocationResolver.hasCachedBucket(point.latitude, point.longitude)) {
                PlaceLocationResolver.resolvePlace(context, item.uri, point.latitude, point.longitude)
            } else if (newGeocodeLookups < MAX_DISCOVERY_GEOCODE_LOOKUPS) {
                newGeocodeLookups++
                PlaceLocationResolver.resolvePlace(context, item.uri, point.latitude, point.longitude)
            } else {
                null
            }
            if (!placeName.isNullOrBlank()) {
                geoPlaceGroups.getOrPut(placeName) { mutableListOf() }.add(item)
            }
        }

        val geoDiscoveryCandidates = geoPlaceGroups.entries.map { (placeName, items) ->
            items.size to DiscoveryEntityItem(
                id = "geo_place_$placeName",
                title = placeName,
                subtitle = if (items.size == 1) "1 item" else "${items.size} items",
                thumbnailUri = items.firstOrNull()?.uri,
                queryAction = placeName,
                filterAction = SearchFilterState(selectedPlace = placeName)
            )
        }

        (customDiscoveryCandidates + geoDiscoveryCandidates)
            .sortedWith(compareByDescending<Pair<Int, DiscoveryEntityItem>> { it.first }.thenBy { it.second.title.lowercase(Locale.ROOT) })
            .take(12)
            .forEach { (_, item) -> placeItems.add(item) }

        // 3. Real Albums
        val albumItems = mutableListOf<DiscoveryEntityItem>()
        for (album in customAlbums.filter { it.mediaUris.isNotEmpty() }) {
            val sampleUri = album.mediaUris.firstOrNull()
            albumItems.add(
                DiscoveryEntityItem(
                    id = album.id,
                    title = album.name,
                    subtitle = "${album.mediaUris.size} items",
                    thumbnailUri = sampleUri,
                    queryAction = album.name,
                    filterAction = SearchFilterState(selectedAlbumId = album.id)
                )
            )
        }

        // 4. Device folders are a separate discovery section, never mixed into Albums.
        // Group by the complete relative path so two folders with the same leaf name remain
        // distinct (for example, DCIM/Camera and Pictures/Camera).
        val folderGroups = nonTrashMedia.groupBy {
            it.relativePath.trim().trim('/')
        }.filter { it.value.isNotEmpty() }

        val folderItems = folderGroups.entries
            .sortedWith(
                compareByDescending<Map.Entry<String, List<MediaItem>>> { it.value.size }
                    .thenBy { it.key.lowercase(Locale.ROOT) }
            )
            .map { (folderPath, folderMedia) ->
                val folderName = folderPath.substringAfterLast('/').ifBlank { "Internal storage" }
                DiscoveryEntityItem(
                    id = "folder_$folderPath",
                    title = folderName,
                    subtitle = "${folderMedia.size} items · ${folderPath.ifBlank { "Internal storage" }}",
                    thumbnailUri = folderMedia.firstOrNull()?.uri,
                    filterAction = SearchFilterState(selectedAlbumId = "folder:$folderPath")
                )
            }

        // 4. Things / Tags
        val tagCounts = mutableMapOf<String, MutableList<MediaItem>>()
        for (item in nonTrashMedia) {
            val tags = customTagsMap[item.uri] ?: emptySet()
            for (t in tags) {
                if (t.isNotBlank()) {
                    tagCounts.getOrPut(t) { mutableListOf() }.add(item)
                }
            }
        }

        val tagItems = tagCounts.entries.sortedByDescending { it.value.size }.take(8).map { (tag, items) ->
            DiscoveryEntityItem(
                id = "tag_$tag",
                title = tag,
                subtitle = "${items.size} items",
                thumbnailUri = items.firstOrNull()?.uri,
                queryAction = tag,
                filterAction = SearchFilterState(selectedTag = tag)
            )
        }

        // 4b. AI analysis status is used by the analyzed-media category shortcut.
        val aiAnalyses = runCatching { aiStore.getAllCompleted() }.getOrDefault(emptyMap())

        // 5. Category Shortcuts: Photos, Videos, Documents (OCR text items), AI Analyzed, Favourites
        val categories = mutableListOf<DiscoveryCategory>()
        val photos = nonTrashMedia.filterNot { it.isVideo || isGif(it) }
        if (photos.isNotEmpty()) {
            categories.add(
                DiscoveryCategory(
                    id = "cat_photos",
                    title = "Photos",
                    itemCount = photos.size,
                    sampleUris = photos.take(3).map { it.uri },
                    filterAction = SearchFilterState(mediaType = MediaTypeFilter.PHOTOS)
                )
            )
        }

        val videos = nonTrashMedia.filter { it.isVideo }
        if (videos.isNotEmpty()) {
            categories.add(
                DiscoveryCategory(
                    id = "cat_videos",
                    title = "Videos",
                    itemCount = videos.size,
                    sampleUris = videos.take(3).map { it.uri },
                    filterAction = SearchFilterState(mediaType = MediaTypeFilter.VIDEOS)
                )
            )
        }

        // Documents: single bulk SQLite lookup of photos that actually contain recognized OCR text
        val ocrUrisWithText = runCatchingNonCancellation {
            com.amresalehin.emregallery.intelligence.ocr.OcrResultStore.get(context).mediaUrisWithText()
        }.getOrDefault(emptySet())
        val documentItems = if (ocrUrisWithText.isEmpty()) {
            emptyList()
        } else {
            nonTrashMedia.filter { it.uri in ocrUrisWithText }
        }
        if (documentItems.isNotEmpty()) {
            categories.add(
                DiscoveryCategory(
                    id = "cat_docs",
                    title = "Documents",
                    itemCount = documentItems.size,
                    sampleUris = documentItems.take(3).map { it.uri },
                    filterAction = SearchFilterState(ocrTextFilter = OcrTextFilter.HAS_TEXT)
                )
            )
        }

        val aiAnalyzedItems = nonTrashMedia.filter { it.uri in aiAnalyses }
        if (aiAnalyzedItems.isNotEmpty()) {
            categories.add(
                DiscoveryCategory(
                    id = "cat_ai",
                    title = "AI Analyzed",
                    itemCount = aiAnalyzedItems.size,
                    sampleUris = aiAnalyzedItems.take(3).map { it.uri },
                    queryAction = "AI Analyzed",
                    filterAction = SearchFilterState(aiFilter = AiFilter.AI_ANALYZED)
                )
            )
        }

        if (favourites.isNotEmpty()) {
            val favItems = nonTrashMedia.filter { it.uri in favourites }
            if (favItems.isNotEmpty()) {
                categories.add(
                    DiscoveryCategory(
                        id = "cat_favs",
                        title = "Favorites",
                        itemCount = favItems.size,
                        sampleUris = favItems.take(3).map { it.uri },
                        filterAction = SearchFilterState(favoritesOnly = true)
                    )
                )
            }
        }

        DiscoveryData(
            categories = categories,
            people = peopleItems,
            places = placeItems,
            albums = albumItems,
            folders = folderItems,
            tags = tagItems
        ).also { lastDiscoveryData = it }
    }

    private data class LiveSuggestionIndexHits(
        val people: List<PersonSummary>,
        val ocrUris: Set<String>,
        val aiMatches: Map<String, AiMediaAnalysis>
    )

    /**
     * Computes live suggestions (State B) while actively typing.
     * Rule: at most 1–2 suggestions per category, and only categories that have real matches.
     */
    suspend fun getLiveSuggestions(
        query: String,
        media: List<MediaItem>,
        recentSearches: List<String>,
        customAlbums: List<CustomAlbum>,
        customTagsMap: Map<String, Set<String>>,
        customPeopleMap: Map<String, Set<String>>,
        mediaByUri: Map<String, MediaItem>? = null,
        faceEngineId: String = FaceRecognitionSettings.getActiveEngine(context)
    ): List<SearchSuggestion> = withContext(Dispatchers.IO) {
        val q = query.trim()
        if (q.isEmpty()) return@withContext emptyList()

        val suggestions = mutableListOf<SearchSuggestion>()
        val nonTrashMedia = media.filterNot { it.isTrashed }
        val mediaLookup = if (mediaByUri != null) {
            mediaByUri.filterValues { !it.isTrashed }
        } else {
            nonTrashMedia.associateBy { it.uri }
        }
        val parsed = SearchQueryParser.parse(q)
        val completion = SearchQueryParser.inspectCompletion(query)
        val effectiveQuery = if (parsed.hasStructuredOperators) parsed.freeTextQuery else q

        // When typing a structured operator value (e.g. `year:`, `month: m`, `year:2026, tag: bo`),
        // prioritize fast, real-library contextual operator suggestions without noisy raw-query FTS hits.
        if (completion != null && completion.hasColon) {
            val personSummaries = if (completion.canonicalKey == SearchOperatorKey.PERSON) {
                runCatching {
                    faceStore.loadVisiblePeopleCached(faceEngineId)
                        .filter { it.allowSearch }
                }.getOrDefault(emptyList())
            } else {
                emptyList()
            }
            val operatorSuggestions = buildOperatorSuggestions(
                completion = completion,
                media = media,
                customAlbums = customAlbums,
                customTagsMap = customTagsMap,
                customPeopleMap = customPeopleMap,
                personSummaries = personSummaries
            )
            if (operatorSuggestions.isNotEmpty()) {
                return@withContext operatorSuggestions
            }
        }

        if (completion != null && !completion.hasColon) {
            suggestions.addAll(
                buildOperatorKeySuggestions(completion).take(2)
            )
        }

        if (effectiveQuery.isBlank()) {
            return@withContext suggestions
        }

        // These independent local indexes are queried concurrently. Results are then
        // assembled on this I/O dispatcher without scanning the media list.
        val liveIndexHits = coroutineScope {
            val people = async { runCatchingNonCancellation {
                faceStore.loadVisiblePeopleCached(faceEngineId)
                    .filter { it.allowSearch }
            }.getOrDefault(emptyList()) }
            val ocr = async { runCatchingNonCancellation {
                TesseractOcr.searchCachedResults(context, effectiveQuery, limit = 2, allowFuzzy = false)
            }.getOrDefault(emptySet()) }
            val ai = async { runCatchingNonCancellation {
                aiStore.searchCompleted(effectiveQuery, limit = 8, allowFuzzy = false)
            }.getOrDefault(emptyMap()) }
            LiveSuggestionIndexHits(
                people = people.await(),
                ocrUris = ocr.await(),
                aiMatches = ai.await()
            )
        }

        // 1. Recent matching searches (exact + fuzzy)
        val matchingRecents = recentSearches
            .mapNotNull { recent ->
                if (recent.equals(q, ignoreCase = true)) return@mapNotNull null
                val s = FuzzySearchMatcher.score(recent, q)
                if (s > 0) recent to s else null
            }
            .sortedByDescending { it.second }
            .map { it.first }
            .take(2)
        for (recent in matchingRecents) {
            suggestions.add(
                SearchSuggestion(
                    id = "recent_$recent",
                    type = SuggestionType.RECENT,
                    title = recent,
                    subtitle = "Recent search",
                    targetQuery = recent
                )
            )
        }

        // 2. Matching People. Match by name, relationship graph ("my sister", "wife", "me"), and saved facts/aliases.
        val relationMatches = runCatchingNonCancellation {
            faceStore.findPeopleByRelationQuery(effectiveQuery, faceEngineId)
        }.getOrDefault(emptyList())
        val factMatches = runCatchingNonCancellation {
            faceStore.findPeopleByFactOrAlias(effectiveQuery, faceEngineId)
        }.getOrDefault(emptyList())
        val scoredByPersonId = LinkedHashMap<String, Pair<PersonSummary, Int>>()
        for (person in liveIndexHits.people) {
            if (person.displayName.isBlank()) continue
            val nameScore = FuzzySearchMatcher.score(person.displayName, effectiveQuery)
            if (nameScore > 0) scoredByPersonId[person.id] = person to nameScore
        }
        for (person in relationMatches) {
            val prev = scoredByPersonId[person.id]?.second ?: 0
            if (95 > prev) scoredByPersonId[person.id] = person to 95
        }
        for (person in factMatches) {
            val prev = scoredByPersonId[person.id]?.second ?: 0
            if (85 > prev) scoredByPersonId[person.id] = person to 85
        }
        val nameMatchedPeople = scoredByPersonId.values.toList()
        val matchingPeople = if (nameMatchedPeople.isEmpty()) {
            emptyList()
        } else {
            val visiblePhotoUris = nonTrashMedia.asSequence()
                .filterNot { it.isVideo }
                .map { it.uri }
                .distinct()
                .toList()
            val availablePhotoUris = visiblePhotoUris.toHashSet()
            val personMediaIndex = runCatchingNonCancellation {
                faceStore.personMediaIndex(faceEngineId, visiblePhotoUris)
            }.getOrDefault(emptyMap())
            val minimumGroupFaces = FaceRecognitionSettings.minGroupFaces(context, faceEngineId)
            nameMatchedPeople.mapNotNull { (person, nameScore) ->
                val index = personMediaIndex[person.id] ?: return@mapNotNull null
                if (index.faceCount <= 0 || (!person.isNamed && index.faceCount < minimumGroupFaces)) {
                    return@mapNotNull null
                }
                val sampleUri = person.sampleUri
                    ?.takeIf { it in availablePhotoUris }
                    ?: index.mediaUris.firstOrNull()
                    ?: return@mapNotNull null
                Pair(Triple(person, index, sampleUri), nameScore)
            }.sortedWith(
                compareByDescending<Pair<Triple<PersonSummary, PersonMediaIndex, String>, Int>> { it.second }
                    .thenByDescending { it.first.second.faceCount }
                    .thenBy { it.first.first.displayName.lowercase(Locale.ROOT) }
            ).map { it.first }.take(2)
        }

        for ((person, index, sampleUri) in matchingPeople) {
            val photoCount = index.mediaUris.size
            suggestions.add(
                SearchSuggestion(
                    id = "person_${person.id}",
                    type = SuggestionType.PERSON,
                    title = person.displayName,
                    subtitle = if (photoCount == 1) "1 photo" else "$photoCount photos",
                    thumbnailUri = sampleUri,
                    isPersonPortrait = true,
                    personFaceIndex = person.portraitFaceIndex,
                    personEngineId = person.engineId.ifBlank { faceEngineId },
                    targetQuery = person.displayName,
                    targetFilter = SearchFilterState(selectedPersonId = person.id)
                )
            )
        }

        // Custom people suggestions fill remaining person slots (max 2 total per category).
        if (matchingPeople.size < 2) {
            val peopleUris = customPeopleMap.keys.filter { mediaLookup[it]?.isVideo == false }
            val peopleNames = customPeopleMap.values.asSequence().flatten()
            val remainingSlots = (2 - suggestions.count { it.type == SuggestionType.PERSON }).coerceAtLeast(0)
            peopleNames.distinct()
                .mapNotNull { name ->
                    val s = FuzzySearchMatcher.score(name, effectiveQuery)
                    if (s > 0) name to s else null
                }
                .filter { (name, _) -> suggestions.none { it.title.equals(name, ignoreCase = true) } }
                .sortedByDescending { it.second }
                .map { it.first }
                .take(remainingSlots)
                .forEach { name ->
                    val matchingUris = peopleUris.filter { uri ->
                        customPeopleMap[uri]?.contains(name) == true
                    }.distinct()
                    if (matchingUris.isNotEmpty()) {
                        val photoCount = matchingUris.size
                        suggestions.add(
                            SearchSuggestion(
                                id = "custom_person_$name",
                                type = SuggestionType.PERSON,
                                title = name,
                                subtitle = if (photoCount == 1) "1 photo" else "$photoCount photos",
                                thumbnailUri = matchingUris.firstOrNull(),
                                isPersonPortrait = true,
                                targetQuery = name,
                                targetFilter = SearchFilterState(selectedPersonId = "name:$name")
                            )
                        )
                    }
                }
        }

        // 3. Matching Places across BOTH user-defined Custom Places (by ID) and reverse-geocoded places.
        PlaceLocationResolver.hydrateFromDisk(context)
        var placeSuggestionCount = 0
        val suggestedCustomIds = HashSet<String>()
        val suggestedGeoKeys = HashSet<String>()
        val matchedCustomPlaces = CustomPlaceStore.getInstance(context).searchByName(effectiveQuery)
        if (matchedCustomPlaces.isNotEmpty()) {
            val allLocs = runCatchingNonCancellation { locationCache.loadAll() }.getOrDefault(emptyMap())
            for (cp in matchedCustomPlaces) {
                if (placeSuggestionCount >= 4) break
                if (!suggestedCustomIds.add(cp.id)) continue
                val items = allLocs.entries.mapNotNull { (uri, cached) ->
                    val pt = cached.point ?: return@mapNotNull null
                    if (cp.contains(pt.latitude, pt.longitude)) mediaLookup[uri] else null
                }
                suggestions.add(
                    SearchSuggestion(
                        id = "custom_place_${cp.id}",
                        type = SuggestionType.PLACE,
                        title = cp.name,
                        subtitle = "${items.size} ${if (items.size == 1) "item" else "items"} · Custom place",
                        thumbnailUri = items.firstOrNull()?.uri,
                        targetQuery = cp.name,
                        targetFilter = SearchFilterState(selectedPlace = cp.name, selectedCustomPlaceId = cp.id)
                    )
                )
                placeSuggestionCount++
            }
        }
        val matchingPlaces = PlaceLocationResolver.searchCachedPlaces(effectiveQuery)
        for ((placeName, uris) in matchingPlaces.entries) {
            if (placeSuggestionCount >= 4) break
            if (!suggestedGeoKeys.add(placeName.lowercase(Locale.ROOT))) continue
            val items = uris.mapNotNull(mediaLookup::get)
            if (items.isEmpty()) continue
            suggestions.add(
                SearchSuggestion(
                    id = "place_$placeName",
                    type = SuggestionType.PLACE,
                    title = placeName,
                    subtitle = "${items.size} ${if (items.size == 1) "item" else "items"} · Location",
                    thumbnailUri = items.firstOrNull()?.uri,
                    targetQuery = placeName,
                    targetFilter = SearchFilterState(selectedPlace = placeName)
                )
            )
            placeSuggestionCount++
        }

        // 4. Matching Albums (exact + fuzzy)
        val matchingAlbums = customAlbums
            .mapNotNull { album ->
                if (album.mediaUris.isEmpty()) return@mapNotNull null
                val s = FuzzySearchMatcher.score(album.name, effectiveQuery)
                if (s > 0) album to s else null
            }
            .sortedByDescending { it.second }
            .map { it.first }
            .take(2)
        for (album in matchingAlbums) {
            suggestions.add(
                SearchSuggestion(
                    id = "album_${album.id}",
                    type = SuggestionType.ALBUM,
                    title = album.name,
                    subtitle = "${album.mediaUris.size} photos · Album",
                    thumbnailUri = album.mediaUris.firstOrNull(),
                    targetQuery = album.name,
                    targetFilter = SearchFilterState(selectedAlbumId = album.id)
                )
            )
        }

        // 4b. Matching Device Folders (respects max-2 per category alongside custom albums)
        val remainingAlbumSlots = (2 - matchingAlbums.size).coerceAtLeast(0)
        val matchingFolders = if (remainingAlbumSlots == 0) emptyList() else {
            nonTrashMedia.asSequence()
                .groupBy { it.relativePath.trim().trim('/') }
                .entries
                .mapNotNull { (folderPath, folderMedia) ->
                    val folderName = folderPath.substringAfterLast('/').ifBlank { "Internal storage" }
                    val score = maxOf(
                        FuzzySearchMatcher.score(folderName, effectiveQuery),
                        FuzzySearchMatcher.score(folderPath, effectiveQuery)
                    )
                    if (score > 0 && folderMedia.isNotEmpty()) Triple(folderPath, folderName, folderMedia) to score else null
                }
                .sortedWith(
                    compareByDescending<Pair<Triple<String, String, List<MediaItem>>, Int>> { it.second }
                        .thenByDescending { it.first.third.size }
                )
                .map { it.first }
                .take(remainingAlbumSlots)
        }
        for ((folderPath, folderName, folderMedia) in matchingFolders) {
            suggestions.add(
                SearchSuggestion(
                    id = "folder_$folderPath",
                    type = SuggestionType.ALBUM,
                    title = folderName,
                    subtitle = "${folderMedia.size} items · Folder",
                    thumbnailUri = folderMedia.firstOrNull()?.uri,
                    targetQuery = folderName,
                    targetFilter = SearchFilterState(selectedAlbumId = "folder:$folderPath")
                )
            )
        }

        // 5. Matching files are resolved from the current MediaStore-backed snapshot (exact + fuzzy).
        val matchingFiles = nonTrashMedia.asSequence()
            .mapNotNull { item ->
                val s = FuzzySearchMatcher.bestScore(effectiveQuery, item.name, item.relativePath)
                if (s > 0) item to s else null
            }
            .sortedByDescending { it.second }
            .map { it.first }
            .take(2)
            .toList()
        for (file in matchingFiles) {
            val dateStr = formatItemDate(file)
            suggestions.add(
                SearchSuggestion(
                    id = "file_${file.id}",
                    type = SuggestionType.FILE,
                    title = file.name,
                    subtitle = if (dateStr.isNotBlank()) "$dateStr · ${file.relativePath}" else file.relativePath,
                    thumbnailUri = file.uri,
                    targetQuery = file.name
                )
            )
        }

        // 6. Matching tags are derived from the user metadata maps already in memory.
        val tagUris = customTagsMap.keys
        val tagNames = customTagsMap.values.asSequence().flatten()
        val matchingTags = tagNames.distinct()
            .mapNotNull { tag ->
                val s = FuzzySearchMatcher.score(tag, effectiveQuery)
                if (s > 0) tag to s else null
            }
            .sortedByDescending { it.second }
            .map { it.first }
            .take(2)
            .toList()
        for (tag in matchingTags) {
            val matchingUris = tagUris.filter { uri ->
                customTagsMap[uri]?.contains(tag) == true && uri in mediaLookup
            }
            val tagMedia = matchingUris.mapNotNull(mediaLookup::get)
            if (tagMedia.isEmpty()) continue
            suggestions.add(
                SearchSuggestion(
                    id = "tag_$tag",
                    type = SuggestionType.TAG,
                    title = "#$tag",
                    subtitle = "${tagMedia.size} items · Tag",
                    thumbnailUri = tagMedia.firstOrNull()?.uri,
                    targetQuery = tag,
                    targetFilter = SearchFilterState(selectedTag = tag)
                )
            )
        }

        // 7. Matching Documents from the OCR full-text index. Read text only for
        // the two selected matches to prepare their preview snippets.
        val ocrMatches = liveIndexHits.ocrUris
        for (uri in ocrMatches) {
            val item = mediaLookup[uri] ?: continue
            val ocrText = TesseractOcr.readCachedResult(context, Uri.parse(item.uri)).orEmpty()
            val snippet = (ocrText.lineSequence().firstOrNull { it.contains(effectiveQuery, ignoreCase = true) }
                ?: ocrText.lineSequence().firstOrNull { FuzzySearchMatcher.matches(it, effectiveQuery) })
                ?.trim()
                ?.take(40)
            suggestions.add(
                SearchSuggestion(
                    id = "ocr_${item.id}",
                    type = SuggestionType.DOCUMENT,
                    title = item.name,
                    subtitle = snippet ?: "Text found in image",
                    thumbnailUri = item.uri,
                    targetQuery = q
                )
            )
        }

        // 8. Matching AI-enriched media titles. Fetch matching analyses in SQLite
        // instead of materializing the complete AI metadata table on every keystroke.
        val aiMatches = liveIndexHits.aiMatches
        if (aiMatches.isNotEmpty()) {
            var aiTitleCount = 0
            for ((uri, analysis) in aiMatches) {
                if (aiTitleCount >= 2) break
                val item = mediaLookup[uri] ?: continue
                // The FTS query already matched title, description, tags, or
                // collections. Do not discard matches just because the title itself
                // does not contain the complete query.
                suggestions.add(
                    SearchSuggestion(
                        id = "ai_item_${item.id}",
                        type = SuggestionType.AI_MEDIA,
                        title = analysis.title.ifBlank { item.name },
                        subtitle = analysis.suggestedCollections.take(3).joinToString(", ").ifBlank { "AI insight match" },
                        thumbnailUri = item.uri,
                        targetQuery = q
                    )
                )
                aiTitleCount++
            }
        }

        suggestions
    }

    /**
     * Executes real multi-criteria search filtering and ranking for State C.
     */
    suspend fun searchMedia(
        query: String,
        media: List<MediaItem>,
        filter: SearchFilterState,
        sortMode: SearchSortMode?,
        customAlbums: List<CustomAlbum>,
        customTagsMap: Map<String, Set<String>>,
        customPeopleMap: Map<String, Set<String>>,
        favourites: Set<String>,
        sortOrder: String = "date_desc",
        mediaByUri: Map<String, MediaItem>? = null,
        faceEngineId: String = FaceRecognitionSettings.getActiveEngine(context),
        includeHeavyEnrichment: Boolean = true,
        searchSettings: SearchSettings = SearchSettings()
    ): SearchResultData = withContext(Dispatchers.Default) {
        val q = query.trim()
        val now = System.currentTimeMillis()
        val rawParsedQuery = SearchQueryParser.parse(q)

        // Hydrate persisted geocode buckets and URI->place mappings before NL entity lookup,
        // free-text place search, filter.selectedPlace, and place:/has:place operators.
        withContext(Dispatchers.IO) {
            PlaceLocationResolver.hydrateFromDisk(context)
        }

        // Layer 1 (On-device Natural Language Query Parser): extract structured intents,
        // dates, traits, negations, sorting, and known library entities from free text.
        val visibleNamedPeople: List<PersonSummary> = if (rawParsedQuery.freeTextQuery.isNotBlank()) {
            withContext(Dispatchers.IO) {
                runCatchingNonCancellation {
                    faceStore.loadVisiblePeopleCached(faceEngineId)
                        .filter { it.allowSearch && it.isNamed && it.displayName.isNotBlank() }
                }.getOrDefault(emptyList())
            }
        } else {
            emptyList()
        }
        val knownEntities = if (rawParsedQuery.freeTextQuery.isNotBlank()) {
            val knownPeople = buildSet {
                customPeopleMap.values.forEach { addAll(it) }
                visibleNamedPeople.forEach { add(it.displayName) }
            }
            NaturalLanguageKnownEntities(
                peopleNames = knownPeople,
                placeNames = PlaceLocationResolver.getAllKnownPlaceNames(context),
                albumNames = customAlbums.mapTo(HashSet()) { it.name },
                folderNames = media.asSequence()
                    .map { it.relativePath.trim().trim('/').substringAfterLast('/') }
                    .filter { it.length >= 2 }
                    .toSet(),
                tagNames = customTagsMap.values.asSequence().flatten().filter { it.length >= 2 }.toSet()
            )
        } else {
            NaturalLanguageKnownEntities()
        }
        val nlResult = if (searchSettings.naturalLanguageParsingEnabled && rawParsedQuery.freeTextQuery.isNotBlank()) {
            NaturalLanguageQueryParser.parse(
                freeText = rawParsedQuery.freeTextQuery,
                nowMillis = now,
                knownEntities = knownEntities
            )
        } else {
            NaturalLanguageParseResult(emptyList(), emptyList(), emptyList(), "")
        }

        val parsedQuery = if (nlResult.hasExtractions) {
            ParsedSearchQuery(
                rawQuery = rawParsedQuery.rawQuery,
                clauses = rawParsedQuery.clauses + nlResult.extractedClauses,
                freeTextTerms = nlResult.remainingKeywords,
                excludedTerms = rawParsedQuery.excludedTerms + nlResult.excludedTerms
            )
        } else {
            rawParsedQuery
        }
        val freeText = parsedQuery.freeTextQuery
        val semanticQuery = nlResult.semanticQuery.ifBlank { freeText }
        val mediaLookup = mediaByUri ?: media.associateBy { it.uri }

        // MediaStore supplies core metadata; Kotlin evaluates filename, folder, and
        // user-defined labels against the loaded snapshot. AI, OCR, and CLIP semantic
        // embeddings retain their own enrichment stores.
        data class QueryIndexHits(
            val ai: Map<String, AiMediaAnalysis>,
            val ocr: Set<String>,
            val semantic: Map<String, Float>,
            val knowledge: Map<String, Float>
        )
        val allowFuzzy = includeHeavyEnrichment && searchSettings.fuzzyMatchingEnabled
        val activeSemanticProfile = SemanticIndexingSettings.getSelectedProfile(context)
        val preFilteredVectorCandidateUris: Set<String>? = if (
            includeHeavyEnrichment &&
            (searchSettings.includeVisualSemantic || searchSettings.includeKnowledgeSemantic || searchSettings.includeAudioTranscripts) &&
            (freeText.isNotBlank() || semanticQuery.isNotBlank())
        ) {
            var seq = media.asSequence().filterNot { it.isTrashed }
            seq = when (filter.mediaType) {
                MediaTypeFilter.ALL -> seq
                MediaTypeFilter.PHOTOS -> seq.filterNot { it.isVideo || isGif(it) }
                MediaTypeFilter.VIDEOS -> seq.filter { it.isVideo }
                MediaTypeFilter.GIFS -> seq.filter { isGif(it) }
            }
            if (filter.favoritesOnly) {
                seq = seq.filter { it.uri in favourites }
            }
            seq = when (val time = filter.timeRange) {
                is TimeRangeFilter.AllTime -> seq
                is TimeRangeFilter.Last30Days -> {
                    val thirtyDaysAgo = now - 30L * 24 * 60 * 60 * 1000L
                    seq.filter { getItemTimestamp(it) >= thirtyDaysAgo }
                }
                is TimeRangeFilter.Last90Days -> {
                    val ninetyDaysAgo = now - 90L * 24 * 60 * 60 * 1000L
                    seq.filter { getItemTimestamp(it) >= ninetyDaysAgo }
                }
                is TimeRangeFilter.Custom -> seq.filter {
                    val t = getItemTimestamp(it)
                    t in time.startMillis..time.endMillis
                }
            }
            if (filter.selectedAlbumId != null) {
                if (filter.selectedAlbumId.startsWith("folder:")) {
                    val folderPath = filter.selectedAlbumId.removePrefix("folder:").trim().trim('/')
                    seq = seq.filter { item ->
                        val itemPath = item.relativePath.trim().trim('/')
                        if (folderPath.isBlank()) itemPath.isBlank()
                        else itemPath.equals(folderPath, ignoreCase = true) ||
                            itemPath.startsWith("$folderPath/", ignoreCase = true)
                    }
                } else {
                    val album = customAlbums.find { it.id == filter.selectedAlbumId }
                    seq = if (album != null) seq.filter { it.uri in album.mediaUris } else emptySequence()
                }
            }
            seq.map { it.uri }.toHashSet()
        } else {
            null
        }
        val indexHits = if (freeText.isBlank() && semanticQuery.isBlank()) {
            QueryIndexHits(ai = emptyMap(), ocr = emptySet(), semantic = emptyMap(), knowledge = emptyMap())
        } else {
            coroutineScope {
                val ai = async(Dispatchers.IO) {
                    if (!searchSettings.includeAiMetadata || freeText.isBlank()) emptyMap()
                    else try { aiStore.searchCompleted(freeText, allowFuzzy = allowFuzzy) }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (e: Exception) { if (e is kotlinx.coroutines.CancellationException) throw e; runCatching { android.util.Log.w("SearchEngine", "Suppressed exception: ${e.message}", e) }; emptyMap() }
                }
                val ocr = async(Dispatchers.IO) {
                    if (!searchSettings.includeOcrText || freeText.isBlank()) emptySet()
                    else try { TesseractOcr.searchCachedResults(context, freeText, allowFuzzy = allowFuzzy) }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (e: Exception) { if (e is kotlinx.coroutines.CancellationException) throw e; runCatching { android.util.Log.w("SearchEngine", "Suppressed exception: ${e.message}", e) }; emptySet() }
                }
                val semantic = async(Dispatchers.IO) {
                    if (!searchSettings.includeVisualSemantic || !includeHeavyEnrichment || semanticQuery.isBlank() || !SemanticModelManager.isInstalled(context, activeSemanticProfile)) {
                        emptyMap()
                    } else {
                        try {
                            val textVec = ClipOnnxEngine.encodeText(context, semanticQuery, activeSemanticProfile)
                            if (textVec != null) {
                                semanticStore.searchSimilar(
                                    queryEmbedding = textVec,
                                    candidateUris = preFilteredVectorCandidateUris,
                                    minSimilarity = activeSemanticProfile.visionMinSimilarity,
                                    limit = Int.MAX_VALUE,
                                    modelId = activeSemanticProfile.visionModelId
                                ).associate { it.mediaUri to it.similarity }
                            } else emptyMap()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (err: Throwable) {
                            android.util.Log.e(
                                "SearchEngine",
                                "Visual semantic search failed (${activeSemanticProfile.id})",
                                err
                            )
                            emptyMap()
                        }
                    }
                }
                val knowledge = async(Dispatchers.IO) {
                    val kbQuery = semanticQuery.ifBlank { freeText }
                    if ((!searchSettings.includeKnowledgeSemantic && !searchSettings.includeAudioTranscripts) || !includeHeavyEnrichment || kbQuery.isBlank() || !SemanticModelManager.isKnowledgeModelInstalled(context, activeSemanticProfile)) {
                        emptyMap()
                    } else {
                        try {
                            val qVec = MediaKnowledgeEmbedder.embedQuery(context, kbQuery, activeSemanticProfile)
                            if (qVec != null) {
                                knowledgeStore.searchSimilar(
                                    queryEmbedding = qVec,
                                    candidateUris = preFilteredVectorCandidateUris,
                                    minSimilarity = activeSemanticProfile.knowledgeMinSimilarity,
                                    limit = Int.MAX_VALUE,
                                    modelId = activeSemanticProfile.knowledgeModelId
                                ).filter { hit ->
                                    val item = mediaLookup[hit.mediaUri]
                                    val nameOrUri = item?.name?.takeIf { it.isNotBlank() } ?: hit.mediaUri
                                    val ext = nameOrUri.substringAfterLast('.', "").lowercase(Locale.ROOT)
                                    val isAudio = item?.mimeType?.startsWith("audio/", ignoreCase = true) == true ||
                                        ext in com.amresalehin.emregallery.intelligence.speech.SpeechToTextEngine.SUPPORTED_AUDIO_EXTENSIONS
                                    if (isAudio) searchSettings.includeAudioTranscripts else searchSettings.includeKnowledgeSemantic
                                }.associate { it.mediaUri to it.similarity }
                            } else emptyMap()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (err: Throwable) {
                            android.util.Log.e(
                                "SearchEngine",
                                "Knowledge semantic search failed (${activeSemanticProfile.id})",
                                err
                            )
                            emptyMap()
                        }
                    }
                }
                QueryIndexHits(
                    ai = ai.await(),
                    ocr = ocr.await(),
                    semantic = semantic.await(),
                    knowledge = knowledge.await()
                )
            }
        }
        val aiQueryMatches = indexHits.ai
        val ocrMatchUris = indexHits.ocr
        val semanticScoresByUri = indexHits.semantic
        val knowledgeScoresByUri = indexHits.knowledge
        val freeTextLower = freeText.lowercase(Locale.ROOT)
        fun matchesTextQuery(candidate: String, queryText: String): Boolean {
            if (candidate.contains(queryText, ignoreCase = true)) return true
            return allowFuzzy && FuzzySearchMatcher.matches(candidate, queryText)
        }
        val coreMatchScores = if (!searchSettings.includeFilenameAndFolder || freeText.isBlank()) emptyMap() else {
            media.asSequence().mapNotNull { item ->
                val score = computeCoreMatchScore(item, freeTextLower, allowFuzzy = allowFuzzy)
                if (score > 0) item.uri to score else null
            }.toMap()
        }
        val customMetadataMatchUris = if (freeText.isBlank()) emptySet() else {
            val out = HashSet<String>()
            if (searchSettings.includeAlbumsAndTags) {
                customTagsMap.entries.asSequence()
                    .filter { (_, values) -> values.any { matchesTextQuery(it, freeText) } }
                    .forEach { out.add(it.key) }
            }
            if (searchSettings.includePeopleAndFaces) {
                customPeopleMap.entries.asSequence()
                    .filter { (_, values) -> values.any { matchesTextQuery(it, freeText) } }
                    .forEach { out.add(it.key) }
            }
            out
        }
        val facePersonMatchUris: Set<String> = if (!searchSettings.includePeopleAndFaces || freeText.isBlank()) {
            emptySet()
        } else {
            withContext(Dispatchers.IO) {
                runCatchingNonCancellation {
                    val eligibleFaceUris = media.asSequence()
                        .filterNot { it.isTrashed || (!searchSettings.includeVideoFaces && it.isVideo) }
                        .map { it.uri }
                        .distinct()
                        .toList()
                    val matchedIds = visibleNamedPeople
                        .filter { matchesTextQuery(it.displayName, freeText) }
                        .map { it.id }
                        .toSet()
                    val out = HashSet<String>()
                    if (matchedIds.isNotEmpty()) {
                        val idx = faceStore.personMediaIndex(faceEngineId, eligibleFaceUris)
                        matchedIds.forEach { id -> out.addAll(idx[id]?.mediaUris.orEmpty()) }
                    }
                    out.addAll(
                        faceStore.resolveNaturalLanguagePeopleQuery(
                            query = freeText,
                            engineId = faceEngineId,
                            eligibleMediaUris = eligibleFaceUris
                        )
                    )
                    out
                }.getOrDefault(emptySet())
            }
        }
        val noteMatchUris: Set<String> = if (!searchSettings.includeNotes || freeText.isBlank()) {
            emptySet()
        } else {
            withContext(Dispatchers.IO) {
                runCatchingNonCancellation {
                    MediaNoteStore.getInstance(context).searchUris(freeText)
                }.getOrDefault(emptySet())
            }
        }
        val freeTextColorKey: String? = if (!searchSettings.includeColors || freeText.isBlank()) null else {
            MediaColorPaletteStore.normalizeColorKey(freeText)
        }
        val colorMatchScores: Map<String, Float> = if (freeTextColorKey == null) {
            emptyMap()
        } else {
            withContext(Dispatchers.IO) {
                runCatchingNonCancellation {
                    val store = MediaColorPaletteStore.getInstance(context)
                    if (includeHeavyEnrichment) {
                        store.ensurePalettesExtracted(context, media, maxNewPerPass = 400)
                    }
                    store.getRankedUrisForColor(freeTextColorKey)
                }.getOrDefault(emptyMap())
            }
        }
        val colorMatchUris: Set<String> = colorMatchScores.keys
        val customPlaceMatchUris: Set<String> = if (!searchSettings.includePlaces || freeText.isBlank()) {
            emptySet()
        } else {
            val matchedCustomPlaces = CustomPlaceStore.getInstance(context).searchByName(freeText)
            if (matchedCustomPlaces.isEmpty()) {
                emptySet()
            } else {
                withContext(Dispatchers.IO) {
                    runCatchingNonCancellation {
                        val allLocs = locationCache.loadAll()
                        val out = HashSet<String>()
                        for ((uri, cached) in allLocs) {
                            val pt = cached.point ?: continue
                            if (matchedCustomPlaces.any { it.contains(pt.latitude, pt.longitude) }) {
                                out.add(uri)
                            }
                        }
                        out
                    }.getOrDefault(emptySet())
                }
            }
        }
        val cachedPlaceMatchUris: Set<String> = if (!searchSettings.includePlaces || freeText.isBlank()) {
            emptySet()
        } else {
            PlaceLocationResolver.hydrateFromDisk(context)
            val out = HashSet<String>()
            PlaceLocationResolver.searchCachedPlaces(freeText).values.forEach { out.addAll(it) }
            out
        }
        val customAlbumMatchUris: Set<String> = if (!searchSettings.includeAlbumsAndTags || freeText.isBlank()) {
            emptySet()
        } else {
            val out = HashSet<String>()
            customAlbums.asSequence()
                .filter { matchesTextQuery(it.name, freeText) }
                .forEach { out.addAll(it.mediaUris) }
            out
        }
        val hasRankingQuery = freeText.isNotBlank() ||
            semanticScoresByUri.isNotEmpty() ||
            knowledgeScoresByUri.isNotEmpty()
        val nonTrashSource = if (!hasRankingQuery) {
            media
        } else {
            val matchingUris = LinkedHashSet<String>()
            matchingUris.addAll(coreMatchScores.keys)
            matchingUris.addAll(aiQueryMatches.keys)
            matchingUris.addAll(ocrMatchUris)
            matchingUris.addAll(customMetadataMatchUris)
            matchingUris.addAll(facePersonMatchUris)
            matchingUris.addAll(semanticScoresByUri.keys)
            matchingUris.addAll(knowledgeScoresByUri.keys)
            matchingUris.addAll(noteMatchUris)
            matchingUris.addAll(colorMatchUris)
            matchingUris.addAll(customPlaceMatchUris)
            matchingUris.addAll(customAlbumMatchUris)
            matchingUris.addAll(cachedPlaceMatchUris)
            matchingUris.mapNotNull(mediaLookup::get)
        }
        val nonTrash = nonTrashSource.filterNot { it.isTrashed }

        // Filter by media type
        var candidateList = when (filter.mediaType) {
            MediaTypeFilter.ALL -> nonTrash
            MediaTypeFilter.PHOTOS -> nonTrash.filterNot { it.isVideo || isGif(it) }
            MediaTypeFilter.VIDEOS -> nonTrash.filter { it.isVideo }
            MediaTypeFilter.GIFS -> nonTrash.filter { isGif(it) }
        }

        // Filter by favorites
        if (filter.favoritesOnly) {
            candidateList = candidateList.filter { it.uri in favourites }
        }

        // Filter by time range
        candidateList = when (val time = filter.timeRange) {
            is TimeRangeFilter.AllTime -> candidateList
            is TimeRangeFilter.Last30Days -> {
                val thirtyDaysAgo = now - 30L * 24 * 60 * 60 * 1000L
                candidateList.filter { getItemTimestamp(it) >= thirtyDaysAgo }
            }
            is TimeRangeFilter.Last90Days -> {
                val ninetyDaysAgo = now - 90L * 24 * 60 * 60 * 1000L
                candidateList.filter { getItemTimestamp(it) >= ninetyDaysAgo }
            }
            is TimeRangeFilter.Custom -> {
                candidateList.filter {
                    val t = getItemTimestamp(it)
                    t in time.startMillis..time.endMillis
                }
            }
        }

        // Filter by custom Album or the exact device-folder path (including descendants).
        if (filter.selectedAlbumId != null) {
            if (filter.selectedAlbumId.startsWith("folder:")) {
                val folderPath = filter.selectedAlbumId.removePrefix("folder:").trim().trim('/')
                candidateList = candidateList.filter { item ->
                    val itemPath = item.relativePath.trim().trim('/')
                    if (folderPath.isBlank()) {
                        itemPath.isBlank()
                    } else {
                        itemPath.equals(folderPath, ignoreCase = true) ||
                            itemPath.startsWith("$folderPath/", ignoreCase = true)
                    }
                }
            } else {
                val album = customAlbums.find { it.id == filter.selectedAlbumId }
                candidateList = if (album != null) {
                    candidateList.filter { it.uri in album.mediaUris }
                } else {
                    emptyList()
                }
            }
        }

        // Filter by Person
        if (filter.selectedPersonId != null) {
            if (filter.selectedPersonId.startsWith("name:")) {
                val personName = filter.selectedPersonId.removePrefix("name:")
                candidateList = candidateList.filter { customPeopleMap[it.uri]?.contains(personName) == true }
            } else {
                val eligiblePersonUris = candidateList.asSequence()
                    .filterNot { !searchSettings.includeVideoFaces && it.isVideo }
                    .map { it.uri }
                    .distinct()
                    .toList()
                val personUris = runCatchingNonCancellation {
                    faceStore.personMediaIndex(faceEngineId, eligiblePersonUris)[filter.selectedPersonId]
                        ?.mediaUris
                        .orEmpty()
                }.getOrDefault(emptySet())
                candidateList = candidateList.filter { (searchSettings.includeVideoFaces || !it.isVideo) && it.uri in personUris }
            }
        }

        // Filter by Place: strict custom place ID when selectedCustomPlaceId is set;
        // otherwise reverse-geocoded place name (with legacy fallback to custom place name only if no geocoded match).
        if (filter.selectedCustomPlaceId != null) {
            val targetPlace = CustomPlaceStore.getInstance(context).getPlaceById(filter.selectedCustomPlaceId)
            val customPlaceUris = if (targetPlace != null) {
                withContext(Dispatchers.IO) {
                    runCatchingNonCancellation {
                        locationCache.loadAll().mapNotNull { (uri, cached) ->
                            val pt = cached.point ?: return@mapNotNull null
                            if (targetPlace.contains(pt.latitude, pt.longitude)) uri else null
                        }.toSet()
                    }.getOrDefault(emptySet())
                }
            } else emptySet()
            candidateList = candidateList.filter { item -> item.uri in customPlaceUris }
        } else if (filter.selectedPlace != null) {
            val geoMatches = candidateList.filter { item ->
                PlaceLocationResolver.getCachedPlace(item.uri)?.equals(filter.selectedPlace, ignoreCase = true) == true
            }
            if (geoMatches.isNotEmpty()) {
                candidateList = geoMatches
            } else {
                val customPlacesMatching = CustomPlaceStore.getInstance(context).getPlaces()
                    .filter { it.name.equals(filter.selectedPlace, ignoreCase = true) }
                val customPlaceUris = if (customPlacesMatching.isNotEmpty()) {
                    withContext(Dispatchers.IO) {
                        runCatchingNonCancellation {
                            locationCache.loadAll().mapNotNull { (uri, cached) ->
                                val pt = cached.point ?: return@mapNotNull null
                                if (customPlacesMatching.any { it.contains(pt.latitude, pt.longitude) }) uri else null
                            }.toSet()
                        }.getOrDefault(emptySet())
                    }
                } else emptySet()
                candidateList = candidateList.filter { item -> item.uri in customPlaceUris }
            }
        }

        // Filter by Major Color and rank strongest matches first
        var selectedColorScores: Map<String, Float> = emptyMap()
        if (filter.selectedColor != null) {
            val targetColorKey = MediaColorPaletteStore.normalizeColorKey(filter.selectedColor)
            if (targetColorKey != null) {
                val rankedColorScores = withContext(Dispatchers.IO) {
                    runCatchingNonCancellation {
                        val store = MediaColorPaletteStore.getInstance(context)
                        if (includeHeavyEnrichment) {
                            store.ensurePalettesExtracted(context, candidateList, maxNewPerPass = 400)
                        }
                        store.getRankedUrisForColor(targetColorKey)
                    }.getOrDefault(emptyMap())
                }
                selectedColorScores = rankedColorScores
                candidateList = candidateList
                    .filter { it.uri in rankedColorScores }
                    .sortedByDescending { rankedColorScores[it.uri] ?: 0f }
            } else {
                candidateList = emptyList()
            }
        }

        // Filter by Tag (supports hierarchical tag paths like Travel -> Travel/Japan and AI tags)
        val targetTag = filter.selectedTag
        if (targetTag != null) {
            val aiMatchedUris = withContext(Dispatchers.IO) {
                runCatchingNonCancellation {
                    val matched = HashSet<String>()
                    aiStore.getAllCompleted().forEach { (uri, analysis) ->
                        if (analysis.tags.any { MetadataNameNormalizer.tagPathMatches(it, targetTag, includeDescendants = true) }) {
                            matched += uri
                        }
                    }
                    matched
                }.getOrDefault(emptySet())
            }
            candidateList = candidateList.filter { item ->
                customTagsMap[item.uri]?.any {
                    MetadataNameNormalizer.tagPathMatches(it, targetTag, includeDescendants = true)
                } == true || item.uri in aiMatchedUris
            }
        }

        // Filter by location. Resolve uncached candidates through the same batched
        // metadata scanner used by the map, then classify images and videos from one
        // consistent cache snapshot. Without ACCESS_MEDIA_LOCATION, leave candidates
        // untouched instead of treating redacted metadata as "no location".
        if (
            filter.gpsFilter != GpsFilter.ALL &&
            PhotoMapLocationCache.hasMediaLocationPermission(context)
        ) {
            val (cachedLocations, unifiedGpsUris) = withContext(Dispatchers.IO) {
                locationCache.prepareForMediaLocationPermission(context)
                locationCache.scanMediaBatch(context, candidateList)
                val locs = locationCache.loadAll()
                val unified = runCatchingNonCancellation {
                    com.amresalehin.emregallery.studio.metadata.UnifiedMetadataStore.getInstance(context).mediaUrisWithGps()
                }.getOrDefault(emptySet())
                locs to unified
            }
            candidateList = candidateList.filter { item ->
                val hasLocation = cachedLocations[item.uri]?.point != null || item.uri in unifiedGpsUris
                when (filter.gpsFilter) {
                    GpsFilter.ALL -> true
                    GpsFilter.HAS_GPS -> hasLocation
                    GpsFilter.NO_GPS -> !hasLocation
                }
            }
        }

        // Filter by OCR Text (single indexed bulk query instead of per-photo SQLite reads)
        candidateList = when (filter.ocrTextFilter) {
            OcrTextFilter.ALL -> candidateList
            OcrTextFilter.HAS_TEXT -> {
                val urisWithText = withContext(Dispatchers.IO) {
                    runCatchingNonCancellation {
                        com.amresalehin.emregallery.intelligence.ocr.OcrResultStore.get(context).mediaUrisWithText()
                    }.getOrDefault(emptySet())
                }
                candidateList.filter { item -> item.uri in urisWithText }
            }
            OcrTextFilter.NO_TEXT -> {
                val urisWithText = withContext(Dispatchers.IO) {
                    runCatchingNonCancellation {
                        com.amresalehin.emregallery.intelligence.ocr.OcrResultStore.get(context).mediaUrisWithText()
                    }.getOrDefault(emptySet())
                }
                candidateList.filter { item -> item.uri !in urisWithText }
            }
        }

        // Filter by Face
        candidateList = when (filter.faceFilter) {
            FaceFilter.ALL -> candidateList
            FaceFilter.HAS_FACE -> {
                val mediaWithFaces = withContext(Dispatchers.IO) {
                    runCatchingNonCancellation {
                        faceStore.getMediaUrisWithFaces(faceEngineId)
                    }.getOrDefault(emptySet())
                }
                candidateList.filter { item ->
                    item.uri in mediaWithFaces || customPeopleMap[item.uri]?.isNotEmpty() == true
                }
            }
            FaceFilter.NO_FACE -> {
                val mediaWithFaces = withContext(Dispatchers.IO) {
                    runCatchingNonCancellation {
                        faceStore.getMediaUrisWithFaces(faceEngineId)
                    }.getOrDefault(emptySet())
                }
                candidateList.filter { item ->
                    item.uri !in mediaWithFaces && customPeopleMap[item.uri].isNullOrEmpty()
                }
            }
        }

        // Load the complete AI set only when an AI filter needs it. Query matching
        // against AI titles/descriptions/tags/collections is performed by AiMetadataStore.
        val aiAnalysesForFilters = if (
            filter.selectedAiCollection != null || filter.aiFilter != AiFilter.ALL
        ) {
            withContext(Dispatchers.IO) {
                runCatchingNonCancellation { aiStore.getAllCompleted() }.getOrDefault(emptyMap())
            }
        } else {
            emptyMap()
        }
        if (filter.selectedAiCollection != null) {
            candidateList = candidateList.filter { item ->
                aiAnalysesForFilters[item.uri]?.suggestedCollections?.any {
                    it.equals(filter.selectedAiCollection, ignoreCase = true)
                } == true
            }
        }
        candidateList = when (filter.aiFilter) {
            AiFilter.ALL -> candidateList
            AiFilter.AI_ANALYZED -> candidateList.filter { it.uri in aiAnalysesForFilters }
            AiFilter.NOT_ANALYZED -> candidateList.filter { it.uri !in aiAnalysesForFilters }
        }

        // Apply structured power-search operators (e.g. `year:2026, month: mar`, `tag: book`, `-type:video`)
        val colorOperatorScores = HashMap<String, Float>()
        if (parsedQuery.hasStructuredOperators) {
            candidateList = applyStructuredQueryClauses(
                candidates = candidateList,
                parsed = parsedQuery,
                nowMillis = now,
                customAlbums = customAlbums,
                customTagsMap = customTagsMap,
                customPeopleMap = customPeopleMap,
                favourites = favourites,
                existingAiAnalyses = aiAnalysesForFilters,
                faceEngineId = faceEngineId,
                includeHeavyEnrichment = includeHeavyEnrichment,
                outColorOperatorScores = colorOperatorScores
            )
        }

        val effectiveColorScores: Map<String, Float> = buildMap {
            putAll(colorMatchScores)
            for ((uri, ratio) in selectedColorScores) {
                val prev = this[uri]
                if (prev == null || ratio > prev) put(uri, ratio)
            }
            for ((uri, ratio) in colorOperatorScores) {
                val prev = this[uri]
                if (prev == null || ratio > prev) put(uri, ratio)
            }
        }
        val hasColorRanking = selectedColorScores.isNotEmpty() || colorOperatorScores.isNotEmpty()

        val matchedList = if (!hasRankingQuery) {
            if (hasColorRanking) {
                candidateList.sortedWith(
                    compareByDescending<MediaItem> { effectiveColorScores[it.uri] ?: 0f }
                        .thenByDescending { getItemTimestamp(it) }
                        .thenBy { it.id }
                )
            } else {
                candidateList
            }
        } else {
            val scoredItems = candidateList.mapNotNull { item ->
                val coreScore = coreMatchScores[item.uri] ?: 0
                val enrichmentScore = if (freeText.isBlank()) 0 else computeMatchScore(
                    item = item,
                    query = freeText,
                    customAlbums = customAlbums,
                    customTagsMap = customTagsMap,
                    customPeopleMap = customPeopleMap,
                    aiAnalysis = aiQueryMatches[item.uri],
                    ocrMatched = item.uri in ocrMatchUris,
                    facePersonMatched = item.uri in facePersonMatchUris,
                    searchSettings = searchSettings,
                    allowFuzzy = allowFuzzy
                )
                val semanticSim = semanticScoresByUri[item.uri]
                val semanticScore = if (semanticSim != null) {
                    val norm = normalizeSemanticSimilarity(
                        sim = semanticSim,
                        minSim = activeSemanticProfile.visionMinSimilarity,
                        maxExpectedSim = activeSemanticProfile.visionMaxExpectedSimilarity
                    )
                    (20f + norm * 95f).toInt()
                } else 0
                val knowledgeSim = knowledgeScoresByUri[item.uri]
                val knowledgeScore = if (knowledgeSim != null) {
                    val norm = normalizeSemanticSimilarity(
                        sim = knowledgeSim,
                        minSim = activeSemanticProfile.knowledgeMinSimilarity,
                        maxExpectedSim = activeSemanticProfile.knowledgeMaxExpectedSimilarity
                    )
                    (25f + norm * 95f).toInt()
                } else 0
                val noteScore = if (item.uri in noteMatchUris) 85 else 0
                val colorRatio = effectiveColorScores[item.uri]
                val colorScore = if (colorRatio != null) {
                    45 + (colorRatio.coerceIn(0f, 1f) * 65f).toInt()
                } else 0
                val customPlaceScore = if (item.uri in customPlaceMatchUris) 80 else 0
                val score = coreScore + enrichmentScore + semanticScore + knowledgeScore +
                    noteScore + colorScore + customPlaceScore
                if (score > 0) item to score else null
            }
            scoredItems.sortedByDescending { it.second }.map { it.first }
        }

        // Apply inline `sort:` modifier if specified, otherwise fall back to sortMode / sortOrder.
        val inlineSort = parsedQuery.sortOverride?.lowercase(Locale.ROOT)
        val sortedList = if (inlineSort != null) {
            when (inlineSort) {
                "oldest", "date_asc", "date_taken_asc" ->
                    matchedList.sortedWith(compareBy<MediaItem>({ getItemTimestamp(it) }, { it.id }))
                "newest", "date_desc", "date_taken_desc" ->
                    matchedList.sortedWith(compareByDescending<MediaItem> { getItemTimestamp(it) }.thenBy { it.id })
                "largest", "biggest", "size_desc" ->
                    matchedList.sortedWith(compareByDescending<MediaItem> { it.sizeBytes }.thenBy { it.id })
                "smallest", "size_asc" ->
                    matchedList.sortedWith(compareBy<MediaItem>({ it.sizeBytes }, { it.id }))
                "longest", "duration_desc" ->
                    matchedList.sortedWith(compareByDescending<MediaItem> { it.durationMillis }.thenBy { it.id })
                "shortest", "duration_asc" ->
                    matchedList.sortedWith(compareBy<MediaItem>({ if (it.durationMillis > 0L) it.durationMillis else Long.MAX_VALUE }, { it.id }))
                "name", "name_asc", "az" ->
                    matchedList.sortedWith(compareBy<MediaItem>({ it.name.lowercase(Locale.getDefault()) }, { it.id }))
                "name_desc", "za" ->
                    matchedList.sortedWith(compareByDescending<MediaItem> { it.name.lowercase(Locale.getDefault()) }.thenBy { it.id })
                "pixels", "resolution", "mp" ->
                    matchedList.sortedWith(compareByDescending<MediaItem> { it.width.toLong() * it.height.toLong() }.thenBy { it.id })
                "added", "added_desc" ->
                    matchedList.sortedWith(compareByDescending<MediaItem> { it.dateAddedSeconds }.thenBy { it.id })
                "added_asc" ->
                    matchedList.sortedWith(compareBy<MediaItem>({ it.dateAddedSeconds }, { it.id }))
                "modified", "modified_desc" ->
                    matchedList.sortedWith(compareByDescending<MediaItem> { it.dateModifiedSeconds }.thenBy { it.id })
                "random", "shuffle" ->
                    RandomSortOrder.sortMedia(matchedList)
                else -> matchedList
            }
        } else if (sortMode != null) {
            when (sortMode) {
                SearchSortMode.RELEVANCE -> matchedList
                SearchSortMode.NEWEST_FIRST -> matchedList.sortedByDescending { getItemTimestamp(it) }
                SearchSortMode.OLDEST_FIRST -> matchedList.sortedBy { getItemTimestamp(it) }
                SearchSortMode.NAME -> matchedList.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
            }
        } else {
            when (sortOrder) {
                "relevance" -> matchedList
                "date_taken_asc", "date_asc" ->
                    matchedList.sortedWith(compareBy<MediaItem>({ if (it.dateTakenMillis > 0) it.dateTakenMillis else it.dateAddedSeconds * 1000L }, { it.id }))
                "date_added_asc" ->
                    matchedList.sortedWith(compareBy<MediaItem>({ it.dateAddedSeconds }, { it.id }))
                "date_added_desc" ->
                    matchedList.sortedWith(compareByDescending<MediaItem> { it.dateAddedSeconds }.thenBy { it.id })
                "name_asc" ->
                    matchedList.sortedWith(compareBy<MediaItem>({ it.name.lowercase(Locale.getDefault()) }, { it.id }))
                "name_desc" ->
                    matchedList.sortedWith(compareByDescending<MediaItem> { it.name.lowercase(Locale.getDefault()) }.thenBy { it.id })
                "size_asc" ->
                    matchedList.sortedWith(compareBy<MediaItem>({ it.sizeBytes }, { it.id }))
                "size_desc" ->
                    matchedList.sortedWith(compareByDescending<MediaItem> { it.sizeBytes }.thenBy { it.id })
                RandomSortOrder.SORT_KEY ->
                    RandomSortOrder.sortMedia(matchedList)
                else ->
                    matchedList.sortedWith(compareByDescending<MediaItem> { if (it.dateTakenMillis > 0) it.dateTakenMillis else it.dateAddedSeconds * 1000L }.thenBy { it.id })
            }
        }

        // Preserve relevance/color dominance ranking when no explicit sort override
        // was set and `preferRelevanceSort` is enabled in Search Settings.
        val isDefaultSortOrder = sortOrder == "date_desc" || sortOrder == "date_taken_desc"
        val effectiveSortedList = if (
            inlineSort == null &&
            sortMode == null &&
            isDefaultSortOrder &&
            (
                (hasRankingQuery && (searchSettings.preferRelevanceSort || semanticScoresByUri.isNotEmpty() || knowledgeScoresByUri.isNotEmpty())) ||
                    (hasColorRanking && searchSettings.preferRelevanceSort)
            )
        ) {
            matchedList
        } else {
            sortedList
        }

        val finalList = parsedQuery.limitOverride?.let { effectiveSortedList.take(it) } ?: effectiveSortedList

        // Extract dynamic entity chips strictly present in the CURRENT result set!
        val dynamicChipLocations = if (CustomPlaceStore.getInstance(context).getPlaces().isNotEmpty() && finalList.isNotEmpty()) {
            withContext(Dispatchers.IO) {
                runCatchingNonCancellation { locationCache.loadAll() }.getOrDefault(emptyMap())
            }
        } else {
            emptyMap()
        }
        val dynamicChips = extractDynamicChips(
            results = finalList,
            customAlbums = customAlbums,
            customTagsMap = customTagsMap,
            customPeopleMap = customPeopleMap,
            cachedLocations = dynamicChipLocations
        )

        val summaryText = buildString {
            val structured = parsedQuery.formatSummary()
            if (structured.isNotBlank()) append(structured)
            if (knowledgeScoresByUri.isNotEmpty()) {
                if (isNotEmpty()) append(" · ")
                append("Knowledge")
            }
            if (semanticScoresByUri.isNotEmpty() && semanticQuery.isNotBlank()) {
                if (isNotEmpty()) append(" · ")
                append("Visual")
            }
        }.takeIf { it.isNotBlank() }

        // Categorize every search result based on how it was matched.
        val hasTextClause = parsedQuery.filterClauses.any { !it.negated && it.key == SearchOperatorKey.TEXT }
        val hasAiClause = parsedQuery.filterClauses.any {
            !it.negated && it.key in setOf(
                SearchOperatorKey.AI,
                SearchOperatorKey.TAG,
                SearchOperatorKey.TITLE,
                SearchOperatorKey.DESC,
                SearchOperatorKey.COLLECTION
            )
        }
        val hasPersonClause = parsedQuery.filterClauses.any {
            !it.negated && (it.key == SearchOperatorKey.PERSON || it.key == SearchOperatorKey.FACES)
        }
        val hasPlaceClause = parsedQuery.filterClauses.any { !it.negated && it.key == SearchOperatorKey.PLACE }
        val hasNoteClause = parsedQuery.filterClauses.any { !it.negated && it.key == SearchOperatorKey.NOTE }
        val hasColorClause = parsedQuery.filterClauses.any { !it.negated && it.key == SearchOperatorKey.COLOR }
        val hasNameOrFolderClause = parsedQuery.filterClauses.any {
            !it.negated && it.key in setOf(SearchOperatorKey.NAME, SearchOperatorKey.FOLDER, SearchOperatorKey.ALBUM)
        }
        val matchCategoriesByUri = if (!includeHeavyEnrichment || !searchSettings.showMatchBadges) {
            emptyMap()
        } else HashMap<String, Set<SearchMatchCategory>>(finalList.size).also { outCats ->
        for (item in finalList) {
            val uri = item.uri
            val cats = LinkedHashSet<SearchMatchCategory>()
            if (hasNameOrFolderClause || (coreMatchScores[uri] ?: 0) > 0 || uri in customAlbumMatchUris) {
                cats.add(SearchMatchCategory.FILENAME_FOLDER)
            }
            if (hasTextClause || filter.ocrTextFilter == OcrTextFilter.HAS_TEXT || uri in ocrMatchUris) {
                cats.add(SearchMatchCategory.TEXT_OCR)
            }
            if (
                hasAiClause ||
                filter.selectedTag != null ||
                filter.selectedAiCollection != null ||
                filter.aiFilter == AiFilter.AI_ANALYZED ||
                uri in aiQueryMatches ||
                (freeText.isNotBlank() && customTagsMap[uri]?.any { FuzzySearchMatcher.matches(it, freeText) } == true)
            ) {
                cats.add(SearchMatchCategory.AI_TAGS)
            }
            if (uri in semanticScoresByUri || uri in knowledgeScoresByUri) {
                cats.add(SearchMatchCategory.VISUAL_SEMANTIC)
            }
            if (
                hasPersonClause ||
                filter.selectedPersonId != null ||
                filter.faceFilter == FaceFilter.HAS_FACE ||
                uri in facePersonMatchUris ||
                (freeText.isNotBlank() && customPeopleMap[uri]?.any { FuzzySearchMatcher.matches(it, freeText) } == true)
            ) {
                cats.add(SearchMatchCategory.PEOPLE)
            }
            if (
                hasPlaceClause ||
                filter.selectedPlace != null || filter.selectedCustomPlaceId != null ||
                uri in cachedPlaceMatchUris ||
                uri in customPlaceMatchUris
            ) {
                cats.add(SearchMatchCategory.LOCATION)
            }
            if (hasNoteClause || uri in noteMatchUris) {
                cats.add(SearchMatchCategory.NOTES)
            }
            if (hasColorClause || filter.selectedColor != null || uri in colorMatchUris) {
                cats.add(SearchMatchCategory.COLOR)
            }
            if (cats.isNotEmpty()) {
                outCats[uri] = cats
            }
        }
        }

        val ocrSnippetsByUri: Map<String, String> = if (
            includeHeavyEnrichment &&
            searchSettings.showMatchBadges &&
            freeText.isNotBlank() &&
            ocrMatchUris.isNotEmpty()
        ) {
            val matchedOcrResultUris = finalList
                .asSequence()
                .map { it.uri }
                .filter { it in ocrMatchUris }
                .toList()
            if (matchedOcrResultUris.isEmpty()) {
                emptyMap()
            } else {
                withContext(Dispatchers.IO) {
                    runCatchingNonCancellation {
                        com.amresalehin.emregallery.intelligence.ocr.OcrSearchIndex.get(context)
                            .searchSnippetsForUris(freeText, matchedOcrResultUris)
                    }.getOrDefault(emptyMap())
                }
            }
        } else {
            emptyMap()
        }

        SearchResultData(
            query = q,
            items = finalList,
            dynamicChips = dynamicChips,
            totalPhotosCount = finalList.count { !it.isVideo },
            totalVideosCount = finalList.count { it.isVideo },
            parsedSummary = summaryText,
            matchCategoriesByUri = matchCategoriesByUri,
            ocrSnippetsByUri = ocrSnippetsByUri
        )
    }

    /**
     * Compatibility fallback for an empty/unavailable media index (for example, before
     * the first MediaStore batch has reached SQLite). Normal searches use SQL scores.
     */
    private fun computeCoreMatchScore(item: MediaItem, queryLower: String, allowFuzzy: Boolean = true): Int {
        val name = item.name.lowercase(Locale.ROOT)
        val path = item.relativePath.lowercase(Locale.ROOT)
        var score = 0
        if (name.startsWith(queryLower)) {
            score += 100
        } else if (name.contains(queryLower)) {
            score += 60
        } else if (allowFuzzy) {
            val fuzzyName = FuzzySearchMatcher.score(name, queryLower)
            if (fuzzyName > 0) score += (fuzzyName * 45) / 100
        }
        if (path.contains(queryLower)) {
            score += 30
        } else if (allowFuzzy) {
            val fuzzyPath = FuzzySearchMatcher.score(path, queryLower)
            if (fuzzyPath > 0) score += (fuzzyPath * 24) / 100
        }
        return score
    }

    private fun computeMatchScore(
        item: MediaItem,
        query: String,
        customAlbums: List<CustomAlbum>,
        customTagsMap: Map<String, Set<String>>,
        customPeopleMap: Map<String, Set<String>>,
        aiAnalysis: AiMediaAnalysis? = null,
        ocrMatched: Boolean = false,
        facePersonMatched: Boolean = false,
        searchSettings: SearchSettings = SearchSettings(),
        allowFuzzy: Boolean = true
    ): Int {
        val q = query.lowercase(Locale.ROOT)
        var score = 0

        // Custom tags
        if (searchSettings.includeAlbumsAndTags) {
            val tags = customTagsMap[item.uri] ?: emptySet()
            if (tags.any { it.equals(q, ignoreCase = true) }) score += 80
            else if (tags.any { it.contains(q, ignoreCase = true) }) score += 40
            else if (allowFuzzy && tags.any { FuzzySearchMatcher.matches(it, q) }) score += 28
        }

        // Custom & face-cluster people
        if (searchSettings.includePeopleAndFaces) {
            val people = customPeopleMap[item.uri] ?: emptySet()
            if (people.any { it.equals(q, ignoreCase = true) }) score += 90
            else if (people.any { it.contains(q, ignoreCase = true) }) score += 45
            else if (allowFuzzy && people.any { FuzzySearchMatcher.matches(it, q) }) score += 32
            else if (facePersonMatched) score += 75
        }

        // Custom album
        if (searchSettings.includeAlbumsAndTags) {
            val matchingAlbum = customAlbums.any { it.mediaUris.contains(item.uri) && it.name.contains(q, ignoreCase = true) }
            if (matchingAlbum) score += 50
            else if (allowFuzzy && customAlbums.any { it.mediaUris.contains(item.uri) && FuzzySearchMatcher.matches(it.name, q) }) score += 34
        }

        // Cached Place
        if (searchSettings.includePlaces) {
            val place = PlaceLocationResolver.getCachedPlace(item.uri)
            if (place != null) {
                if (place.contains(q, ignoreCase = true)) score += 70
                else if (allowFuzzy && FuzzySearchMatcher.matches(place, q)) score += 45
            }
        }

        // OCR text is matched by the persistent OCR FTS index. Never open cache
        // files for every media row while computing a result set.
        if (searchSettings.includeOcrText && ocrMatched) score += 40

        // AI-generated metadata (title, description, tags, and suggested collections)
        if (searchSettings.includeAiMetadata && aiAnalysis != null && aiAnalysis.isCompleted) {
            var aiScore = 0
            if (aiAnalysis.title.contains(q, ignoreCase = true)) aiScore += 85
            else if (allowFuzzy && FuzzySearchMatcher.matches(aiAnalysis.title, q)) aiScore += 52
            if (aiAnalysis.suggestedCollections.any { it.contains(q, ignoreCase = true) }) aiScore += 70
            else if (allowFuzzy && aiAnalysis.suggestedCollections.any { FuzzySearchMatcher.matches(it, q) }) aiScore += 44
            if (aiAnalysis.tags.any { it.equals(q, ignoreCase = true) }) aiScore += 80
            else if (aiAnalysis.tags.any { it.contains(q, ignoreCase = true) }) aiScore += 60
            else if (allowFuzzy && aiAnalysis.tags.any { FuzzySearchMatcher.matches(it, q) }) aiScore += 40
            if (aiAnalysis.description.contains(q, ignoreCase = true)) aiScore += 50
            else if (allowFuzzy && FuzzySearchMatcher.matches(aiAnalysis.description, q)) aiScore += 32

            // Multi-word natural query token match across AI fields
            val tokens = q.split(WHITESPACE_REGEX).filter { it.length >= 3 }
            if (tokens.size > 1) {
                val combinedAiText = buildString {
                    append(aiAnalysis.title).append(' ')
                    append(aiAnalysis.description).append(' ')
                    append(aiAnalysis.tags.joinToString(" ")).append(' ')
                    append(aiAnalysis.suggestedCollections.joinToString(" "))
                }.lowercase(Locale.ROOT)
                val matchedTokens = tokens.count {
                    combinedAiText.contains(it) || (allowFuzzy && FuzzySearchMatcher.matches(combinedAiText, it))
                }
                if (matchedTokens > 0) {
                    aiScore += matchedTokens * 25
                }
            }
            score += aiScore
        }

        return score
    }

    private fun extractDynamicChips(
        results: List<MediaItem>,
        customAlbums: List<CustomAlbum>,
        customTagsMap: Map<String, Set<String>>,
        customPeopleMap: Map<String, Set<String>>,
        cachedLocations: Map<String, PhotoMapLocationCache.CachedLocation> = emptyMap()
    ): List<DynamicEntityChip> {
        val chips = mutableListOf<DynamicEntityChip>()
        if (results.isEmpty()) return chips

        val resultUris = results.map { it.uri }.toSet()

        // Real Albums occurring in result set
        for (album in customAlbums) {
            val count = album.mediaUris.count { it in resultUris }
            if (count > 0) {
                chips.add(DynamicEntityChip("album_${album.id}", album.name, count, ChipKind.ALBUM, album.id))
            }
        }

        // Real People occurring in result set
        val personCounts = mutableMapOf<String, Int>()
        for (item in results) {
            val people = customPeopleMap[item.uri] ?: emptySet()
            for (p in people) {
                personCounts[p] = (personCounts[p] ?: 0) + 1
            }
        }
        for ((personName, count) in personCounts) {
            if (count > 0) {
                chips.add(DynamicEntityChip("person_$personName", personName, count, ChipKind.PERSON, "name:$personName"))
            }
        }

        // Real Places (custom keyed by ID + reverse-geocoded keyed by normalized name) occurring in result set
        val customPlaceCounts = LinkedHashMap<String, Pair<CustomMapPlace, Int>>()
        val geoPlaceCounts = LinkedHashMap<String, Pair<String, Int>>()
        val customPlaces = CustomPlaceStore.getInstance(context).getPlaces()
        for (item in results) {
            val pt = cachedLocations[item.uri]?.point
            if (pt != null && customPlaces.isNotEmpty()) {
                for (cp in customPlaces) {
                    if (cp.contains(pt.latitude, pt.longitude)) {
                        val prev = customPlaceCounts[cp.id]
                        customPlaceCounts[cp.id] = cp to ((prev?.second ?: 0) + 1)
                    }
                }
            }
            val place = PlaceLocationResolver.getCachedPlace(item.uri)
            if (!place.isNullOrBlank()) {
                val geoKey = place.lowercase(Locale.ROOT)
                val prev = geoPlaceCounts[geoKey]
                geoPlaceCounts[geoKey] = (prev?.first ?: place) to ((prev?.second ?: 0) + 1)
            }
        }
        for ((id, entry) in customPlaceCounts) {
            val (cp, count) = entry
            if (count > 0) {
                chips.add(DynamicEntityChip("custom_place_$id", cp.name, count, ChipKind.PLACE, cp.id))
            }
        }
        for ((_, entry) in geoPlaceCounts) {
            val (placeName, count) = entry
            if (count > 0) {
                chips.add(DynamicEntityChip("geo_place_$placeName", placeName, count, ChipKind.PLACE, placeName))
            }
        }

        // Real Tags occurring in result set
        val tagCounts = mutableMapOf<String, Int>()
        for (item in results) {
            val tags = customTagsMap[item.uri] ?: emptySet()
            for (t in tags) {
                tagCounts[t] = (tagCounts[t] ?: 0) + 1
            }
        }
        for ((tag, count) in tagCounts) {
            if (count > 0) {
                chips.add(DynamicEntityChip("tag_$tag", "#$tag", count, ChipKind.TAG, tag))
            }
        }

        return chips.sortedByDescending { it.count }.take(6)
    }

    private suspend fun applyStructuredQueryClauses(
        candidates: List<MediaItem>,
        parsed: ParsedSearchQuery,
        nowMillis: Long,
        customAlbums: List<CustomAlbum>,
        customTagsMap: Map<String, Set<String>>,
        customPeopleMap: Map<String, Set<String>>,
        favourites: Set<String>,
        existingAiAnalyses: Map<String, AiMediaAnalysis>,
        faceEngineId: String,
        includeHeavyEnrichment: Boolean = true,
        outColorOperatorScores: MutableMap<String, Float>? = null
    ): List<MediaItem> {
        if (candidates.isEmpty()) return emptyList()
        val clauses = parsed.filterClauses
        val excludedTerms = parsed.excludedTerms
        if (clauses.isEmpty() && excludedTerms.isEmpty()) return candidates

        // Lazily load only the auxiliary stores actually referenced by the query clauses.
        val needsAllAi = clauses.any { clause ->
            clause.key == SearchOperatorKey.TAG ||
                clause.key == SearchOperatorKey.COLLECTION ||
                clause.key == SearchOperatorKey.TITLE ||
                clause.key == SearchOperatorKey.DESC ||
                clause.key == SearchOperatorKey.AIMODEL ||
                (clause.key == SearchOperatorKey.HAS && clause.alternatives.any {
                    val v = it.lowercase(Locale.ROOT)
                    v == "ai" || v == "analyzed" || v == "analysed" || v == "title" || v == "tag" || v == "tags"
                })
        }
        val allAiAnalyses: Map<String, AiMediaAnalysis> = if (needsAllAi) {
            existingAiAnalyses.ifEmpty {
                withContext(Dispatchers.IO) {
                    runCatching { aiStore.getAllCompleted() }.getOrDefault(emptyMap())
                }
            }
        } else {
            existingAiAnalyses
        }

        val needsOcrPresence = clauses.any { clause ->
            clause.key == SearchOperatorKey.HAS && clause.alternatives.any {
                val v = it.lowercase(Locale.ROOT)
                v == "text" || v == "ocr"
            }
        }
        val ocrCachedUris: Set<String> = if (needsOcrPresence) {
            withContext(Dispatchers.IO) {
                runCatchingNonCancellation {
                    com.amresalehin.emregallery.intelligence.ocr.OcrResultStore.get(context).mediaUrisWithText()
                }.getOrDefault(emptySet())
            }
        } else {
            emptySet()
        }

        val needsFaceCounts = clauses.any { clause ->
            clause.key == SearchOperatorKey.FACES ||
                (clause.key == SearchOperatorKey.IS && clause.alternatives.any {
                    val v = it.lowercase(Locale.ROOT)
                    v == "solo" || v == "selfie" || v == "couple" || v == "group" || v == "crowd"
                })
        }
        val faceCountsByUri: Map<String, Int> = if (needsFaceCounts) {
            withContext(Dispatchers.IO) {
                runCatching { faceStore.getFaceCountsByMediaUri(faceEngineId) }.getOrDefault(emptyMap())
            }
        } else {
            emptyMap()
        }

        val needsFacePresence = clauses.any { clause ->
            clause.key == SearchOperatorKey.HAS && clause.alternatives.any {
                val v = it.lowercase(Locale.ROOT)
                v == "face" || v == "faces" || v == "person" || v == "people"
            }
        }
        val mediaUrisWithFaces: Set<String> = if (needsFacePresence) {
            if (faceCountsByUri.isNotEmpty()) {
                faceCountsByUri.filterValues { it > 0 }.keys
            } else {
                withContext(Dispatchers.IO) {
                    runCatching { faceStore.getMediaUrisWithFaces(faceEngineId) }.getOrDefault(emptySet())
                }
            }
        } else {
            emptySet()
        }

        val needsGpsPresence = clauses.any { clause ->
            clause.key == SearchOperatorKey.HAS && clause.alternatives.any {
                val v = it.lowercase(Locale.ROOT)
                v == "gps" || v == "location" || v == "loc"
            }
        }
        val hasLocationPermission = PhotoMapLocationCache.hasMediaLocationPermission(context)
        val cachedLocations = if (needsGpsPresence && hasLocationPermission) {
            withContext(Dispatchers.IO) {
                locationCache.prepareForMediaLocationPermission(context)
                locationCache.scanMediaBatch(context, candidates)
                locationCache.loadAll()
            }
        } else {
            emptyMap()
        }

        val exifByUri: Map<String, ExifMetadataCache.CachedExif> = if (parsed.requiresExif) {
            withContext(Dispatchers.IO) {
                runCatching {
                    exifCache.scanMissing(context, candidates)
                    exifCache.loadAll()
                }.getOrDefault(emptyMap())
            }
        } else {
            emptyMap()
        }

        val unifiedMetaByUri: Map<String, com.amresalehin.emregallery.studio.metadata.UnifiedMediaMetadata> =
            if (parsed.requiresUnifiedMetadata) {
                withContext(Dispatchers.IO) {
                    runCatching {
                        val store = com.amresalehin.emregallery.studio.metadata.UnifiedMetadataStore.getInstance(context)
                        store.scanMissing(context, candidates)
                        store.loadAll()
                    }.getOrDefault(emptyMap())
                }
            } else {
                emptyMap()
            }

        // Pre-resolve named face clusters when `person:` is used.
        val personClusterUrisByName: List<Pair<String, Set<String>>> = if (
            clauses.any { it.key == SearchOperatorKey.PERSON }
        ) {
            withContext(Dispatchers.IO) {
                runCatching {
                    val summaries = faceStore.loadVisiblePeopleCached(faceEngineId)
                        .filter { it.allowSearch && it.displayName.isNotBlank() }
                    val photoUris = candidates.asSequence()
                        .map { it.uri }
                        .distinct()
                        .toList()
                    val index = faceStore.personMediaIndex(faceEngineId, photoUris)
                    summaries.mapNotNull { summary ->
                        val uris = index[summary.id]?.mediaUris
                        if (uris.isNullOrEmpty()) null else summary.displayName to uris
                    }
                }.getOrDefault(emptyList())
            }
        } else {
            emptyList()
        }

        // Pre-resolve OCR / AI text search clauses (`text:`, `ocr:`, `ai:`) in IO once.
        val ocrQueryHitMap = HashMap<String, Set<String>>()
        val aiQueryHitMap = HashMap<String, Set<String>>()
        val textTermsToQuery = clauses
            .filter { it.key == SearchOperatorKey.TEXT }
            .flatMap { it.alternatives }
            .distinct()
        val aiTermsToQuery = clauses
            .filter { it.key == SearchOperatorKey.AI }
            .flatMap { it.alternatives }
            .distinct()
        if (textTermsToQuery.isNotEmpty() || aiTermsToQuery.isNotEmpty() || excludedTerms.isNotEmpty()) {
            withContext(Dispatchers.IO) {
                for (term in (textTermsToQuery + excludedTerms).distinct()) {
                    ocrQueryHitMap[term] = runCatching {
                        TesseractOcr.searchCachedResults(context, term)
                    }.getOrDefault(emptySet())
                }
                for (term in (aiTermsToQuery + excludedTerms).distinct()) {
                    aiQueryHitMap[term] = runCatching {
                        aiStore.searchCompleted(term).keys
                    }.getOrDefault(emptySet())
                }
            }
        }

        // Pre-resolve `note:` and `has:note` clauses in IO once.
        val needsNotes = clauses.any { clause ->
            clause.key == SearchOperatorKey.NOTE ||
                (clause.key == SearchOperatorKey.HAS && clause.alternatives.any {
                    val v = it.lowercase(Locale.ROOT)
                    v == "note" || v == "notes"
                })
        }
        val allNotesByUri: Map<String, String> = if (needsNotes) {
            withContext(Dispatchers.IO) {
                runCatchingNonCancellation {
                    MediaNoteStore.getInstance(context).getAllNotes()
                }.getOrDefault(emptyMap())
            }
        } else {
            emptyMap()
        }

        // Pre-resolve `color:` clauses in IO once.
        val colorQueryHitMap = HashMap<String, Set<String>>()
        val colorClauses = clauses.filter { it.key == SearchOperatorKey.COLOR }
        val colorTermsToQuery = colorClauses
            .flatMap { it.alternatives }
            .distinct()
        val positiveColorTerms = colorClauses
            .filterNot { it.negated }
            .flatMap { it.alternatives }
            .toSet()
        if (colorTermsToQuery.isNotEmpty()) {
            withContext(Dispatchers.IO) {
                val store = MediaColorPaletteStore.getInstance(context)
                val normalizedTerms = colorTermsToQuery.associateWith { MediaColorPaletteStore.normalizeColorKey(it) }
                if (includeHeavyEnrichment && normalizedTerms.values.any { it != null }) {
                    store.ensurePalettesExtracted(context, candidates, maxNewPerPass = 400)
                }
                for ((term, key) in normalizedTerms) {
                    if (key != null) {
                        val ranked = store.getRankedUrisForColor(key)
                        colorQueryHitMap[term] = ranked.keys
                        if (outColorOperatorScores != null && term in positiveColorTerms) {
                            for ((uri, ratio) in ranked) {
                                val prev = outColorOperatorScores[uri]
                                if (prev == null || ratio > prev) {
                                    outColorOperatorScores[uri] = ratio
                                }
                            }
                        }
                    } else {
                        colorQueryHitMap[term] = emptySet()
                    }
                }
            }
        }

        // Pre-resolve CustomMapPlaces when `place:`, `has:place`, or exclusions are used.
        val needsCustomPlaceLocations = CustomPlaceStore.getInstance(context).getPlaces().isNotEmpty() && (
            clauses.any { it.key == SearchOperatorKey.PLACE || it.key == SearchOperatorKey.HAS } ||
                excludedTerms.isNotEmpty()
        )
        val customPlaceLocationsForClause: Map<String, PhotoMapLocationCache.CachedLocation> = if (needsCustomPlaceLocations) {
            cachedLocations.ifEmpty {
                withContext(Dispatchers.IO) {
                    runCatchingNonCancellation { locationCache.loadAll() }.getOrDefault(emptyMap())
                }
            }
        } else {
            emptyMap()
        }
        val allCustomPlaces = CustomPlaceStore.getInstance(context).getPlaces()

        // Pre-compile any `regex:` clauses safely once.
        val compiledRegexMap = HashMap<String, Regex?>()
        clauses.filter { it.key == SearchOperatorKey.REGEX }.forEach { clause ->
            clause.alternatives.forEach { pattern ->
                if (pattern !in compiledRegexMap) {
                    compiledRegexMap[pattern] = runCatching { Regex(pattern, RegexOption.IGNORE_CASE) }.getOrNull()
                }
            }
        }

        // Precompute album membership lookup for `has:album`.
        val albumMemberUris: Set<String> = if (
            clauses.any { clause ->
                clause.key == SearchOperatorKey.HAS && clause.alternatives.any {
                    it.equals("album", ignoreCase = true) || it.equals("albums", ignoreCase = true)
                }
            }
        ) {
            customAlbums.asSequence().flatMap { it.mediaUris.asSequence() }.toHashSet()
        } else {
            emptySet()
        }

        // Pre-parse structured numeric/date/double ranges once per query instead of per media item.
        val parsedNumericRanges = HashMap<Pair<SearchOperatorKey, String>, NumericRange?>()
        val parsedDoubleRanges = HashMap<Pair<SearchOperatorKey, String>, DoubleRange?>()
        val parsedDateRanges = HashMap<String, LongRange?>()
        val parsedBeforeCutoffs = HashMap<String, Long?>()
        val parsedAfterCutoffs = HashMap<String, Long?>()
        val parsedWeekdays = HashMap<String, Set<Int>?>()
        val parsedQuarters = HashMap<String, Int?>()

        for (clause in clauses) {
            for (alt in clause.alternatives) {
                val v = alt.trim()
                if (v.isEmpty()) continue
                val keyPair = clause.key to v
                when (clause.key) {
                    SearchOperatorKey.YEAR, SearchOperatorKey.DAY, SearchOperatorKey.FACES, SearchOperatorKey.ISO ->
                        parsedNumericRanges.getOrPut(keyPair) {
                            SearchQueryParser.parseNumericRange(v, allowHyphenRange = true) { it.toLongOrNull() }
                        }
                    SearchOperatorKey.MONTH ->
                        parsedNumericRanges.getOrPut(keyPair) {
                            SearchQueryParser.parseNumericRange(v, allowHyphenRange = true) { SearchQueryParser.parseMonth(it)?.toLong() }
                        }
                    SearchOperatorKey.AGE ->
                        parsedNumericRanges.getOrPut(keyPair) {
                            SearchQueryParser.parseNumericRange(v) { SearchQueryParser.parseAgeMillis(it) }
                        }
                    SearchOperatorKey.SIZE ->
                        parsedNumericRanges.getOrPut(keyPair) {
                            SearchQueryParser.parseNumericRange(v) { SearchQueryParser.parseSizeBytes(it) }
                        }
                    SearchOperatorKey.DURATION ->
                        parsedNumericRanges.getOrPut(keyPair) {
                            SearchQueryParser.parseNumericRange(v) { SearchQueryParser.parseDurationMillis(it) }
                        }
                    SearchOperatorKey.WIDTH, SearchOperatorKey.HEIGHT ->
                        parsedNumericRanges.getOrPut(keyPair) {
                            SearchQueryParser.parseNumericRange(v) { it.toLongOrNull() }
                        }
                    SearchOperatorKey.MP ->
                        parsedNumericRanges.getOrPut(keyPair) {
                            SearchQueryParser.parseNumericRange(v) { rawNum -> rawNum.toDoubleOrNull()?.let { (it * 10.0).toLong() } }
                        }
                    SearchOperatorKey.RATIO ->
                        parsedDoubleRanges.getOrPut(keyPair) {
                            SearchQueryParser.parseDoubleRange(v, toleranceFraction = 0.04) { SearchQueryParser.parseAspectRatio(it) }
                        }
                    SearchOperatorKey.APERTURE ->
                        parsedDoubleRanges.getOrPut(keyPair) {
                            SearchQueryParser.parseDoubleRange(v, toleranceFraction = 0.03) { SearchQueryParser.parseAperture(it) }
                        }
                    SearchOperatorKey.SHUTTER ->
                        parsedDoubleRanges.getOrPut(keyPair) {
                            SearchQueryParser.parseDoubleRange(v, toleranceFraction = 0.05) { SearchQueryParser.parseShutterSeconds(it) }
                        }
                    SearchOperatorKey.FOCAL ->
                        parsedDoubleRanges.getOrPut(keyPair) {
                            SearchQueryParser.parseDoubleRange(v, toleranceFraction = 0.05) { SearchQueryParser.parseFocalLengthMm(it) }
                        }
                    SearchOperatorKey.DATE, SearchOperatorKey.ADDED, SearchOperatorKey.MODIFIED ->
                        parsedDateRanges.getOrPut(v) { SearchQueryParser.parseDateRangeMillis(v, nowMillis) }
                    SearchOperatorKey.BEFORE ->
                        parsedBeforeCutoffs.getOrPut(v) { SearchQueryParser.parseBeforeMillis(v, nowMillis) }
                    SearchOperatorKey.AFTER ->
                        parsedAfterCutoffs.getOrPut(v) { SearchQueryParser.parseAfterMillis(v, nowMillis) }
                    SearchOperatorKey.QUARTER ->
                        parsedQuarters.getOrPut(v) { SearchQueryParser.parseQuarter(v) }
                    else -> Unit
                }
                if (clause.key == SearchOperatorKey.DAY) {
                    parsedWeekdays.getOrPut(v) { SearchQueryParser.parseDayOfWeek(v) }
                }
            }
        }

        val cal = Calendar.getInstance()

        return candidates.filter { item ->
            val timestamp = getItemTimestamp(item)
            val hasTimestamp = timestamp > 0L
            if (hasTimestamp) {
                cal.timeInMillis = timestamp
            }
            val itemYear = if (hasTimestamp) cal.get(Calendar.YEAR) else -1
            val itemMonth = if (hasTimestamp) cal.get(Calendar.MONTH) + 1 else -1
            val itemDay = if (hasTimestamp) cal.get(Calendar.DAY_OF_MONTH) else -1
            val itemDayOfWeek = if (hasTimestamp) cal.get(Calendar.DAY_OF_WEEK) else -1
            val itemHour = if (hasTimestamp) cal.get(Calendar.HOUR_OF_DAY) else -1

            // 1. Evaluate all structured clauses (AND across clauses, OR across `|` alternatives)
            for (clause in clauses) {
                // Without ACCESS_MEDIA_LOCATION, leave candidates untouched for both `has:gps` and `-has:gps`
                if (!hasLocationPermission &&
                    clause.key == SearchOperatorKey.HAS &&
                    clause.alternatives.all {
                        val lower = it.trim().lowercase(Locale.ROOT)
                        lower == "gps" || lower == "location" || lower == "loc"
                    }
                ) {
                    continue
                }
                val matched = clause.alternatives.any { alt ->
                    matchesOperatorAlternative(
                        item = item,
                        key = clause.key,
                        alt = alt,
                        timestamp = timestamp,
                        hasTimestamp = hasTimestamp,
                        itemYear = itemYear,
                        itemMonth = itemMonth,
                        itemDay = itemDay,
                        itemDayOfWeek = itemDayOfWeek,
                        itemHour = itemHour,
                        nowMillis = nowMillis,
                        customAlbums = customAlbums,
                        customTagsMap = customTagsMap,
                        customPeopleMap = customPeopleMap,
                        favourites = favourites,
                        allAiAnalyses = allAiAnalyses,
                        ocrCachedUris = ocrCachedUris,
                        mediaUrisWithFaces = mediaUrisWithFaces,
                        faceCountsByUri = faceCountsByUri,
                        cachedLocations = cachedLocations,
                        hasLocationPermission = hasLocationPermission,
                        exifByUri = exifByUri,
                        unifiedMetaByUri = unifiedMetaByUri,
                        personClusterUrisByName = personClusterUrisByName,
                        ocrQueryHitMap = ocrQueryHitMap,
                        aiQueryHitMap = aiQueryHitMap,
                        compiledRegexMap = compiledRegexMap,
                        albumMemberUris = albumMemberUris,
                        parsedNumericRanges = parsedNumericRanges,
                        parsedDoubleRanges = parsedDoubleRanges,
                        parsedDateRanges = parsedDateRanges,
                        parsedBeforeCutoffs = parsedBeforeCutoffs,
                        parsedAfterCutoffs = parsedAfterCutoffs,
                        parsedWeekdays = parsedWeekdays,
                        parsedQuarters = parsedQuarters,
                        allNotesByUri = allNotesByUri,
                        colorQueryHitMap = colorQueryHitMap,
                        customPlaceLocations = customPlaceLocationsForClause,
                        allCustomPlaces = allCustomPlaces
                    )
                }
                if (if (clause.negated) matched else !matched) {
                    return@filter false
                }
            }

            // 2. Evaluate negated free-text terms (e.g. `-receipt`)
            for (excluded in excludedTerms) {
                val matchesNameOrPath = FuzzySearchMatcher.matches(item.name, excluded) ||
                    FuzzySearchMatcher.matches(item.relativePath, excluded)
                val matchesTags = customTagsMap[item.uri]?.any { FuzzySearchMatcher.matches(it, excluded) } == true
                val matchesPeople = customPeopleMap[item.uri]?.any { FuzzySearchMatcher.matches(it, excluded) } == true
                val matchesAlbum = customAlbums.any { item.uri in it.mediaUris && FuzzySearchMatcher.matches(it.name, excluded) }
                val matchesPlace = (PlaceLocationResolver.getCachedPlace(item.uri)?.let {
                    FuzzySearchMatcher.matches(it, excluded)
                } == true) || (customPlaceLocationsForClause[item.uri]?.point?.let { pt ->
                    allCustomPlaces.any { cp ->
                        FuzzySearchMatcher.matches(cp.name, excluded) && cp.contains(pt.latitude, pt.longitude)
                    }
                } == true)
                val matchesOcr = ocrQueryHitMap[excluded]?.contains(item.uri) == true
                val matchesAi = aiQueryHitMap[excluded]?.contains(item.uri) == true
                if (matchesNameOrPath || matchesTags || matchesPeople || matchesAlbum || matchesPlace || matchesOcr || matchesAi) {
                    return@filter false
                }
            }

            true
        }
    }

    private fun matchesOperatorAlternative(
        item: MediaItem,
        key: SearchOperatorKey,
        alt: String,
        timestamp: Long,
        hasTimestamp: Boolean,
        itemYear: Int,
        itemMonth: Int,
        itemDay: Int,
        itemDayOfWeek: Int,
        itemHour: Int,
        nowMillis: Long,
        customAlbums: List<CustomAlbum>,
        customTagsMap: Map<String, Set<String>>,
        customPeopleMap: Map<String, Set<String>>,
        favourites: Set<String>,
        allAiAnalyses: Map<String, AiMediaAnalysis>,
        ocrCachedUris: Set<String>,
        mediaUrisWithFaces: Set<String>,
        faceCountsByUri: Map<String, Int>,
        cachedLocations: Map<String, PhotoMapLocationCache.CachedLocation>,
        hasLocationPermission: Boolean,
        exifByUri: Map<String, ExifMetadataCache.CachedExif>,
        unifiedMetaByUri: Map<String, com.amresalehin.emregallery.studio.metadata.UnifiedMediaMetadata> = emptyMap(),
        personClusterUrisByName: List<Pair<String, Set<String>>>,
        ocrQueryHitMap: Map<String, Set<String>>,
        aiQueryHitMap: Map<String, Set<String>>,
        compiledRegexMap: Map<String, Regex?>,
        albumMemberUris: Set<String>,
        parsedNumericRanges: Map<Pair<SearchOperatorKey, String>, NumericRange?> = emptyMap(),
        parsedDoubleRanges: Map<Pair<SearchOperatorKey, String>, DoubleRange?> = emptyMap(),
        parsedDateRanges: Map<String, LongRange?> = emptyMap(),
        parsedBeforeCutoffs: Map<String, Long?> = emptyMap(),
        parsedAfterCutoffs: Map<String, Long?> = emptyMap(),
        parsedWeekdays: Map<String, Set<Int>?> = emptyMap(),
        parsedQuarters: Map<String, Int?> = emptyMap(),
        allNotesByUri: Map<String, String> = emptyMap(),
        colorQueryHitMap: Map<String, Set<String>> = emptyMap(),
        customPlaceLocations: Map<String, PhotoMapLocationCache.CachedLocation> = emptyMap(),
        allCustomPlaces: List<CustomMapPlace> = emptyList()
    ): Boolean {
        val v = alt.trim()
        if (v.isEmpty()) return true
        val lower = v.lowercase(Locale.ROOT)

        fun effectiveFaceCount(): Int {
            val detected = faceCountsByUri[item.uri] ?: 0
            val manual = customPeopleMap[item.uri]?.size ?: 0
            return maxOf(detected, manual)
        }

        return when (key) {
            SearchOperatorKey.YEAR -> {
                if (!hasTimestamp) return false
                val range = parsedNumericRanges[key to v] ?: return false
                range.matches(itemYear.toLong())
            }

            SearchOperatorKey.MONTH -> {
                if (!hasTimestamp) return false
                val range = parsedNumericRanges[key to v] ?: return false
                range.matches(itemMonth.toLong())
            }

            SearchOperatorKey.DAY -> {
                if (!hasTimestamp) return false
                val weekdays = parsedWeekdays[v]
                if (weekdays != null) {
                    itemDayOfWeek in weekdays
                } else {
                    val range = parsedNumericRanges[key to v] ?: return false
                    range.matches(itemDay.toLong())
                }
            }

            SearchOperatorKey.DATE -> {
                if (!hasTimestamp) return false
                val range = parsedDateRanges[v] ?: return false
                timestamp in range
            }

            SearchOperatorKey.BEFORE -> {
                if (!hasTimestamp) return false
                val cutoff = parsedBeforeCutoffs[v] ?: return false
                timestamp < cutoff
            }

            SearchOperatorKey.AFTER -> {
                if (!hasTimestamp) return false
                val cutoff = parsedAfterCutoffs[v] ?: return false
                timestamp > cutoff
            }

            SearchOperatorKey.TIME -> {
                if (!hasTimestamp || itemHour !in 0..23) return false
                SearchQueryParser.matchesTimeOfDay(itemHour, v)
            }

            SearchOperatorKey.SEASON -> {
                if (!hasTimestamp || itemMonth !in 1..12) return false
                SearchQueryParser.matchesSeason(itemMonth, v)
            }

            SearchOperatorKey.QUARTER -> {
                if (!hasTimestamp || itemMonth !in 1..12) return false
                val q = parsedQuarters[v] ?: return false
                val itemQuarter = ((itemMonth - 1) / 3) + 1
                itemQuarter == q
            }

            SearchOperatorKey.ADDED -> {
                val addedMillis = item.dateAddedSeconds * 1000L
                if (addedMillis <= 0L) return false
                val range = parsedDateRanges[v] ?: return false
                addedMillis in range
            }

            SearchOperatorKey.MODIFIED -> {
                val modMillis = item.dateModifiedSeconds * 1000L
                if (modMillis <= 0L) return false
                val range = parsedDateRanges[v] ?: return false
                modMillis in range
            }

            SearchOperatorKey.AGE -> {
                if (!hasTimestamp) return false
                val ageMillis = (nowMillis - timestamp).coerceAtLeast(0L)
                val range = parsedNumericRanges[key to v] ?: return false
                range.matches(ageMillis)
            }

            SearchOperatorKey.TAG -> {
                val userTags = customTagsMap[item.uri].orEmpty()
                val aiTags = allAiAnalyses[item.uri]?.tags.orEmpty()
                userTags.any { FuzzySearchMatcher.matches(it, v) } ||
                    aiTags.any { FuzzySearchMatcher.matches(it, v) }
            }

            SearchOperatorKey.TYPE -> matchesMediaTypeValue(item, lower)

            SearchOperatorKey.EXT -> {
                val cleanExt = lower.removePrefix(".")
                val itemExt = SearchQueryParser.extractExtension(item)
                val mime = item.mimeType?.lowercase(Locale.ROOT).orEmpty()
                when (cleanExt) {
                    "jpg", "jpeg" -> itemExt == "jpg" || itemExt == "jpeg" || mime == "image/jpeg"
                    "raw" -> SearchQueryParser.isRawFormat(item)
                    else -> itemExt == cleanExt || mime.contains(cleanExt)
                }
            }

            SearchOperatorKey.FOLDER -> {
                val path = item.relativePath.trim().trim('/')
                if (path.isBlank()) {
                    lower == "root" || lower == "internal"
                } else {
                    path.contains(v, ignoreCase = true) ||
                        path.split('/').any { segment -> FuzzySearchMatcher.matches(segment, v) }
                }
            }

            SearchOperatorKey.ALBUM -> {
                customAlbums.any { album ->
                    item.uri in album.mediaUris && FuzzySearchMatcher.matches(album.name, v)
                }
            }

            SearchOperatorKey.PERSON -> {
                val matchesManual = customPeopleMap[item.uri]?.any { FuzzySearchMatcher.matches(it, v) } == true
                if (matchesManual) return true
                personClusterUrisByName.any { (name, uris) ->
                    item.uri in uris && FuzzySearchMatcher.matches(name, v)
                }
            }

            SearchOperatorKey.FACES -> {
                val count = effectiveFaceCount()
                when (lower) {
                    "none", "no" -> count == 0
                    "solo", "selfie", "one" -> count == 1
                    "couple", "pair", "two" -> count == 2
                    "group" -> count >= 3
                    "crowd" -> count >= 5
                    else -> {
                        val range = parsedNumericRanges[key to v] ?: return false
                        range.matches(count.toLong())
                    }
                }
            }

            SearchOperatorKey.PLACE -> {
                val point = cachedLocations[item.uri]?.point ?: customPlaceLocations[item.uri]?.point
                val matchingNamedCustomPlaces = allCustomPlaces.filter { cp ->
                    FuzzySearchMatcher.matches(cp.name, v)
                }
                if (matchingNamedCustomPlaces.isNotEmpty()) {
                    val pt = point ?: return false
                    return matchingNamedCustomPlaces.any { cp -> cp.contains(pt.latitude, pt.longitude) }
                }
                val place = PlaceLocationResolver.getCachedPlace(item.uri)
                    ?: point?.let { pt ->
                        PlaceLocationResolver.getCachedPlaceForPoint(pt.latitude, pt.longitude)?.also {
                            PlaceLocationResolver.bindCachedUriToPlace(item.uri, it)
                        }
                    }
                place != null && FuzzySearchMatcher.matches(place, v)
            }

            SearchOperatorKey.NOTE -> {
                val note = allNotesByUri[item.uri] ?: return false
                note.contains(v, ignoreCase = true) || FuzzySearchMatcher.matches(note, v)
            }

            SearchOperatorKey.COLOR -> {
                colorQueryHitMap[v]?.contains(item.uri) == true
            }

            SearchOperatorKey.COLLECTION -> {
                allAiAnalyses[item.uri]?.suggestedCollections?.any {
                    FuzzySearchMatcher.matches(it, v)
                } == true
            }

            SearchOperatorKey.TITLE -> {
                val aiTitle = allAiAnalyses[item.uri]?.title.orEmpty()
                aiTitle.isNotBlank() && FuzzySearchMatcher.matches(aiTitle, v)
            }

            SearchOperatorKey.DESC -> {
                val aiDesc = allAiAnalyses[item.uri]?.description.orEmpty()
                aiDesc.isNotBlank() && FuzzySearchMatcher.matches(aiDesc, v)
            }

            SearchOperatorKey.AIMODEL -> {
                val model = allAiAnalyses[item.uri]?.modelUsed.orEmpty()
                model.isNotBlank() && (model.contains(v, ignoreCase = true) || FuzzySearchMatcher.matches(model, v))
            }

            SearchOperatorKey.TEXT -> {
                ocrQueryHitMap[v]?.contains(item.uri) == true
            }

            SearchOperatorKey.AI -> {
                aiQueryHitMap[v]?.contains(item.uri) == true
            }

            SearchOperatorKey.NAME -> {
                item.name.contains(v, ignoreCase = true) || FuzzySearchMatcher.matches(item.name, v)
            }

            SearchOperatorKey.REGEX -> {
                val regex = compiledRegexMap[v] ?: return false
                regex.containsMatchIn(item.name) || regex.containsMatchIn(item.relativePath)
            }

            SearchOperatorKey.SOURCE -> SearchQueryParser.matchesSource(item, v)

            SearchOperatorKey.IS -> when (lower) {
                "fav", "favorite", "favorites", "favourite", "favourites", "starred" -> item.uri in favourites
                "solo", "selfie" -> effectiveFaceCount() == 1
                "couple" -> effectiveFaceCount() == 2
                "group" -> effectiveFaceCount() >= 3
                "crowd" -> effectiveFaceCount() >= 5
                "edited" -> SearchQueryParser.isEdited(item, exifByUri[item.uri]?.software.orEmpty())
                "burst" -> SearchQueryParser.isBurst(item)
                "motion", "live" -> SearchQueryParser.isMotionPhoto(item)
                "hdr" -> SearchQueryParser.isHdr(item)
                "raw" -> SearchQueryParser.isRawFormat(item)
                "rotated" -> ((item.orientationDegrees % 360) + 360) % 360 != 0
                "whatsapp", "camera", "downloaded", "downloads" -> SearchQueryParser.matchesSource(item, lower)
                else -> matchesMediaTypeValue(item, lower)
            }

            SearchOperatorKey.HAS -> when (lower) {
                "gps", "location", "loc" -> {
                    if (!hasLocationPermission) true else cachedLocations[item.uri]?.point != null
                }
                "place" -> {
                    !PlaceLocationResolver.getCachedPlace(item.uri).isNullOrBlank() ||
                        (customPlaceLocations[item.uri]?.point?.let { pt ->
                            allCustomPlaces.any { cp -> cp.contains(pt.latitude, pt.longitude) }
                        } == true)
                }
                "text", "ocr" -> item.uri in ocrCachedUris
                "face", "faces", "person", "people" -> {
                    item.uri in mediaUrisWithFaces || customPeopleMap[item.uri]?.isNotEmpty() == true
                }
                "ai", "analyzed", "analysed" -> item.uri in allAiAnalyses
                "title" -> !allAiAnalyses[item.uri]?.title.isNullOrBlank()
                "tag", "tags" -> {
                    customTagsMap[item.uri]?.isNotEmpty() == true ||
                        allAiAnalyses[item.uri]?.tags?.isNotEmpty() == true
                }
                "album", "albums" -> item.uri in albumMemberUris
                "exif" -> exifByUri[item.uri]?.hasExif == true
                "camera" -> !exifByUri[item.uri]?.cameraDisplayName.isNullOrBlank()
                "lens" -> !exifByUri[item.uri]?.lens.isNullOrBlank()
                "flash" -> exifByUri[item.uri]?.flashFired == true
                "duration", "audio" -> item.isVideo && item.durationMillis > 0L
                "note", "notes" -> !allNotesByUri[item.uri].isNullOrBlank()
                "xmp" -> unifiedMetaByUri[item.uri]?.hasXmp == true
                "iptc" -> unifiedMetaByUri[item.uri]?.hasIptc == true
                "sidecar", "xmp-sidecar" -> unifiedMetaByUri[item.uri]?.hasSidecarXmp == true
                "takeout" -> unifiedMetaByUri[item.uri]?.hasTakeoutJson == true
                "c2pa", "credentials" -> unifiedMetaByUri[item.uri]?.c2pa?.present == true
                "hdr" -> unifiedMetaByUri[item.uri]?.video?.isHdr == true || unifiedMetaByUri[item.uri]?.computational?.isUltraHdr == true
                "makernote", "makernotes" -> unifiedMetaByUri[item.uri]?.hasMakerNotes == true
                "conflict", "conflicts" -> unifiedMetaByUri[item.uri]?.hasConflict == true
                "motion", "motionphoto" -> unifiedMetaByUri[item.uri]?.computational?.isMotionPhoto == true
                "ultrahdr" -> unifiedMetaByUri[item.uri]?.computational?.isUltraHdr == true
                else -> false
            }

            SearchOperatorKey.SIZE -> {
                when (lower) {
                    "large", "big" -> item.sizeBytes >= 5L * 1024L * 1024L
                    "medium" -> item.sizeBytes in (500L * 1024L)..(5L * 1024L * 1024L)
                    "small", "tiny" -> item.sizeBytes in 1L until (500L * 1024L)
                    else -> {
                        val range = parsedNumericRanges[key to v] ?: return false
                        range.matches(item.sizeBytes)
                    }
                }
            }

            SearchOperatorKey.DURATION -> {
                if (!item.isVideo) return false
                when (lower) {
                    "short" -> item.durationMillis in 1L..15_000L
                    "medium" -> item.durationMillis in 15_001L..60_000L
                    "long" -> item.durationMillis >= 60_000L
                    else -> {
                        val range = parsedNumericRanges[key to v] ?: return false
                        range.matches(item.durationMillis)
                    }
                }
            }

            SearchOperatorKey.WIDTH -> {
                val (w, _) = SearchQueryParser.effectiveDimensions(item)
                if (w <= 0) return false
                val range = parsedNumericRanges[key to v] ?: return false
                range.matches(w.toLong())
            }

            SearchOperatorKey.HEIGHT -> {
                val (_, h) = SearchQueryParser.effectiveDimensions(item)
                if (h <= 0) return false
                val range = parsedNumericRanges[key to v] ?: return false
                range.matches(h.toLong())
            }

            SearchOperatorKey.ORIENTATION -> when (lower) {
                "portrait", "vertical" -> SearchQueryParser.isPortrait(item)
                "landscape", "horizontal" -> SearchQueryParser.isLandscape(item)
                "square" -> SearchQueryParser.isSquare(item)
                "panorama", "pano" -> SearchQueryParser.isPanorama(item)
                else -> false
            }

            SearchOperatorKey.RATIO -> {
                val (w, h) = SearchQueryParser.effectiveDimensions(item)
                if (w <= 0 || h <= 0) return false
                val actual = w.toDouble() / h.toDouble()
                when (lower) {
                    "square" -> actual in 0.96..1.04
                    "widescreen", "wide" -> actual in 1.70..1.85
                    "story", "reel", "reels" -> actual in 0.53..0.59
                    "cinema", "cinematic", "ultrawide" -> actual >= 2.0
                    "tall" -> actual <= 0.65
                    else -> {
                        val range = parsedDoubleRanges[key to v] ?: return false
                        range.matches(actual)
                    }
                }
            }

            SearchOperatorKey.RESOLUTION -> {
                val (w, h) = SearchQueryParser.effectiveDimensions(item)
                if (w <= 0 || h <= 0) return false
                val longSide = maxOf(w, h)
                val shortSide = minOf(w, h)
                when (lower) {
                    "4k", "uhd", "2160p" -> longSide >= 3840 && shortSide >= 2160
                    "2k", "1440p", "qhd" -> longSide >= 2560 && shortSide >= 1440
                    "hd", "fhd", "1080p" -> longSide >= 1920 && shortSide >= 1080
                    "720p" -> longSide >= 1280 && shortSide >= 720
                    "sd" -> shortSide < 720
                    else -> false
                }
            }

            SearchOperatorKey.MP -> {
                val (w, h) = SearchQueryParser.effectiveDimensions(item)
                if (w <= 0 || h <= 0) return false
                val itemDeciMp = (w.toLong() * h.toLong()) / 100_000L
                val range = parsedNumericRanges[key to v] ?: return false
                range.matches(itemDeciMp)
            }

            SearchOperatorKey.CAMERA -> {
                val exif = exifByUri[item.uri] ?: return false
                val display = exif.cameraDisplayName
                display.isNotBlank() && (
                    display.contains(v, ignoreCase = true) ||
                        FuzzySearchMatcher.matches(display, v) ||
                        FuzzySearchMatcher.matches(exif.make, v) ||
                        FuzzySearchMatcher.matches(exif.model, v)
                    )
            }

            SearchOperatorKey.MAKE -> {
                val make = exifByUri[item.uri]?.make.orEmpty()
                make.isNotBlank() && (make.contains(v, ignoreCase = true) || FuzzySearchMatcher.matches(make, v))
            }

            SearchOperatorKey.MODEL -> {
                val model = exifByUri[item.uri]?.model.orEmpty()
                model.isNotBlank() && (model.contains(v, ignoreCase = true) || FuzzySearchMatcher.matches(model, v))
            }

            SearchOperatorKey.LENS -> {
                val lens = exifByUri[item.uri]?.lens.orEmpty()
                lens.isNotBlank() && (lens.contains(v, ignoreCase = true) || FuzzySearchMatcher.matches(lens, v))
            }

            SearchOperatorKey.ISO -> {
                val iso = exifByUri[item.uri]?.iso ?: return false
                when (lower) {
                    "low" -> iso <= 200
                    "medium" -> iso in 201..1599
                    "high" -> iso >= 1600
                    else -> {
                        val range = parsedNumericRanges[key to v] ?: return false
                        range.matches(iso.toLong())
                    }
                }
            }

            SearchOperatorKey.APERTURE -> {
                val ap = exifByUri[item.uri]?.aperture ?: return false
                when (lower) {
                    "wide", "fast", "bokeh" -> ap <= 2.2
                    "narrow", "sharp" -> ap >= 8.0
                    else -> {
                        val range = parsedDoubleRanges[key to v] ?: return false
                        range.matches(ap)
                    }
                }
            }

            SearchOperatorKey.SHUTTER -> {
                val sec = exifByUri[item.uri]?.shutterSeconds ?: return false
                when (lower) {
                    "fast" -> sec <= 1.0 / 500.0
                    "slow", "long" -> sec >= 0.5
                    else -> {
                        val range = parsedDoubleRanges[key to v] ?: return false
                        range.matches(sec)
                    }
                }
            }

            SearchOperatorKey.FOCAL -> {
                val exif = exifByUri[item.uri] ?: return false
                val fl = exif.focalLength35mm?.toDouble() ?: exif.focalLengthMm ?: return false
                when (lower) {
                    "ultrawide" -> fl <= 18.0
                    "wide" -> fl <= 28.0
                    "normal", "standard" -> fl in 35.0..60.0
                    "tele", "telephoto", "zoom" -> fl >= 70.0
                    else -> {
                        val range = parsedDoubleRanges[key to v] ?: return false
                        range.matches(fl)
                    }
                }
            }

            SearchOperatorKey.FLASH -> {
                val fired = exifByUri[item.uri]?.flashFired ?: return false
                when (lower) {
                    "on", "yes", "true", "fired", "1" -> fired
                    "off", "no", "false", "0" -> !fired
                    else -> false
                }
            }

            SearchOperatorKey.SOFTWARE -> {
                val sw = exifByUri[item.uri]?.software.orEmpty()
                sw.isNotBlank() && (sw.contains(v, ignoreCase = true) || FuzzySearchMatcher.matches(sw, v))
            }

            SearchOperatorKey.AUTHOR -> {
                val a = unifiedMetaByUri[item.uri]?.author.orEmpty()
                a.isNotBlank() && (a.contains(v, ignoreCase = true) || FuzzySearchMatcher.matches(a, v))
            }

            SearchOperatorKey.COPYRIGHT -> {
                val c = unifiedMetaByUri[item.uri]?.copyright.orEmpty()
                c.isNotBlank() && (c.contains(v, ignoreCase = true) || FuzzySearchMatcher.matches(c, v))
            }

            SearchOperatorKey.RATING -> {
                val r = unifiedMetaByUri[item.uri]?.rating ?: return false
                val range = SearchQueryParser.parseNumericRange(v, allowHyphenRange = true) { it.toLongOrNull() }
                    ?: return false
                range.matches(r.toLong())
            }

            SearchOperatorKey.LABEL -> {
                val lbl = unifiedMetaByUri[item.uri]?.label.orEmpty()
                lbl.isNotBlank() && lbl.contains(v, ignoreCase = true)
            }

            SearchOperatorKey.KEYWORD -> {
                val kws = unifiedMetaByUri[item.uri]?.keywords ?: return false
                kws.any { it.contains(v, ignoreCase = true) || FuzzySearchMatcher.matches(it, v) }
            }

            SearchOperatorKey.CITY -> {
                val c = unifiedMetaByUri[item.uri]?.city.orEmpty()
                c.isNotBlank() && (c.contains(v, ignoreCase = true) || FuzzySearchMatcher.matches(c, v))
            }

            SearchOperatorKey.COUNTRY -> {
                val c = unifiedMetaByUri[item.uri]?.country.orEmpty()
                c.isNotBlank() && (c.contains(v, ignoreCase = true) || FuzzySearchMatcher.matches(c, v))
            }

            SearchOperatorKey.CODEC -> {
                val vc = unifiedMetaByUri[item.uri]?.video?.videoCodec.orEmpty()
                vc.isNotBlank() && vc.contains(v, ignoreCase = true)
            }

            SearchOperatorKey.FPS -> {
                val fps = unifiedMetaByUri[item.uri]?.video?.frameRate
                    ?: unifiedMetaByUri[item.uri]?.video?.captureFrameRate
                    ?: return false
                val range = SearchQueryParser.parseDoubleRange(v) { it.removeSuffix("fps").toDoubleOrNull() }
                    ?: return false
                range.matches(fps)
            }

            SearchOperatorKey.HDR -> {
                val hdrFmt = unifiedMetaByUri[item.uri]?.video?.hdrFormat.orEmpty()
                val ultra = unifiedMetaByUri[item.uri]?.computational?.isUltraHdr == true
                when (lower) {
                    "yes", "true", "any" -> (hdrFmt.isNotBlank() && !hdrFmt.equals("SDR", ignoreCase = true)) || ultra
                    "no", "false", "sdr" -> (hdrFmt.isBlank() || hdrFmt.equals("SDR", ignoreCase = true)) && !ultra
                    "dovi", "dolby", "dolbyvision" -> hdrFmt.contains("dolby", ignoreCase = true)
                    else -> hdrFmt.contains(v, ignoreCase = true)
                }
            }

            SearchOperatorKey.BITRATE -> {
                val bps = unifiedMetaByUri[item.uri]?.video?.bitrateBps ?: return false
                val mbps = bps / 1_000_000.0
                val range = SearchQueryParser.parseDoubleRange(v) {
                    it.lowercase(Locale.ROOT).removeSuffix("mbps").removeSuffix("m").toDoubleOrNull()
                } ?: return false
                range.matches(mbps)
            }

            SearchOperatorKey.AUDIOCODEC -> {
                val ac = unifiedMetaByUri[item.uri]?.video?.audioCodec.orEmpty()
                ac.isNotBlank() && ac.contains(v, ignoreCase = true)
            }

            SearchOperatorKey.ALTITUDE -> {
                val alt = unifiedMetaByUri[item.uri]?.altitudeMeters ?: return false
                val range = SearchQueryParser.parseDoubleRange(v) {
                    it.lowercase(Locale.ROOT).removeSuffix("m").toDoubleOrNull()
                } ?: return false
                range.matches(alt)
            }

            SearchOperatorKey.DATESOURCE -> {
                val src = unifiedMetaByUri[item.uri]?.captureDateSource ?: return false
                src.name.contains(v, ignoreCase = true) || src.displayName.contains(v, ignoreCase = true)
            }

            SearchOperatorKey.METADATA -> {
                val m = unifiedMetaByUri[item.uri] ?: return false
                when (lower) {
                    "conflict", "conflicts" -> m.hasConflict
                    "c2pa" -> m.c2pa.present
                    "ai", "c2pa-ai" -> m.c2pa.aiGenerated
                    "sidecar", "xmp" -> m.hasSidecarXmp
                    "takeout" -> m.hasTakeoutJson
                    "hdr" -> m.video?.isHdr == true || m.computational.isUltraHdr
                    "motion" -> m.computational.isMotionPhoto
                    "ultrahdr" -> m.computational.isUltraHdr
                    "rawpair" -> m.computational.hasRawCompanion
                    else -> false
                }
            }

            SearchOperatorKey.SORT, SearchOperatorKey.LIMIT -> true
        }
    }

    private fun matchesMediaTypeValue(item: MediaItem, lower: String): Boolean = when (lower) {
        "photo", "photos", "image", "images", "img", "pic", "pics", "picture", "pictures" ->
            !item.isVideo && !isGif(item)
        "video", "videos", "vid", "vids", "movie", "clip" -> item.isVideo
        "gif", "gifs", "animated" -> isGif(item)
        "screenshot", "screenshots", "ss" -> SearchQueryParser.isScreenshot(item)
        "portrait", "vertical" -> SearchQueryParser.isPortrait(item)
        "landscape", "horizontal" -> SearchQueryParser.isLandscape(item)
        "square" -> SearchQueryParser.isSquare(item)
        "panorama", "pano" -> SearchQueryParser.isPanorama(item)
        else -> false
    }

    private fun buildOperatorKeySuggestions(
        completion: OperatorCompletionContext
    ): List<SearchSuggestion> {
        val lower = completion.rawKey.lowercase(Locale.ROOT)
        val negPrefix = if (completion.negated) "-" else ""
        val hints = listOf(
            Triple(SearchOperatorKey.YEAR, "year:", "Filter by year (e.g. year:2026)"),
            Triple(SearchOperatorKey.MONTH, "month:", "Filter by month (e.g. month:mar)"),
            Triple(SearchOperatorKey.TAG, "tag:", "Filter by tag (e.g. tag:book)"),
            Triple(SearchOperatorKey.TYPE, "type:", "photo, video, gif, screenshot, portrait"),
            Triple(SearchOperatorKey.DATE, "date:", "today, last30d, 2026-03, 2026-03-15"),
            Triple(SearchOperatorKey.TIME, "time:", "morning, evening, night, golden, 9..17"),
            Triple(SearchOperatorKey.SEASON, "season:", "spring, summer, monsoon, autumn, winter"),
            Triple(SearchOperatorKey.QUARTER, "quarter:", "q1, q2, q3, q4"),
            Triple(SearchOperatorKey.BEFORE, "before:", "Items before a date (e.g. before:2026-06)"),
            Triple(SearchOperatorKey.AFTER, "after:", "Items after a date (e.g. after:2026-01)"),
            Triple(SearchOperatorKey.ADDED, "added:", "When added to device (e.g. added:last7d)"),
            Triple(SearchOperatorKey.MODIFIED, "modified:", "When last modified (e.g. modified:today)"),
            Triple(SearchOperatorKey.AGE, "age:", "How old (e.g. age:<7d, age:>1y)"),
            Triple(SearchOperatorKey.FOLDER, "folder:", "Device folder (e.g. folder:Camera)"),
            Triple(SearchOperatorKey.SOURCE, "source:", "camera, whatsapp, instagram, screenshots"),
            Triple(SearchOperatorKey.ALBUM, "album:", "Filter by custom album"),
            Triple(SearchOperatorKey.PERSON, "person:", "Filter by person name"),
            Triple(SearchOperatorKey.FACES, "faces:", "Face count (0, 1, >=2, solo, group)"),
            Triple(SearchOperatorKey.PLACE, "place:", "Filter by location / city"),
            Triple(SearchOperatorKey.COLOR, "color:", "Dominant color (red, blue, green, black, white)"),
            Triple(SearchOperatorKey.EXT, "ext:", "File format (jpg, png, mp4, gif, raw)"),
            Triple(SearchOperatorKey.RATIO, "ratio:", "Aspect ratio (16:9, 4:3, 9:16, 1:1, cinema)"),
            Triple(SearchOperatorKey.CAMERA, "camera:", "EXIF camera make/model (e.g. camera:pixel)"),
            Triple(SearchOperatorKey.MAKE, "make:", "Camera brand (e.g. make:sony)"),
            Triple(SearchOperatorKey.MODEL, "model:", "Camera model"),
            Triple(SearchOperatorKey.LENS, "lens:", "EXIF lens model (e.g. lens:50mm)"),
            Triple(SearchOperatorKey.ISO, "iso:", "EXIF ISO (e.g. iso:>800, iso:low)"),
            Triple(SearchOperatorKey.APERTURE, "aperture:", "EXIF f-stop (e.g. aperture:<=2.0)"),
            Triple(SearchOperatorKey.SHUTTER, "shutter:", "EXIF shutter speed (e.g. shutter:<1/500)"),
            Triple(SearchOperatorKey.FOCAL, "focal:", "EXIF focal length (e.g. focal:>=50mm)"),
            Triple(SearchOperatorKey.FLASH, "flash:", "Flash fired (flash:on or flash:off)"),
            Triple(SearchOperatorKey.SOFTWARE, "software:", "Editing app (lightroom, snapseed)"),
            Triple(SearchOperatorKey.AUTHOR, "author:", "Creator / photographer (IPTC/XMP)"),
            Triple(SearchOperatorKey.COPYRIGHT, "copyright:", "Copyright notice (EXIF/IPTC/XMP)"),
            Triple(SearchOperatorKey.RATING, "rating:", "Star rating (e.g. rating:>=4)"),
            Triple(SearchOperatorKey.LABEL, "label:", "XMP color label (red, green, approved)"),
            Triple(SearchOperatorKey.KEYWORD, "keyword:", "IPTC/XMP keyword"),
            Triple(SearchOperatorKey.CODEC, "codec:", "Video codec (hevc, av1, h264, vp9)"),
            Triple(SearchOperatorKey.FPS, "fps:", "Video frame rate (e.g. fps:>=60)"),
            Triple(SearchOperatorKey.HDR, "hdr:", "HDR format (hdr10, hlg, dovi, yes)"),
            Triple(SearchOperatorKey.ALTITUDE, "altitude:", "GPS altitude in meters (e.g. altitude:>1000m)"),
            Triple(SearchOperatorKey.DATESOURCE, "datesource:", "Date provenance (exif, xmp, takeout, mediastore)"),
            Triple(SearchOperatorKey.METADATA, "metadata:", "conflict, c2pa, sidecar, hdr, motion, ultrahdr"),
            Triple(SearchOperatorKey.IS, "is:", "favorite, screenshot, edited, hdr, solo, group"),
            Triple(SearchOperatorKey.HAS, "has:", "text, face, location, ai, exif, flash"),
            Triple(SearchOperatorKey.TEXT, "text:", "Search text inside images (OCR)"),
            Triple(SearchOperatorKey.TITLE, "title:", "Search AI-generated titles"),
            Triple(SearchOperatorKey.DESC, "desc:", "Search AI-generated descriptions"),
            Triple(SearchOperatorKey.REGEX, "regex:", "Regex match on filename/path"),
            Triple(SearchOperatorKey.SIZE, "size:", "File size (e.g. size:>5mb, size:<500kb)"),
            Triple(SearchOperatorKey.DURATION, "duration:", "Video length (e.g. duration:>30s)"),
            Triple(SearchOperatorKey.SORT, "sort:", "newest, oldest, largest, longest, pixels"),
            Triple(SearchOperatorKey.LIMIT, "limit:", "Cap result count (e.g. limit:20)"),
            Triple(SearchOperatorKey.DAY, "day:", "Day of month or weekday (e.g. day:weekend)")
        )
        return hints.filter { (op, _, _) ->
            op.primaryName.startsWith(lower) || op.aliases.any { it.startsWith(lower) }
        }.take(4).map { (op, token, desc) ->
            val target = "${completion.prefixBeforeClause}$negPrefix$token"
            SearchSuggestion(
                id = "op_key_${op.primaryName}",
                type = SuggestionType.OPERATOR,
                title = "$negPrefix$token",
                subtitle = desc,
                targetQuery = target
            )
        }
    }

    private fun buildOperatorSuggestions(
        completion: OperatorCompletionContext,
        media: List<MediaItem>,
        customAlbums: List<CustomAlbum>,
        customTagsMap: Map<String, Set<String>>,
        customPeopleMap: Map<String, Set<String>>,
        personSummaries: List<PersonSummary>
    ): List<SearchSuggestion> {
        val op = completion.canonicalKey ?: return emptyList()
        val partial = completion.partialValue.orEmpty().trim()
        val partialLower = partial.lowercase(Locale.ROOT)
        val negPrefix = if (completion.negated) "-" else ""
        val keyPrefix = "$negPrefix${completion.rawKey}:"
        val nonTrash = media.filterNot { it.isTrashed }

        fun makeQuery(value: String): String {
            val formattedVal = if (value.contains(' ') || value.contains(',')) "\"$value\"" else value
            return "${completion.prefixBeforeClause}$keyPrefix$formattedVal"
        }

        val results = mutableListOf<SearchSuggestion>()

        fun addStaticOptions(prefixId: String, options: List<Pair<String, String>>) {
            options.filter { (v, _) -> partialLower.isEmpty() || v.startsWith(partialLower) }
                .take(6)
                .forEach { (v, desc) ->
                    results.add(
                        SearchSuggestion(
                            id = "${prefixId}_$v",
                            type = SuggestionType.OPERATOR,
                            title = "$keyPrefix$v",
                            subtitle = desc,
                            targetQuery = makeQuery(v)
                        )
                    )
                }
        }

        when (op) {
            SearchOperatorKey.YEAR -> {
                val cal = Calendar.getInstance()
                val yearCounts = mutableMapOf<Int, Int>()
                for (item in nonTrash) {
                    val ts = getItemTimestamp(item)
                    if (ts > 0L) {
                        cal.timeInMillis = ts
                        val y = cal.get(Calendar.YEAR)
                        yearCounts[y] = (yearCounts[y] ?: 0) + 1
                    }
                }
                yearCounts.entries
                    .sortedByDescending { it.key }
                    .filter { (y, _) -> partialLower.isEmpty() || y.toString().startsWith(partialLower) }
                    .take(6)
                    .forEach { (y, count) ->
                        results.add(
                            SearchSuggestion(
                                id = "op_year_$y",
                                type = SuggestionType.OPERATOR,
                                title = "$keyPrefix$y",
                                subtitle = "$count items in $y",
                                targetQuery = makeQuery(y.toString())
                            )
                        )
                    }
            }

            SearchOperatorKey.MONTH -> {
                val cal = Calendar.getInstance()
                val monthCounts = IntArray(13)
                for (item in nonTrash) {
                    val ts = getItemTimestamp(item)
                    if (ts > 0L) {
                        cal.timeInMillis = ts
                        val m = cal.get(Calendar.MONTH) + 1
                        if (m in 1..12) monthCounts[m]++
                    }
                }
                (1..12).filter { m ->
                    val shortName = SearchQueryParser.monthShortName(m).lowercase(Locale.ROOT)
                    val fullName = SearchQueryParser.monthFullName(m).lowercase(Locale.ROOT)
                    partialLower.isEmpty() ||
                        shortName.startsWith(partialLower) ||
                        fullName.startsWith(partialLower) ||
                        m.toString().startsWith(partialLower)
                }.sortedByDescending { monthCounts[it] > 0 }.take(6).forEach { m ->
                    val shortLower = SearchQueryParser.monthShortName(m).lowercase(Locale.ROOT)
                    val full = SearchQueryParser.monthFullName(m)
                    val count = monthCounts[m]
                    results.add(
                        SearchSuggestion(
                            id = "op_month_$m",
                            type = SuggestionType.OPERATOR,
                            title = "$keyPrefix$shortLower",
                            subtitle = if (count > 0) "$full · $count items" else full,
                            targetQuery = makeQuery(shortLower)
                        )
                    )
                }
            }

            SearchOperatorKey.TAG -> {
                val tagCounts = mutableMapOf<String, Int>()
                for (item in nonTrash) {
                    customTagsMap[item.uri]?.forEach { t ->
                        if (t.isNotBlank()) tagCounts[t] = (tagCounts[t] ?: 0) + 1
                    }
                }
                tagCounts.entries
                    .filter { (t, _) -> partialLower.isEmpty() || FuzzySearchMatcher.matches(t, partial) }
                    .sortedByDescending { it.value }
                    .take(6)
                    .forEach { (tag, count) ->
                        results.add(
                            SearchSuggestion(
                                id = "op_tag_$tag",
                                type = SuggestionType.OPERATOR,
                                title = "$keyPrefix$tag",
                                subtitle = "$count items · Tag",
                                targetQuery = makeQuery(tag)
                            )
                        )
                    }
            }

            SearchOperatorKey.FOLDER -> {
                val folderCounts = nonTrash
                    .groupBy { it.relativePath.trim().trim('/') }
                    .filter { it.key.isNotBlank() }
                folderCounts.entries
                    .filter { (path, _) ->
                        val leaf = path.substringAfterLast('/')
                        partialLower.isEmpty() ||
                            path.contains(partial, ignoreCase = true) ||
                            FuzzySearchMatcher.matches(leaf, partial)
                    }
                    .sortedByDescending { it.value.size }
                    .take(6)
                    .forEach { (path, items) ->
                        val leaf = path.substringAfterLast('/')
                        results.add(
                            SearchSuggestion(
                                id = "op_folder_$path",
                                type = SuggestionType.OPERATOR,
                                title = "$keyPrefix$leaf",
                                subtitle = "${items.size} items · $path",
                                targetQuery = makeQuery(leaf)
                            )
                        )
                    }
            }

            SearchOperatorKey.ALBUM -> {
                customAlbums
                    .filter { it.mediaUris.isNotEmpty() }
                    .filter { partialLower.isEmpty() || FuzzySearchMatcher.matches(it.name, partial) }
                    .take(6)
                    .forEach { album ->
                        results.add(
                            SearchSuggestion(
                                id = "op_album_${album.id}",
                                type = SuggestionType.OPERATOR,
                                title = "$keyPrefix${album.name}",
                                subtitle = "${album.mediaUris.size} items · Album",
                                targetQuery = makeQuery(album.name)
                            )
                        )
                    }
            }

            SearchOperatorKey.PERSON -> {
                val names = LinkedHashSet<String>()
                personSummaries.filter { it.isNamed && it.displayName.isNotBlank() }.forEach { names.add(it.displayName) }
                customPeopleMap.values.forEach { set -> set.filter { it.isNotBlank() }.forEach { names.add(it) } }
                names
                    .filter { partialLower.isEmpty() || FuzzySearchMatcher.matches(it, partial) }
                    .take(6)
                    .forEach { name ->
                        results.add(
                            SearchSuggestion(
                                id = "op_person_$name",
                                type = SuggestionType.OPERATOR,
                                title = "$keyPrefix$name",
                                subtitle = "Person",
                                targetQuery = makeQuery(name)
                            )
                        )
                    }
            }

            SearchOperatorKey.PLACE -> {
                PlaceLocationResolver.hydrateFromDisk(context)
                val knownPlaces = PlaceLocationResolver.getAllKnownPlaceNames(context)
                knownPlaces
                    .filter { partialLower.isEmpty() || FuzzySearchMatcher.matches(it, partial) }
                    .take(6)
                    .forEach { placeName ->
                        results.add(
                            SearchSuggestion(
                                id = "op_place_$placeName",
                                type = SuggestionType.OPERATOR,
                                title = "$keyPrefix$placeName",
                                subtitle = "Place",
                                targetQuery = makeQuery(placeName)
                            )
                        )
                    }
            }

            SearchOperatorKey.EXT -> {
                val extCounts = mutableMapOf<String, Int>()
                for (item in nonTrash) {
                    val ext = SearchQueryParser.extractExtension(item)
                    if (ext.isNotBlank()) extCounts[ext] = (extCounts[ext] ?: 0) + 1
                }
                extCounts.entries
                    .filter { (ext, _) -> partialLower.isEmpty() || ext.startsWith(partialLower) }
                    .sortedByDescending { it.value }
                    .take(6)
                    .forEach { (ext, count) ->
                        results.add(
                            SearchSuggestion(
                                id = "op_ext_$ext",
                                type = SuggestionType.OPERATOR,
                                title = "$keyPrefix$ext",
                                subtitle = "$count items",
                                targetQuery = makeQuery(ext)
                            )
                        )
                    }
            }

            SearchOperatorKey.CAMERA, SearchOperatorKey.MAKE, SearchOperatorKey.MODEL,
            SearchOperatorKey.LENS, SearchOperatorKey.SOFTWARE -> {
                val cached = runCatching { exifCache.loadAll() }.getOrDefault(emptyMap())
                val counts = mutableMapOf<String, Int>()
                for (entry in cached.values) {
                    val value = when (op) {
                        SearchOperatorKey.CAMERA -> entry.cameraDisplayName
                        SearchOperatorKey.MAKE -> entry.make
                        SearchOperatorKey.MODEL -> entry.model
                        SearchOperatorKey.LENS -> entry.lens
                        SearchOperatorKey.SOFTWARE -> entry.software
                        else -> ""
                    }
                    if (value.isNotBlank()) counts[value] = (counts[value] ?: 0) + 1
                }
                counts.entries
                    .filter { (v, _) -> partialLower.isEmpty() || v.contains(partial, ignoreCase = true) || FuzzySearchMatcher.matches(v, partial) }
                    .sortedByDescending { it.value }
                    .take(6)
                    .forEach { (v, count) ->
                        results.add(
                            SearchSuggestion(
                                id = "op_${op.primaryName}_$v",
                                type = SuggestionType.OPERATOR,
                                title = "$keyPrefix$v",
                                subtitle = "$count cached photos",
                                targetQuery = makeQuery(v)
                            )
                        )
                    }
            }

            SearchOperatorKey.COLOR -> {
                MediaColorPaletteStore.NAMED_COLORS
                    .filter {
                        partialLower.isEmpty() ||
                            it.key.startsWith(partialLower) ||
                            it.label.lowercase(Locale.ROOT).startsWith(partialLower)
                    }
                    .take(6)
                    .forEach { color ->
                        results.add(
                            SearchSuggestion(
                                id = "op_color_${color.key}",
                                type = SuggestionType.OPERATOR,
                                title = "$keyPrefix${color.key}",
                                subtitle = "${color.label} dominant color",
                                targetQuery = makeQuery(color.key)
                            )
                        )
                    }
            }

            SearchOperatorKey.TYPE -> addStaticOptions(
                "op_type",
                listOf(
                    "photo" to "Photos only",
                    "video" to "Videos only",
                    "gif" to "Animated GIFs",
                    "screenshot" to "Screenshots",
                    "portrait" to "Vertical / portrait items",
                    "landscape" to "Horizontal / landscape items"
                )
            )

            SearchOperatorKey.IS -> addStaticOptions(
                "op_is",
                listOf(
                    "favorite" to "Starred / favorite items",
                    "screenshot" to "Screenshots",
                    "edited" to "Edited photos (Lightroom, Snapseed, etc.)",
                    "solo" to "Single-person photos",
                    "group" to "Group photos (3+ faces)",
                    "hdr" to "HDR photos"
                )
            )

            SearchOperatorKey.HAS -> addStaticOptions(
                "op_has",
                listOf(
                    "text" to "Images with extracted OCR text",
                    "face" to "Photos containing detected faces",
                    "location" to "Items with GPS coordinates",
                    "ai" to "AI Vision analyzed items",
                    "exif" to "Photos with camera EXIF data",
                    "flash" to "Photos taken with flash"
                )
            )

            SearchOperatorKey.DATE, SearchOperatorKey.ADDED, SearchOperatorKey.MODIFIED -> addStaticOptions(
                "op_${op.primaryName}",
                listOf(
                    "today" to "Today",
                    "yesterday" to "Yesterday",
                    "thisweek" to "This week",
                    "thismonth" to "This month",
                    "last30d" to "Last 30 days",
                    "thisyear" to "This year"
                )
            )

            SearchOperatorKey.TIME -> addStaticOptions(
                "op_time",
                listOf(
                    "morning" to "5:00 AM – 11:59 AM",
                    "afternoon" to "12:00 PM – 5:59 PM",
                    "golden" to "Golden hour (sunrise & sunset)",
                    "evening" to "5:00 PM – 9:59 PM",
                    "night" to "9:00 PM – 4:59 AM",
                    "noon" to "11:00 AM – 2:59 PM"
                )
            )

            SearchOperatorKey.SEASON -> addStaticOptions(
                "op_season",
                listOf(
                    "spring" to "March – May",
                    "summer" to "June – August",
                    "monsoon" to "June – September",
                    "autumn" to "September – November",
                    "winter" to "December – February"
                )
            )

            SearchOperatorKey.QUARTER -> addStaticOptions(
                "op_quarter",
                listOf(
                    "q1" to "Jan – Mar",
                    "q2" to "Apr – Jun",
                    "q3" to "Jul – Sep",
                    "q4" to "Oct – Dec"
                )
            )

            SearchOperatorKey.RATIO -> addStaticOptions(
                "op_ratio",
                listOf(
                    "16:9" to "Widescreen (16:9)",
                    "9:16" to "Vertical story / reel (9:16)",
                    "4:3" to "Classic camera (4:3)",
                    "3:4" to "Vertical camera (3:4)",
                    "1:1" to "Square (1:1)",
                    "cinema" to "Ultrawide / cinematic (2:1+)"
                )
            )

            SearchOperatorKey.SOURCE -> addStaticOptions(
                "op_source",
                listOf(
                    "camera" to "Camera photos & videos",
                    "whatsapp" to "WhatsApp media",
                    "screenshots" to "Screenshots",
                    "downloads" to "Downloaded files",
                    "instagram" to "Instagram media",
                    "telegram" to "Telegram media"
                )
            )

            SearchOperatorKey.FACES -> addStaticOptions(
                "op_faces",
                listOf(
                    "solo" to "Exactly 1 face",
                    "couple" to "Exactly 2 faces",
                    "group" to "3 or more faces",
                    "crowd" to "5 or more faces",
                    "0" to "No faces detected",
                    ">=2" to "2 or more faces"
                )
            )

            SearchOperatorKey.ISO -> addStaticOptions(
                "op_iso",
                listOf(
                    "low" to "Low ISO (<= 200)",
                    "high" to "High ISO (>= 1600)",
                    ">800" to "ISO above 800",
                    "<=200" to "ISO 200 or lower"
                )
            )

            SearchOperatorKey.APERTURE -> addStaticOptions(
                "op_aperture",
                listOf(
                    "wide" to "Wide aperture (f/2.2 or wider)",
                    "<=2.0" to "f/2.0 or wider",
                    "<=2.8" to "f/2.8 or wider",
                    ">=8" to "f/8 or narrower"
                )
            )

            SearchOperatorKey.SHUTTER -> addStaticOptions(
                "op_shutter",
                listOf(
                    "fast" to "Fast shutter (<= 1/500s)",
                    "long" to "Long exposure (>= 0.5s)",
                    "<1/500" to "Faster than 1/500s",
                    ">1s" to "Longer than 1 second"
                )
            )

            SearchOperatorKey.FOCAL -> addStaticOptions(
                "op_focal",
                listOf(
                    "wide" to "Wide angle (<= 28mm)",
                    "normal" to "Standard (35–60mm)",
                    "tele" to "Telephoto (>= 70mm)",
                    ">=50mm" to "50mm or longer"
                )
            )

            SearchOperatorKey.FLASH -> addStaticOptions(
                "op_flash",
                listOf(
                    "on" to "Flash fired",
                    "off" to "No flash"
                )
            )

            SearchOperatorKey.SIZE -> addStaticOptions(
                "op_size",
                listOf(
                    ">5mb" to "Larger than 5 MB",
                    ">10mb" to "Larger than 10 MB",
                    "<500kb" to "Smaller than 500 KB",
                    "large" to "Large files (5 MB+)"
                )
            )

            SearchOperatorKey.DURATION -> addStaticOptions(
                "op_dur",
                listOf(
                    "short" to "Short clips (<= 15s)",
                    ">30s" to "Longer than 30 seconds",
                    ">1m" to "Longer than 1 minute",
                    "<10s" to "Under 10 seconds"
                )
            )

            SearchOperatorKey.AGE -> addStaticOptions(
                "op_age",
                listOf(
                    "<7d" to "Under 7 days old",
                    "<30d" to "Under 30 days old",
                    ">1y" to "Over 1 year old",
                    ">2y" to "Over 2 years old"
                )
            )

            SearchOperatorKey.SORT -> addStaticOptions(
                "op_sort",
                listOf(
                    "largest" to "Largest file size first",
                    "smallest" to "Smallest file size first",
                    "longest" to "Longest videos first",
                    "oldest" to "Oldest items first",
                    "newest" to "Newest items first",
                    "pixels" to "Highest resolution first"
                )
            )

            SearchOperatorKey.LIMIT -> addStaticOptions(
                "op_limit",
                listOf(
                    "10" to "Top 10 results",
                    "20" to "Top 20 results",
                    "50" to "Top 50 results",
                    "100" to "Top 100 results"
                )
            )

            SearchOperatorKey.ORIENTATION -> addStaticOptions(
                "op_orient",
                listOf(
                    "portrait" to "Vertical / portrait",
                    "landscape" to "Horizontal / landscape",
                    "square" to "Square",
                    "panorama" to "Wide panorama"
                )
            )

            SearchOperatorKey.RESOLUTION -> addStaticOptions(
                "op_res",
                listOf(
                    "4k" to "3840x2160 or higher",
                    "1080p" to "Full HD (1920x1080+)",
                    "720p" to "HD (1280x720+)",
                    "sd" to "Standard definition"
                )
            )

            else -> Unit
        }

        return results
    }

    /**
     * Applies quick-filter-row attribute filters (media type, favourites, date range,
     * GPS, OCR text, faces/people, and AI analysis) to any media collection such as
     * folder or album screens using the same indexed stores as global search.
     */
    suspend fun filterMediaByAttributes(
        media: List<MediaItem>,
        filter: SearchFilterState,
        favourites: Set<String> = emptySet(),
        customPeopleMap: Map<String, Set<String>> = emptyMap(),
        faceEngineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ): List<MediaItem> = withContext(Dispatchers.Default) {
        if (media.isEmpty() || filter.isDefault) return@withContext media

        var candidateList = when (filter.mediaType) {
            MediaTypeFilter.ALL -> media
            MediaTypeFilter.PHOTOS -> media.filterNot { it.isVideo || isGif(it) }
            MediaTypeFilter.VIDEOS -> media.filter { it.isVideo }
            MediaTypeFilter.GIFS -> media.filter { isGif(it) }
        }

        if (filter.favoritesOnly) {
            candidateList = candidateList.filter { it.uri in favourites }
        }

        val now = System.currentTimeMillis()
        candidateList = when (val time = filter.timeRange) {
            is TimeRangeFilter.AllTime -> candidateList
            is TimeRangeFilter.Last30Days -> {
                val thirtyDaysAgo = now - 30L * 24 * 60 * 60 * 1000L
                candidateList.filter { getItemTimestamp(it) >= thirtyDaysAgo }
            }
            is TimeRangeFilter.Last90Days -> {
                val ninetyDaysAgo = now - 90L * 24 * 60 * 60 * 1000L
                candidateList.filter { getItemTimestamp(it) >= ninetyDaysAgo }
            }
            is TimeRangeFilter.Custom -> {
                candidateList.filter {
                    val t = getItemTimestamp(it)
                    t in time.startMillis..time.endMillis
                }
            }
        }

        if (candidateList.isEmpty()) return@withContext emptyList()

        if (
            filter.gpsFilter != GpsFilter.ALL &&
            PhotoMapLocationCache.hasMediaLocationPermission(context)
        ) {
            val (cachedLocations, unifiedGpsUris) = withContext(Dispatchers.IO) {
                locationCache.prepareForMediaLocationPermission(context)
                locationCache.scanMediaBatch(context, candidateList)
                val locs = locationCache.loadAll()
                val unified = runCatchingNonCancellation {
                    com.amresalehin.emregallery.studio.metadata.UnifiedMetadataStore.getInstance(context).mediaUrisWithGps()
                }.getOrDefault(emptySet())
                locs to unified
            }
            candidateList = candidateList.filter { item ->
                val hasLocation = cachedLocations[item.uri]?.point != null || item.uri in unifiedGpsUris
                when (filter.gpsFilter) {
                    GpsFilter.ALL -> true
                    GpsFilter.HAS_GPS -> hasLocation
                    GpsFilter.NO_GPS -> !hasLocation
                }
            }
        }

        if (candidateList.isEmpty()) return@withContext emptyList()

        candidateList = when (filter.ocrTextFilter) {
            OcrTextFilter.ALL -> candidateList
            OcrTextFilter.HAS_TEXT -> {
                val urisWithText = withContext(Dispatchers.IO) {
                    runCatchingNonCancellation {
                        com.amresalehin.emregallery.intelligence.ocr.OcrResultStore.get(context).mediaUrisWithText()
                    }.getOrDefault(emptySet())
                }
                candidateList.filter { item -> item.uri in urisWithText }
            }
            OcrTextFilter.NO_TEXT -> {
                val urisWithText = withContext(Dispatchers.IO) {
                    runCatchingNonCancellation {
                        com.amresalehin.emregallery.intelligence.ocr.OcrResultStore.get(context).mediaUrisWithText()
                    }.getOrDefault(emptySet())
                }
                candidateList.filter { item -> item.uri !in urisWithText }
            }
        }

        if (candidateList.isEmpty()) return@withContext emptyList()

        candidateList = when (filter.faceFilter) {
            FaceFilter.ALL -> candidateList
            FaceFilter.HAS_FACE -> {
                val mediaWithFaces = withContext(Dispatchers.IO) {
                    runCatchingNonCancellation {
                        faceStore.getMediaUrisWithFaces(faceEngineId)
                    }.getOrDefault(emptySet())
                }
                candidateList.filter { item ->
                    item.uri in mediaWithFaces || customPeopleMap[item.uri]?.isNotEmpty() == true
                }
            }
            FaceFilter.NO_FACE -> {
                val mediaWithFaces = withContext(Dispatchers.IO) {
                    runCatchingNonCancellation {
                        faceStore.getMediaUrisWithFaces(faceEngineId)
                    }.getOrDefault(emptySet())
                }
                candidateList.filter { item ->
                    item.uri !in mediaWithFaces && customPeopleMap[item.uri].isNullOrEmpty()
                }
            }
        }

        if (candidateList.isEmpty()) return@withContext emptyList()

        if (filter.aiFilter != AiFilter.ALL) {
            val aiAnalyses = withContext(Dispatchers.IO) {
                runCatching { aiStore.getAllCompleted() }.getOrDefault(emptyMap())
            }
            candidateList = when (filter.aiFilter) {
                AiFilter.ALL -> candidateList
                AiFilter.AI_ANALYZED -> candidateList.filter { it.uri in aiAnalyses }
                AiFilter.NOT_ANALYZED -> candidateList.filter { it.uri !in aiAnalyses }
            }
        }

        candidateList
    }

    private fun getItemTimestamp(item: MediaItem): Long {
        return if (item.dateTakenMillis > 0) item.dateTakenMillis else item.dateAddedSeconds * 1000L
    }

    private fun formatItemDate(item: MediaItem): String {
        val t = getItemTimestamp(item)
        if (t <= 0) return ""
        val fmt = SimpleDateFormat("MMM yyyy", Locale.getDefault())
        return fmt.format(Date(t))
    }

}

enum class ChipKind {
    ALBUM, PERSON, PLACE, TAG
}

data class DynamicEntityChip(
    val id: String,
    val label: String,
    val count: Int,
    val kind: ChipKind,
    val value: String
)

data class DiscoveryData(
    val categories: List<DiscoveryCategory>,
    val people: List<DiscoveryEntityItem>,
    val places: List<DiscoveryEntityItem>,
    val albums: List<DiscoveryEntityItem>,
    val folders: List<DiscoveryEntityItem>,
    val tags: List<DiscoveryEntityItem>
)

data class SearchResultData(
    val query: String,
    val items: List<MediaItem>,
    val dynamicChips: List<DynamicEntityChip>,
    val totalPhotosCount: Int,
    val totalVideosCount: Int,
    val parsedSummary: String? = null,
    val matchCategoriesByUri: Map<String, Set<SearchMatchCategory>> = emptyMap(),
    val ocrSnippetsByUri: Map<String, String> = emptyMap()
)
