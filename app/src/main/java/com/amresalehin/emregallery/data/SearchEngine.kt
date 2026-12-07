package com.amresalehin.emregallery.data

import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.compose.ui.graphics.vector.ImageVector
import com.amresalehin.emregallery.ai.AiMediaAnalysis
import com.amresalehin.emregallery.ai.AiMetadataStore
import com.amresalehin.emregallery.face.FaceClusterStore
import com.amresalehin.emregallery.face.FaceRecognitionSettings
import com.amresalehin.emregallery.face.PersonMediaIndex
import com.amresalehin.emregallery.face.PersonSummary
import com.amresalehin.emregallery.ocr.TesseractOcr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

enum class SuggestionType {
    RECENT,
    PERSON,
    PLACE,
    ALBUM,
    FILE,
    TAG,
    DOCUMENT,
    AI_MEDIA
}

data class SearchSuggestion(
    val id: String,
    val type: SuggestionType,
    val title: String,
    val subtitle: String? = null,
    val thumbnailUri: String? = null,
    val isPersonPortrait: Boolean = false,
    val personFaceIndex: Int? = null,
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

data class SearchFilterState(
    val mediaType: MediaTypeFilter = MediaTypeFilter.ALL,
    val timeRange: TimeRangeFilter = TimeRangeFilter.AllTime,
    val favoritesOnly: Boolean = false,
    val selectedAlbumId: String? = null,
    val selectedPersonId: String? = null,
    val selectedPlace: String? = null,
    val selectedTag: String? = null,
    val gpsFilter: GpsFilter = GpsFilter.ALL,
    val ocrTextFilter: OcrTextFilter = OcrTextFilter.ALL,
    val faceFilter: FaceFilter = FaceFilter.ALL,
    val aiFilter: AiFilter = AiFilter.ALL,
    val selectedAiCollection: String? = null
) {
    val isDefault: Boolean
        get() = mediaType == MediaTypeFilter.ALL &&
                timeRange is TimeRangeFilter.AllTime &&
                !favoritesOnly &&
                selectedAlbumId == null &&
                selectedPersonId == null &&
                selectedPlace == null &&
                selectedTag == null &&
                gpsFilter == GpsFilter.ALL &&
                ocrTextFilter == OcrTextFilter.ALL &&
                faceFilter == FaceFilter.ALL &&
                aiFilter == AiFilter.ALL &&
                selectedAiCollection == null

    val activeFilterCount: Int
        get() {
            var count = 0
            if (mediaType != MediaTypeFilter.ALL) count++
            if (timeRange !is TimeRangeFilter.AllTime) count++
            if (favoritesOnly) count++
            if (selectedAlbumId != null) count++
            if (selectedPersonId != null) count++
            if (selectedPlace != null) count++
            if (selectedTag != null) count++
            if (gpsFilter != GpsFilter.ALL) count++
            if (ocrTextFilter != OcrTextFilter.ALL) count++
            if (faceFilter != FaceFilter.ALL) count++
            if (aiFilter != AiFilter.ALL) count++
            if (selectedAiCollection != null) count++
            return count
        }
}

/**
 * Cache and helper for geocoded place names associated with MediaItem URIs.
 */
object PlaceLocationResolver {
    private val uriToPlaceCache = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val placeToUrisCache =
        java.util.concurrent.ConcurrentHashMap<String, MutableSet<String>>()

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
        return withContext(Dispatchers.IO) {
            runCatching {
                if (Geocoder.isPresent()) {
                    val geocoder = Geocoder(context, Locale.getDefault())
                    val addresses = geocoder.getFromLocation(lat, lon, 1)
                    val addr = addresses?.firstOrNull()
                    if (addr != null) {
                        val placeName = addr.locality
                            ?: addr.subAdminArea
                            ?: addr.adminArea
                            ?: addr.featureName
                            ?: addr.countryName
                        if (!placeName.isNullOrBlank()) {
                            cachePlace(uri, placeName)
                            return@withContext placeName
                        }
                    }
                }
                null
            }.getOrNull()
        }
    }

    fun getCachedPlace(uri: String): String? = uriToPlaceCache[uri]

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

    private val faceStore = FaceClusterStore.getInstance(context.applicationContext)
    private val locationCache = PhotoMapLocationCache.getInstance(context.applicationContext)
    private val aiStore = AiMetadataStore.getInstance(context.applicationContext)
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
            DiscoveryEntityItem(
                id = album.id,
                title = album.name,
                subtitle = "${album.mediaUris.size} items",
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
            .take(8)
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
        val photos = nonTrashMedia.filterNot { it.isVideo }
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
        val photoMedia = nonTrashMedia.filterNot { it.isVideo }.distinctBy { it.uri }
        // Photo counts are optional display metadata only; they never determine
        // whether a face-card person is included in Search discovery.
        val personPhotoCounts = runCatching {
            faceStore.personMediaIndex(faceEngineId, photoMedia.map { it.uri })
        }.onFailure { error ->
            Log.w(SEARCH_ENGINE_TAG, "Unable to calculate optional People photo counts", error)
        }.getOrDefault(emptyMap())

        // Use the exact people source used by AlbumsScreen's face card. That card
        // displays FaceClusterStore.personSummaries() directly; Search must not add
        // a media-index eligibility requirement or a stricter minimum-face threshold.
        // In particular, a single-face cluster is still a valid card entry.
        val personSummaries = try {
            faceStore.personSummaries(includeHidden = false, engineId = faceEngineId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.e(SEARCH_ENGINE_TAG, "Unable to load People discovery for face engine $faceEngineId", error)
            emptyList()
        }

        val peopleItems = mutableListOf<DiscoveryEntityItem>()
        for (summary in personSummaries.take(8)) {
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

        // 2. Real Places from PhotoMapLocationCache & folder locations
        val cachedLocations = runCatching { locationCache.loadAll() }.getOrDefault(emptyMap())
        val locatedMedia = nonTrashMedia.filter { item -> cachedLocations[item.uri]?.point != null }
        val placeItems = mutableListOf<DiscoveryEntityItem>()

        // Check if any have reverse-geocoded places
        val placeGroups = mutableMapOf<String, MutableList<MediaItem>>()
        for (item in locatedMedia) {
            val point = cachedLocations[item.uri]?.point ?: continue
            val placeName = PlaceLocationResolver.resolvePlace(context, item.uri, point.latitude, point.longitude)
            if (!placeName.isNullOrBlank()) {
                placeGroups.getOrPut(placeName) { mutableListOf() }.add(item)
            }
        }

        for ((placeName, items) in placeGroups.entries.sortedByDescending { it.value.size }.take(6)) {
            placeItems.add(
                DiscoveryEntityItem(
                    id = "place_$placeName",
                    title = placeName,
                    subtitle = "${items.size} photos",
                    thumbnailUri = items.firstOrNull()?.uri,
                    queryAction = placeName,
                    filterAction = SearchFilterState(selectedPlace = placeName)
                )
            )
        }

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
            .take(8)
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
        val photos = nonTrashMedia.filterNot { it.isVideo }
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

        // Documents: single bulk SQLite URI lookup instead of per-file disk/hash checks
        val cachedOcrUris = runCatching {
            com.amresalehin.emregallery.ocr.OcrResultStore.get(context).cachedMediaUris()
        }.getOrDefault(emptySet())
        val documentItems = if (cachedOcrUris.isEmpty()) {
            emptyList()
        } else {
            nonTrashMedia.filter { it.uri in cachedOcrUris }
        }
        if (documentItems.isNotEmpty()) {
            categories.add(
                DiscoveryCategory(
                    id = "cat_docs",
                    title = "Documents",
                    itemCount = documentItems.size,
                    sampleUris = documentItems.take(3).map { it.uri },
                    queryAction = "document"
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
        val mediaLookup = mediaByUri ?: media.associateBy { it.uri }

        // These independent local indexes are queried concurrently. Results are then
        // assembled on this I/O dispatcher without scanning the media list.
        val liveIndexHits = coroutineScope {
            val people = async { runCatching {
                faceStore.personSummaries(
                    includeHidden = false,
                    engineId = faceEngineId
                )
            }.getOrDefault(emptyList()) }
            val ocr = async { runCatching {
                TesseractOcr.searchCachedResults(context, q, limit = 2)
            }.getOrDefault(emptySet()) }
            val ai = async { runCatching {
                aiStore.searchCompleted(q, limit = 8)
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

        // 2. Matching People. Apply the same visible-photo scope and group threshold
        // as discovery and PeopleScreen; face detections are not photo counts.
        val personSummaries = liveIndexHits.people
        val visiblePhotoUris = media.asSequence()
            .filterNot { it.isVideo }
            .map { it.uri }
            .distinct()
            .toList()
        val availablePhotoUris = visiblePhotoUris.toHashSet()
        val personMediaIndex = runCatching {
            faceStore.personMediaIndex(faceEngineId, visiblePhotoUris)
        }.getOrDefault(emptyMap())
        val minimumGroupFaces = FaceRecognitionSettings.minGroupFaces(context, faceEngineId)
        val matchingPeople = personSummaries.mapNotNull { person ->
            if (person.displayName.isBlank()) return@mapNotNull null
            val nameScore = FuzzySearchMatcher.score(person.displayName, q)
            if (nameScore <= 0) return@mapNotNull null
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
                    targetQuery = person.displayName,
                    targetFilter = SearchFilterState(selectedPersonId = person.id)
                )
            )
        }

        // Custom people suggestions use matching URIs from FTS when the enrichment
        // index is ready. Before its first sync, retain the in-memory compatibility path.
        if (matchingPeople.size < 2) {
            val peopleUris = customPeopleMap.keys.filter { mediaLookup[it]?.isVideo == false }
            val peopleNames = customPeopleMap.values.asSequence().flatten()
            val remainingSlots = (2 - suggestions.count { it.type == SuggestionType.PERSON }).coerceAtLeast(0)
            peopleNames.distinct()
                .mapNotNull { name ->
                    val s = FuzzySearchMatcher.score(name, q)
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

        // 3. Matching Places from the existing place-name cache, not by scanning all media.
        val matchingPlaces = PlaceLocationResolver.searchCachedPlaces(q)
        var placeSuggestionCount = 0
        for ((placeName, uris) in matchingPlaces.entries) {
            if (placeSuggestionCount >= 2) break
            val items = uris.mapNotNull(mediaLookup::get)
            if (items.isEmpty()) continue
            suggestions.add(
                SearchSuggestion(
                    id = "place_$placeName",
                    type = SuggestionType.PLACE,
                    title = placeName,
                    subtitle = "${items.size} photos · Location",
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
                val s = FuzzySearchMatcher.score(album.name, q)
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

        // 5. Matching files are resolved from the current MediaStore-backed snapshot (exact + fuzzy).
        val matchingFiles = media.asSequence()
            .mapNotNull { item ->
                val s = FuzzySearchMatcher.bestScore(q, item.name, item.relativePath)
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
                val s = FuzzySearchMatcher.score(tag, q)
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
            val snippet = (ocrText.lineSequence().firstOrNull { it.contains(q, ignoreCase = true) }
                ?: ocrText.lineSequence().firstOrNull { FuzzySearchMatcher.matches(it, q) })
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
        faceEngineId: String = FaceRecognitionSettings.getActiveEngine(context)
    ): SearchResultData = withContext(Dispatchers.Default) {
        val q = query.trim()
        val mediaLookup = mediaByUri ?: media.associateBy { it.uri }

        // MediaStore supplies core metadata; Kotlin evaluates filename, folder, and
        // user-defined labels against the loaded snapshot. AI and OCR retain their own
        // enrichment stores because they contain derived text, not media rows.
        data class QueryIndexHits(val ai: Map<String, AiMediaAnalysis>, val ocr: Set<String>)
        val indexHits = if (q.isBlank()) {
            QueryIndexHits(ai = emptyMap(), ocr = emptySet())
        } else {
            coroutineScope {
                val ai = async(Dispatchers.IO) {
                    try { aiStore.searchCompleted(q) }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { emptyMap() }
                }
                val ocr = async(Dispatchers.IO) {
                    try { TesseractOcr.searchCachedResults(context, q) }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { emptySet() }
                }
                QueryIndexHits(ai = ai.await(), ocr = ocr.await())
            }
        }
        val aiQueryMatches = indexHits.ai
        val ocrMatchUris = indexHits.ocr
        val coreMatchScores = if (q.isBlank()) emptyMap() else {
            media.asSequence().mapNotNull { item ->
                val score = computeCoreMatchScore(item, q)
                if (score > 0) item.uri to score else null
            }.toMap()
        }
        val customMetadataMatchUris = if (q.isBlank()) emptySet() else {
            (customTagsMap.entries.asSequence() + customPeopleMap.entries.asSequence())
                .filter { (_, values) -> values.any { FuzzySearchMatcher.matches(it, q) } }
                .map { it.key }
                .toSet()
        }
        val nonTrashSource = if (q.isBlank()) {
            media
        } else {
            val matchingUris = LinkedHashSet<String>()
            matchingUris.addAll(coreMatchScores.keys)
            matchingUris.addAll(aiQueryMatches.keys)
            matchingUris.addAll(ocrMatchUris)
            matchingUris.addAll(customMetadataMatchUris)
            customAlbums.asSequence()
                .filter { FuzzySearchMatcher.matches(it.name, q) }
                .forEach { matchingUris.addAll(it.mediaUris) }
            PlaceLocationResolver.searchCachedPlaces(q).values.forEach { matchingUris.addAll(it) }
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
                if (album != null) {
                    candidateList = candidateList.filter { it.uri in album.mediaUris }
                }
            }
        }

        // Filter by Person
        if (filter.selectedPersonId != null) {
            if (filter.selectedPersonId.startsWith("name:")) {
                val personName = filter.selectedPersonId.removePrefix("name:")
                candidateList = candidateList.filter { customPeopleMap[it.uri]?.contains(personName) == true }
            } else {
                val visiblePhotoUris = candidateList.asSequence()
                    .filterNot { it.isVideo }
                    .map { it.uri }
                    .distinct()
                    .toList()
                val personUris = runCatching {
                    faceStore.personMediaIndex(faceEngineId, visiblePhotoUris)[filter.selectedPersonId]
                        ?.mediaUris
                        .orEmpty()
                }.getOrDefault(emptySet())
                candidateList = candidateList.filter { !it.isVideo && it.uri in personUris }
            }
        }

        // Filter by Place
        if (filter.selectedPlace != null) {
            candidateList = candidateList.filter { item ->
                PlaceLocationResolver.getCachedPlace(item.uri)?.equals(filter.selectedPlace, ignoreCase = true) == true
            }
        }

        // Filter by Tag
        if (filter.selectedTag != null) {
            candidateList = candidateList.filter { customTagsMap[it.uri]?.contains(filter.selectedTag) == true }
        }

        // Filter by location. Resolve uncached candidates through the same batched
        // metadata scanner used by the map, then classify images and videos from one
        // consistent cache snapshot. Without ACCESS_MEDIA_LOCATION, leave candidates
        // untouched instead of treating redacted metadata as "no location".
        if (
            filter.gpsFilter != GpsFilter.ALL &&
            PhotoMapLocationCache.hasMediaLocationPermission(context)
        ) {
            val cachedLocations = withContext(Dispatchers.IO) {
                locationCache.prepareForMediaLocationPermission(context)
                locationCache.scanMediaBatch(context, candidateList)
                locationCache.loadAll()
            }
            candidateList = candidateList.filter { item ->
                val hasLocation = cachedLocations[item.uri]?.point != null
                when (filter.gpsFilter) {
                    GpsFilter.ALL -> true
                    GpsFilter.HAS_GPS -> hasLocation
                    GpsFilter.NO_GPS -> !hasLocation
                }
            }
        }

        // Filter by OCR Text
        candidateList = when (filter.ocrTextFilter) {
            OcrTextFilter.ALL -> candidateList
            OcrTextFilter.HAS_TEXT -> candidateList.filter { item ->
                if (item.isVideo) false else {
                    val ocrText = TesseractOcr.readCachedResult(context, Uri.parse(item.uri))
                    !ocrText.isNullOrBlank()
                }
            }
            OcrTextFilter.NO_TEXT -> candidateList.filter { item ->
                if (item.isVideo) false else {
                    val ocrText = TesseractOcr.readCachedResult(context, Uri.parse(item.uri))
                    ocrText.isNullOrBlank()
                }
            }
        }

        // Filter by Face
        candidateList = when (filter.faceFilter) {
            FaceFilter.ALL -> candidateList
            FaceFilter.HAS_FACE -> {
                val mediaWithFaces = runCatching {
                    faceStore.getMediaUrisWithFaces(faceEngineId)
                }.getOrDefault(emptySet())
                candidateList.filter { item ->
                    item.uri in mediaWithFaces || customPeopleMap[item.uri]?.isNotEmpty() == true
                }
            }
            FaceFilter.NO_FACE -> {
                val mediaWithFaces = runCatching {
                    faceStore.getMediaUrisWithFaces(faceEngineId)
                }.getOrDefault(emptySet())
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
            runCatching { aiStore.getAllCompleted() }.getOrDefault(emptyMap())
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

        val matchedList = if (q.isBlank()) {
            candidateList
        } else {
            val scoredItems = candidateList.mapNotNull { item ->
                val coreScore = coreMatchScores[item.uri] ?: 0
                val enrichmentScore = computeMatchScore(
                    item = item,
                    query = q,
                    customAlbums = customAlbums,
                    customTagsMap = customTagsMap,
                    customPeopleMap = customPeopleMap,
                    aiAnalysis = aiQueryMatches[item.uri],
                    ocrMatched = item.uri in ocrMatchUris
                )
                val score = coreScore + enrichmentScore
                if (score > 0) item to score else null
            }
            scoredItems.sortedByDescending { it.second }.map { it.first }
        }

        // Apply the same sort key and direction used by Home's View options sheet.
        // Legacy enum-based callers remain supported for existing tests and integrations.
        val sortedList = if (sortMode != null) {
            when (sortMode) {
                SearchSortMode.RELEVANCE -> matchedList
                SearchSortMode.NEWEST_FIRST -> matchedList.sortedByDescending { getItemTimestamp(it) }
                SearchSortMode.OLDEST_FIRST -> matchedList.sortedBy { getItemTimestamp(it) }
                SearchSortMode.NAME -> matchedList.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
            }
        } else {
            when (sortOrder) {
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
                else ->
                    matchedList.sortedWith(compareByDescending<MediaItem> { if (it.dateTakenMillis > 0) it.dateTakenMillis else it.dateAddedSeconds * 1000L }.thenBy { it.id })
            }
        }

        // Extract dynamic entity chips strictly present in the CURRENT result set!
        val dynamicChips = extractDynamicChips(sortedList, customAlbums, customTagsMap, customPeopleMap)

        SearchResultData(
            query = q,
            items = sortedList,
            dynamicChips = dynamicChips,
            totalPhotosCount = sortedList.count { !it.isVideo },
            totalVideosCount = sortedList.count { it.isVideo }
        )
    }

    /**
     * Compatibility fallback for an empty/unavailable media index (for example, before
     * the first MediaStore batch has reached SQLite). Normal searches use SQL scores.
     */
    private fun computeCoreMatchScore(item: MediaItem, query: String): Int {
        val q = query.lowercase(Locale.ROOT)
        val name = item.name.lowercase(Locale.ROOT)
        val path = item.relativePath.lowercase(Locale.ROOT)
        var score = 0
        if (name.startsWith(q)) {
            score += 100
        } else if (name.contains(q)) {
            score += 60
        } else {
            val fuzzyName = FuzzySearchMatcher.score(name, q)
            if (fuzzyName > 0) score += (fuzzyName * 45) / 100
        }
        if (path.contains(q)) {
            score += 30
        } else {
            val fuzzyPath = FuzzySearchMatcher.score(path, q)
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
        ocrMatched: Boolean = false
    ): Int {
        val q = query.lowercase(Locale.ROOT)
        var score = 0

        // Custom tags
        val tags = customTagsMap[item.uri] ?: emptySet()
        if (tags.any { it.equals(q, ignoreCase = true) }) score += 80
        else if (tags.any { it.contains(q, ignoreCase = true) }) score += 40
        else if (tags.any { FuzzySearchMatcher.matches(it, q) }) score += 28

        // Custom people
        val people = customPeopleMap[item.uri] ?: emptySet()
        if (people.any { it.equals(q, ignoreCase = true) }) score += 90
        else if (people.any { it.contains(q, ignoreCase = true) }) score += 45
        else if (people.any { FuzzySearchMatcher.matches(it, q) }) score += 32

        // Custom album
        val matchingAlbum = customAlbums.any { it.mediaUris.contains(item.uri) && it.name.contains(q, ignoreCase = true) }
        if (matchingAlbum) score += 50
        else if (customAlbums.any { it.mediaUris.contains(item.uri) && FuzzySearchMatcher.matches(it.name, q) }) score += 34

        // Cached Place
        val place = PlaceLocationResolver.getCachedPlace(item.uri)
        if (place != null) {
            if (place.contains(q, ignoreCase = true)) score += 70
            else if (FuzzySearchMatcher.matches(place, q)) score += 45
        }

        // OCR text is matched by the persistent OCR FTS index. Never open cache
        // files for every media row while computing a result set.
        if (ocrMatched) score += 40

        // AI-generated metadata (title, description, tags, and suggested collections)
        if (aiAnalysis != null && aiAnalysis.isCompleted) {
            var aiScore = 0
            if (aiAnalysis.title.contains(q, ignoreCase = true)) aiScore += 85
            else if (FuzzySearchMatcher.matches(aiAnalysis.title, q)) aiScore += 52
            if (aiAnalysis.suggestedCollections.any { it.contains(q, ignoreCase = true) }) aiScore += 70
            else if (aiAnalysis.suggestedCollections.any { FuzzySearchMatcher.matches(it, q) }) aiScore += 44
            if (aiAnalysis.tags.any { it.equals(q, ignoreCase = true) }) aiScore += 80
            else if (aiAnalysis.tags.any { it.contains(q, ignoreCase = true) }) aiScore += 60
            else if (aiAnalysis.tags.any { FuzzySearchMatcher.matches(it, q) }) aiScore += 40
            if (aiAnalysis.description.contains(q, ignoreCase = true)) aiScore += 50
            else if (FuzzySearchMatcher.matches(aiAnalysis.description, q)) aiScore += 32

            // Multi-word natural query token match across AI fields
            val tokens = q.split(Regex("\\s+")).filter { it.length >= 3 }
            if (tokens.size > 1) {
                val combinedAiText = buildString {
                    append(aiAnalysis.title).append(' ')
                    append(aiAnalysis.description).append(' ')
                    append(aiAnalysis.tags.joinToString(" ")).append(' ')
                    append(aiAnalysis.suggestedCollections.joinToString(" "))
                }.lowercase(Locale.ROOT)
                val matchedTokens = tokens.count { combinedAiText.contains(it) || FuzzySearchMatcher.matches(combinedAiText, it) }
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
        customPeopleMap: Map<String, Set<String>>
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

        // Real Places occurring in result set
        val placeCounts = mutableMapOf<String, Int>()
        for (item in results) {
            val place = PlaceLocationResolver.getCachedPlace(item.uri)
            if (!place.isNullOrBlank()) {
                placeCounts[place] = (placeCounts[place] ?: 0) + 1
            }
        }
        for ((placeName, count) in placeCounts) {
            if (count > 0) {
                chips.add(DynamicEntityChip("place_$placeName", placeName, count, ChipKind.PLACE, placeName))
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

        return chips.take(6)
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

    companion object {
        fun isGif(item: MediaItem): Boolean = MediaClassifier.isGif(item)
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
    val totalVideosCount: Int
)
