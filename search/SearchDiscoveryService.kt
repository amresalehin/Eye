package com.amresalehin.emregallery.search

import android.content.Context
import android.util.Log
import com.amresalehin.emregallery.core.catalog.CustomAlbum
import com.amresalehin.emregallery.core.catalog.MediaItem
import com.amresalehin.emregallery.gallery.map.CustomPlaceStore
import com.amresalehin.emregallery.gallery.map.PhotoMapLocationCache
import com.amresalehin.emregallery.intelligence.ask.AiMetadataStore
import com.amresalehin.emregallery.people.data.FaceClusterStore
import com.amresalehin.emregallery.people.data.FaceRecognitionSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

@Volatile
private var lastDiscoveryData: DiscoveryData? = null

/**
 * Builds instant and full SQLite-backed Discovery sections for State A (Search opened, empty query).
 */
internal class SearchDiscoveryService(
    private val context: Context,
    private val snapshotCache: LibrarySnapshotCache,
    private val faceStoreProvider: () -> FaceClusterStore,
    private val locationCacheProvider: () -> PhotoMapLocationCache,
    private val aiStoreProvider: () -> AiMetadataStore
) {
    private val faceStore get() = faceStoreProvider()
    private val locationCache get() = locationCacheProvider()
    private val aiStore get() = aiStoreProvider()

    companion object {
        private const val MAX_DISCOVERY_GEOCODE_LOOKUPS = 100

        fun peekCached(): DiscoveryData? = lastDiscoveryData

        fun clearCache() {
            lastDiscoveryData = null
        }
    }

    fun getInstantDiscoveryContent(
        media: List<MediaItem>,
        customAlbums: List<CustomAlbum>,
        customTagsMap: Map<String, Set<String>>,
        favourites: Set<String>
    ): DiscoveryData {
        val snapshot = snapshotCache.getOrBuild(media)
        val nonTrashMedia = snapshot.nonTrashMedia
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
        val folderItems = snapshot.folders.map { folder ->
            DiscoveryEntityItem(
                id = "folder_${folder.path}",
                title = folder.name,
                subtitle = "${folder.count} items · ${folder.path.ifBlank { "Internal storage" }}",
                thumbnailUri = folder.firstUri,
                filterAction = SearchFilterState(selectedAlbumId = "folder:${folder.path}")
            )
        }
        val tagCounts = HashMap<String, Int>()
        val tagFirstUri = HashMap<String, String>()
        if (customTagsMap.isNotEmpty()) {
            for ((uri, tags) in customTagsMap) {
                if (uri !in snapshot.nonTrashByUri) continue
                for (t in tags) {
                    if (t.isNotBlank()) {
                        tagCounts[t] = (tagCounts[t] ?: 0) + 1
                        tagFirstUri.putIfAbsent(t, uri)
                    }
                }
            }
        }
        val tagItems = tagCounts.entries.sortedByDescending { it.value }.map { (tag, count) ->
            DiscoveryEntityItem(
                id = "tag_$tag",
                title = tag,
                subtitle = "$count items",
                thumbnailUri = tagFirstUri[tag],
                queryAction = tag,
                filterAction = SearchFilterState(selectedTag = tag)
            )
        }
        val categories = mutableListOf<DiscoveryCategory>()
        if (snapshot.photoCount > 0) {
            categories.add(
                DiscoveryCategory(
                    id = "cat_photos",
                    title = "Photos",
                    itemCount = snapshot.photoCount,
                    sampleUris = snapshot.samplePhotoUris,
                    filterAction = SearchFilterState(mediaType = MediaTypeFilter.PHOTOS)
                )
            )
        }
        if (snapshot.videoCount > 0) {
            categories.add(
                DiscoveryCategory(
                    id = "cat_videos",
                    title = "Videos",
                    itemCount = snapshot.videoCount,
                    sampleUris = snapshot.sampleVideoUris,
                    filterAction = SearchFilterState(mediaType = MediaTypeFilter.VIDEOS)
                )
            )
        }
        if (favourites.isNotEmpty()) {
            var favCount = 0
            val favSamples = ArrayList<String>(3)
            for (item in nonTrashMedia) {
                if (item.uri in favourites) {
                    favCount++
                    if (favSamples.size < 3) favSamples.add(item.uri)
                }
            }
            if (favCount > 0) {
                categories.add(
                    DiscoveryCategory(
                        id = "cat_favs",
                        title = "Favorites",
                        itemCount = favCount,
                        sampleUris = favSamples,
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
        val snapshot = snapshotCache.getOrBuild(media)
        val nonTrashMedia = snapshot.nonTrashMedia
        val photoMedia = nonTrashMedia.filter { !it.isVideo }
        val visiblePhotoUris = snapshot.visiblePhotoUris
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
            .take(48)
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

        val tagItems = tagCounts.entries.sortedByDescending { it.value.size }.map { (tag, items) ->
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
        val photos = nonTrashMedia.filterNot { it.isVideo || isSearchGif(it) }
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
                    title = "Text in photos",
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
}
