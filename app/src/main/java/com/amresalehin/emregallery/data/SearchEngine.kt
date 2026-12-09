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
import com.amresalehin.emregallery.ai.CustomAiClient
import com.amresalehin.emregallery.data.preferences.AiPreferencesManager
import com.amresalehin.emregallery.face.FaceClusterStore
import com.amresalehin.emregallery.face.FaceRecognitionSettings
import com.amresalehin.emregallery.face.PersonMediaIndex
import com.amresalehin.emregallery.face.PersonSummary
import com.amresalehin.emregallery.ocr.TesseractOcr
import com.amresalehin.emregallery.semantic.ClipOnnxEngine
import com.amresalehin.emregallery.semantic.MediaKnowledgeDocumentBuilder
import com.amresalehin.emregallery.semantic.MediaKnowledgeEmbedder
import com.amresalehin.emregallery.semantic.KnowledgeSearchHit
import com.amresalehin.emregallery.knowledge.AssociativeRecallEngine
import com.amresalehin.emregallery.knowledge.KnowledgeGraphStore
import com.amresalehin.emregallery.semantic.MediaKnowledgeStore
import com.amresalehin.emregallery.semantic.SemanticEmbeddingStore
import com.amresalehin.emregallery.semantic.SemanticIndexingSettings
import com.amresalehin.emregallery.semantic.SemanticModelManager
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

    fun getAllCachedPlaceNames(): Set<String> = placeToUrisCache.keys.toSet()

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
    private val exifCache = ExifMetadataCache.getInstance(context.applicationContext)
    private val semanticStore = SemanticEmbeddingStore.getInstance(context.applicationContext)
    private val knowledgeStore = MediaKnowledgeStore.getInstance(context.applicationContext)
    private val associativeRecall = AssociativeRecallEngine(KnowledgeGraphStore.getInstance(context.applicationContext))
    private val aiPrefs = AiPreferencesManager(context.applicationContext)
    private val aiClient = CustomAiClient()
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
        val parsed = SearchQueryParser.parse(q)
        val completion = SearchQueryParser.inspectCompletion(query)
        val effectiveQuery = if (parsed.hasStructuredOperators) parsed.freeTextQuery else q

        // When typing a structured operator value (e.g. `year:`, `month: m`, `year:2026, tag: bo`),
        // prioritize fast, real-library contextual operator suggestions without noisy raw-query FTS hits.
        if (completion != null && completion.hasColon) {
            val personSummaries = if (completion.canonicalKey == SearchOperatorKey.PERSON) {
                runCatching {
                    faceStore.personSummaries(includeHidden = false, engineId = faceEngineId)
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
            val people = async { runCatching {
                faceStore.personSummaries(
                    includeHidden = false,
                    engineId = faceEngineId
                )
            }.getOrDefault(emptyList()) }
            val ocr = async { runCatching {
                TesseractOcr.searchCachedResults(context, effectiveQuery, limit = 2)
            }.getOrDefault(emptySet()) }
            val ai = async { runCatching {
                aiStore.searchCompleted(effectiveQuery, limit = 8)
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
            val nameScore = FuzzySearchMatcher.score(person.displayName, effectiveQuery)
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
        ).map { it.first }.take(8)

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
        if (matchingPeople.size < 8) {
            val peopleUris = customPeopleMap.keys.filter { mediaLookup[it]?.isVideo == false }
            val peopleNames = customPeopleMap.values.asSequence().flatten()
            val remainingSlots = (8 - suggestions.count { it.type == SuggestionType.PERSON }).coerceAtLeast(0)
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

        // 3. Matching Places from the existing place-name cache, not by scanning all media.
        val matchingPlaces = PlaceLocationResolver.searchCachedPlaces(effectiveQuery)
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

        // 4b. Matching Device Folders
        val matchingFolders = media.asSequence()
            .filterNot { it.isTrashed }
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
            .take(8)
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
        val matchingFiles = media.asSequence()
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
        useAiQueryTranslation: Boolean = false
    ): SearchResultData = withContext(Dispatchers.Default) {
        val q = query.trim()
        val now = System.currentTimeMillis()
        val rawParsedQuery = SearchQueryParser.parse(q)

        // Layer 1 (On-device Natural Language Query Parser): extract structured intents,
        // dates, traits, negations, sorting, and known library entities from free text.
        val knownEntities = if (rawParsedQuery.freeTextQuery.isNotBlank()) {
            val knownPeople = buildSet {
                customPeopleMap.values.forEach { addAll(it) }
                withContext(Dispatchers.IO) {
                    runCatching {
                        faceStore.personSummaries(includeHidden = false, engineId = faceEngineId)
                            .filter { it.isNamed && it.displayName.isNotBlank() }
                            .forEach { add(it.displayName) }
                    }
                }
            }
            NaturalLanguageKnownEntities(
                peopleNames = knownPeople,
                placeNames = PlaceLocationResolver.getAllCachedPlaceNames(),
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
        val nlResult = if (rawParsedQuery.freeTextQuery.isNotBlank()) {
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
            val knowledge: Map<String, KnowledgeSearchHit>
        )
        val indexHits = if (freeText.isBlank() && semanticQuery.isBlank()) {
            QueryIndexHits(ai = emptyMap(), ocr = emptySet(), semantic = emptyMap(), knowledge = emptyMap())
        } else {
            coroutineScope {
                val ai = async(Dispatchers.IO) {
                    if (freeText.isBlank()) emptyMap()
                    else try { aiStore.searchCompleted(freeText) }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (e: Exception) { if (e is kotlinx.coroutines.CancellationException) throw e; runCatching { android.util.Log.w("SearchEngine", "Suppressed exception: ${e.message}", e) }; emptyMap() }
                }
                val ocr = async(Dispatchers.IO) {
                    if (freeText.isBlank()) emptySet()
                    else try { TesseractOcr.searchCachedResults(context, freeText) }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (e: Exception) { if (e is kotlinx.coroutines.CancellationException) throw e; runCatching { android.util.Log.w("SearchEngine", "Suppressed exception: ${e.message}", e) }; emptySet() }
                }
                val activeSemanticProfile = SemanticIndexingSettings.getSelectedProfile(context)
                val semantic = async(Dispatchers.IO) {
                    if (semanticQuery.isBlank() || !SemanticModelManager.isInstalled(context, activeSemanticProfile)) {
                        emptyMap()
                    } else {
                        try {
                            val textVec = ClipOnnxEngine.encodeText(context, semanticQuery, activeSemanticProfile)
                            if (textVec != null) {
                                semanticStore.searchSimilar(
                                    queryEmbedding = textVec,
                                    minSimilarity = activeSemanticProfile.visionMinSimilarity,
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
                    if (kbQuery.isBlank() || !SemanticModelManager.isKnowledgeModelInstalled(context, activeSemanticProfile)) {
                        emptyMap()
                    } else {
                        try {
                            val qVec = MediaKnowledgeEmbedder.embedQuery(context, kbQuery, activeSemanticProfile)
                            if (qVec != null) {
                                knowledgeStore.searchSimilar(
                                    queryEmbedding = qVec,
                                    minSimilarity = activeSemanticProfile.knowledgeMinSimilarity,
                                    modelId = activeSemanticProfile.knowledgeModelId
                                ).associateBy { it.mediaUri }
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
        val knowledgeHitsByUri = indexHits.knowledge
        val knowledgeScoresByUri = knowledgeHitsByUri.mapValues { it.value.similarity }
        val coreMatchScores = if (freeText.isBlank()) emptyMap() else {
            media.asSequence().mapNotNull { item ->
                val score = computeCoreMatchScore(item, freeText)
                if (score > 0) item.uri to score else null
            }.toMap()
        }
        val customMetadataMatchUris = if (freeText.isBlank()) emptySet() else {
            (customTagsMap.entries.asSequence() + customPeopleMap.entries.asSequence())
                .filter { (_, values) -> values.any { FuzzySearchMatcher.matches(it, freeText) } }
                .map { it.key }
                .toSet()
        }
        val nonTrashSource = if (freeText.isBlank()) {
            media
        } else {
            val matchingUris = LinkedHashSet<String>()
            matchingUris.addAll(coreMatchScores.keys)
            matchingUris.addAll(aiQueryMatches.keys)
            matchingUris.addAll(ocrMatchUris)
            matchingUris.addAll(customMetadataMatchUris)
            matchingUris.addAll(semanticScoresByUri.keys)
            matchingUris.addAll(knowledgeScoresByUri.keys)
            customAlbums.asSequence()
                .filter { FuzzySearchMatcher.matches(it.name, freeText) }
                .forEach { matchingUris.addAll(it.mediaUris) }
            PlaceLocationResolver.searchCachedPlaces(freeText).values.forEach { matchingUris.addAll(it) }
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

        // Apply structured power-search operators (e.g. `year:2026, month: mar`, `tag: book`, `-type:video`)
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
                faceEngineId = faceEngineId
            )
        }

        val activeSemanticProfile = SemanticIndexingSettings.getSelectedProfile(context)
        val matchedList = if (freeText.isBlank()) {
            candidateList
        } else {
            val scoredItems = candidateList.mapNotNull { item ->
                val coreScore = coreMatchScores[item.uri] ?: 0
                val enrichmentScore = computeMatchScore(
                    item = item,
                    query = freeText,
                    customAlbums = customAlbums,
                    customTagsMap = customTagsMap,
                    customPeopleMap = customPeopleMap,
                    aiAnalysis = aiQueryMatches[item.uri],
                    ocrMatched = item.uri in ocrMatchUris
                )
                val semanticSim = semanticScoresByUri[item.uri]
                val semanticScore = if (semanticSim != null) {
                    val base = (activeSemanticProfile.visionMinSimilarity - 0.03f).coerceAtLeast(0f)
                    ((semanticSim - base).coerceAtLeast(0.01f) * 360f).toInt().coerceAtLeast(15)
                } else 0
                val knowledgeSim = knowledgeScoresByUri[item.uri]
                val knowledgeScore = if (knowledgeSim != null) {
                    val base = (activeSemanticProfile.knowledgeMinSimilarity - 0.03f).coerceAtLeast(0f)
                    ((knowledgeSim - base).coerceAtLeast(0.01f) * 320f).toInt().coerceAtLeast(20)
                } else 0
                val score = coreScore + enrichmentScore + semanticScore + knowledgeScore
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

        // When visual semantic search produced matches and no explicit sort override was set,
        // preserve relevance ranking so the best visual matches surface at the top.
        val isDefaultSortOrder = sortOrder == "date_desc" || sortOrder == "date_taken_desc"
        val effectiveSortedList = if (
            inlineSort == null &&
            sortMode == null &&
            isDefaultSortOrder &&
            (semanticScoresByUri.isNotEmpty() || knowledgeScoresByUri.isNotEmpty()) &&
            freeText.isNotBlank()
        ) {
            matchedList
        } else {
            sortedList
        }

        val finalList = parsedQuery.limitOverride?.let { effectiveSortedList.take(it) } ?: effectiveSortedList

        // Layer 3 (NotebookLM-style Grounded Knowledge Q&A): runs ONLY when the user
        // explicitly toggles the AI sparkle button ON in the search bar.
        // Grounds the answer strictly in the top retrieved MediaKnowledgeDocuments from
        // the full-MediaStore vector/hybrid index.
        var groundedKnowledgeAnswer: String? = null
        var rankedFinalList = finalList
        if (
            useAiQueryTranslation &&
            q.isNotBlank() &&
            !rawParsedQuery.hasStructuredOperators
        ) {
            val aiConfig = runCatching { withContext(Dispatchers.IO) { aiPrefs.currentConfig() } }.getOrNull()
            if (aiConfig != null && aiConfig.enabled && aiConfig.isConfigured) {
                val topCandidates = rankedFinalList.take(24)
                if (topCandidates.isNotEmpty()) {
                    val storedDocs = withContext(Dispatchers.IO) {
                        runCatching { knowledgeStore.getDocumentTexts(topCandidates.map { it.uri }) }
                            .getOrDefault(emptyMap())
                    }
                    val retrievedDocs = topCandidates.map { item ->
                        val baseText = storedDocs[item.uri] ?: MediaKnowledgeDocumentBuilder.build(
                            item = item,
                            placeName = PlaceLocationResolver.getCachedPlace(item.uri),
                            peopleNames = customPeopleMap[item.uri].orEmpty(),
                            albumNames = customAlbums.filter { item.uri in it.mediaUris }.map { it.name },
                            customTags = customTagsMap[item.uri].orEmpty(),
                            isFavorite = item.uri in favourites,
                            aiAnalysis = aiQueryMatches[item.uri]
                        ).fullText
                        val matchedChunk = knowledgeHitsByUri[item.uri]?.matchedChunkText?.trim().orEmpty()
                        val enrichedText = if (matchedChunk.isNotBlank() && !baseText.take(1200).contains(matchedChunk)) {
                            val headerLine = baseText.lineSequence().firstOrNull().orEmpty()
                            val rest = baseText.removePrefix(headerLine).trim()
                            buildString {
                                if (headerLine.isNotBlank()) append(headerLine).append('\n')
                                append("Matched excerpt: ").append(matchedChunk)
                                if (rest.isNotBlank()) append('\n').append(rest)
                            }
                        } else {
                            baseText
                        }
                        item.uri to enrichedText
                    }
                    val graphContext = withContext(Dispatchers.IO) {
                        runCatching {
                            associativeRecall.buildGroundedGraphContext(
                                query = q,
                                candidateMediaUris = topCandidates.map { it.uri }
                            )
                        }.getOrDefault("")
                    }
                    val kbAnswer = runCatching {
                        aiClient.answerFromMediaKnowledge(
                            query = q,
                            retrievedDocuments = retrievedDocs,
                            config = aiConfig,
                            totalMatchingCount = rankedFinalList.size,
                            graphContext = graphContext
                        ).getOrNull()
                    }.getOrNull()
                    if (kbAnswer != null) {
                        if (kbAnswer.answer.isNotBlank()) {
                            groundedKnowledgeAnswer = kbAnswer.answer
                        }
                        if (kbAnswer.matchingUris.isNotEmpty()) {
                            val boosted = kbAnswer.matchingUris.mapNotNull(mediaLookup::get)
                            val boostedSet = kbAnswer.matchingUris.toHashSet()
                            rankedFinalList = boosted + rankedFinalList.filterNot { it.uri in boostedSet }
                        }
                    }
                }
            }
        }

        // Extract dynamic entity chips strictly present in the CURRENT result set!
        val dynamicChips = extractDynamicChips(rankedFinalList, customAlbums, customTagsMap, customPeopleMap)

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

        SearchResultData(
            query = q,
            items = rankedFinalList,
            dynamicChips = dynamicChips,
            totalPhotosCount = rankedFinalList.count { !it.isVideo },
            totalVideosCount = rankedFinalList.count { it.isVideo },
            parsedSummary = summaryText,
            aiKnowledgeAnswer = groundedKnowledgeAnswer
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

    private suspend fun applyStructuredQueryClauses(
        candidates: List<MediaItem>,
        parsed: ParsedSearchQuery,
        nowMillis: Long,
        customAlbums: List<CustomAlbum>,
        customTagsMap: Map<String, Set<String>>,
        customPeopleMap: Map<String, Set<String>>,
        favourites: Set<String>,
        existingAiAnalyses: Map<String, AiMediaAnalysis>,
        faceEngineId: String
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
                    v == "ai" || v == "analyzed" || v == "analysed" || v == "title"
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
                runCatching {
                    com.amresalehin.emregallery.ocr.OcrResultStore.get(context).cachedMediaUris()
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

        // Pre-resolve named face clusters when `person:` is used.
        val personClusterUrisByName: List<Pair<String, Set<String>>> = if (
            clauses.any { it.key == SearchOperatorKey.PERSON }
        ) {
            withContext(Dispatchers.IO) {
                runCatching {
                    val summaries = faceStore.personSummaries(includeHidden = false, engineId = faceEngineId)
                        .filter { it.displayName.isNotBlank() }
                    val photoUris = candidates.asSequence()
                        .filterNot { it.isVideo }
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
                        personClusterUrisByName = personClusterUrisByName,
                        ocrQueryHitMap = ocrQueryHitMap,
                        aiQueryHitMap = aiQueryHitMap,
                        compiledRegexMap = compiledRegexMap,
                        albumMemberUris = albumMemberUris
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
                val matchesPlace = PlaceLocationResolver.getCachedPlace(item.uri)?.let {
                    FuzzySearchMatcher.matches(it, excluded)
                } == true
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
        personClusterUrisByName: List<Pair<String, Set<String>>>,
        ocrQueryHitMap: Map<String, Set<String>>,
        aiQueryHitMap: Map<String, Set<String>>,
        compiledRegexMap: Map<String, Regex?>,
        albumMemberUris: Set<String>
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
                val range = SearchQueryParser.parseNumericRange(v, allowHyphenRange = true) { it.toLongOrNull() }
                    ?: return false
                range.matches(itemYear.toLong())
            }

            SearchOperatorKey.MONTH -> {
                if (!hasTimestamp) return false
                val range = SearchQueryParser.parseNumericRange(v, allowHyphenRange = true) {
                    SearchQueryParser.parseMonth(it)?.toLong()
                } ?: return false
                range.matches(itemMonth.toLong())
            }

            SearchOperatorKey.DAY -> {
                if (!hasTimestamp) return false
                val weekdays = SearchQueryParser.parseDayOfWeek(v)
                if (weekdays != null) {
                    itemDayOfWeek in weekdays
                } else {
                    val range = SearchQueryParser.parseNumericRange(v, allowHyphenRange = true) { it.toLongOrNull() }
                        ?: return false
                    range.matches(itemDay.toLong())
                }
            }

            SearchOperatorKey.DATE -> {
                if (!hasTimestamp) return false
                val range = SearchQueryParser.parseDateRangeMillis(v, nowMillis) ?: return false
                timestamp in range
            }

            SearchOperatorKey.BEFORE -> {
                if (!hasTimestamp) return false
                val cutoff = SearchQueryParser.parseBeforeMillis(v, nowMillis) ?: return false
                timestamp < cutoff
            }

            SearchOperatorKey.AFTER -> {
                if (!hasTimestamp) return false
                val cutoff = SearchQueryParser.parseAfterMillis(v, nowMillis) ?: return false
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
                val q = SearchQueryParser.parseQuarter(v) ?: return false
                val itemQuarter = ((itemMonth - 1) / 3) + 1
                itemQuarter == q
            }

            SearchOperatorKey.ADDED -> {
                val addedMillis = item.dateAddedSeconds * 1000L
                if (addedMillis <= 0L) return false
                val range = SearchQueryParser.parseDateRangeMillis(v, nowMillis) ?: return false
                addedMillis in range
            }

            SearchOperatorKey.MODIFIED -> {
                val modMillis = item.dateModifiedSeconds * 1000L
                if (modMillis <= 0L) return false
                val range = SearchQueryParser.parseDateRangeMillis(v, nowMillis) ?: return false
                modMillis in range
            }

            SearchOperatorKey.AGE -> {
                if (!hasTimestamp) return false
                val ageMillis = (nowMillis - timestamp).coerceAtLeast(0L)
                val range = SearchQueryParser.parseNumericRange(v) { SearchQueryParser.parseAgeMillis(it) }
                    ?: return false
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
                        val range = SearchQueryParser.parseNumericRange(v, allowHyphenRange = true) { it.toLongOrNull() }
                            ?: return false
                        range.matches(count.toLong())
                    }
                }
            }

            SearchOperatorKey.PLACE -> {
                val place = PlaceLocationResolver.getCachedPlace(item.uri) ?: return false
                FuzzySearchMatcher.matches(place, v)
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
                "place" -> !PlaceLocationResolver.getCachedPlace(item.uri).isNullOrBlank()
                "text", "ocr" -> !item.isVideo && item.uri in ocrCachedUris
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
                else -> false
            }

            SearchOperatorKey.SIZE -> {
                when (lower) {
                    "large", "big" -> item.sizeBytes >= 5L * 1024L * 1024L
                    "medium" -> item.sizeBytes in (500L * 1024L)..(5L * 1024L * 1024L)
                    "small", "tiny" -> item.sizeBytes in 1L until (500L * 1024L)
                    else -> {
                        val range = SearchQueryParser.parseNumericRange(v) { SearchQueryParser.parseSizeBytes(it) }
                            ?: return false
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
                        val range = SearchQueryParser.parseNumericRange(v) { SearchQueryParser.parseDurationMillis(it) }
                            ?: return false
                        range.matches(item.durationMillis)
                    }
                }
            }

            SearchOperatorKey.WIDTH -> {
                val (w, _) = SearchQueryParser.effectiveDimensions(item)
                if (w <= 0) return false
                val range = SearchQueryParser.parseNumericRange(v) { it.toLongOrNull() } ?: return false
                range.matches(w.toLong())
            }

            SearchOperatorKey.HEIGHT -> {
                val (_, h) = SearchQueryParser.effectiveDimensions(item)
                if (h <= 0) return false
                val range = SearchQueryParser.parseNumericRange(v) { it.toLongOrNull() } ?: return false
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
                        val range = SearchQueryParser.parseDoubleRange(v, toleranceFraction = 0.04) {
                            SearchQueryParser.parseAspectRatio(it)
                        } ?: return false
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
                val range = SearchQueryParser.parseNumericRange(v) { rawNum ->
                    rawNum.toDoubleOrNull()?.let { (it * 10.0).toLong() }
                } ?: return false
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
                        val range = SearchQueryParser.parseNumericRange(v, allowHyphenRange = true) { it.toLongOrNull() }
                            ?: return false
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
                        val range = SearchQueryParser.parseDoubleRange(v, toleranceFraction = 0.03) {
                            SearchQueryParser.parseAperture(it)
                        } ?: return false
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
                        val range = SearchQueryParser.parseDoubleRange(v, toleranceFraction = 0.05) {
                            SearchQueryParser.parseShutterSeconds(it)
                        } ?: return false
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
                        val range = SearchQueryParser.parseDoubleRange(v, toleranceFraction = 0.05) {
                            SearchQueryParser.parseFocalLengthMm(it)
                        } ?: return false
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
    val totalVideosCount: Int,
    val parsedSummary: String? = null,
    val aiKnowledgeAnswer: String? = null
)
