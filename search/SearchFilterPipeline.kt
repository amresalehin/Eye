package com.amresalehin.emregallery.search

import android.content.Context
import com.amresalehin.emregallery.core.catalog.CustomAlbum
import com.amresalehin.emregallery.core.catalog.MediaColorPaletteStore
import com.amresalehin.emregallery.core.catalog.MediaItem
import com.amresalehin.emregallery.core.catalog.MetadataNameNormalizer
import com.amresalehin.emregallery.gallery.map.CustomPlaceStore
import com.amresalehin.emregallery.gallery.map.PhotoMapLocationCache
import com.amresalehin.emregallery.intelligence.ask.AiMediaAnalysis
import com.amresalehin.emregallery.intelligence.ask.AiMetadataStore
import com.amresalehin.emregallery.people.data.FaceClusterStore
import com.amresalehin.emregallery.people.data.FaceRecognitionSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class SearchFilterPipelineResult(
    val candidates: List<MediaItem>,
    val selectedColorScores: Map<String, Float>,
    val aiAnalysesForFilters: Map<String, AiMediaAnalysis>
)

/**
 * Applies structured UI filter pills (media type, favorites, time range, album/folder,
 * person, place, color, tag, GPS, OCR, face, AI) for both global search and album/folder screens.
 */
internal class SearchFilterPipeline(
    private val context: Context,
    private val paletteExtractor: BackgroundColorPaletteExtractor,
    private val faceStoreProvider: () -> FaceClusterStore,
    private val locationCacheProvider: () -> PhotoMapLocationCache,
    private val aiStoreProvider: () -> AiMetadataStore
) {
    private val appContext = context.applicationContext
    private val faceStore get() = faceStoreProvider()
    private val locationCache get() = locationCacheProvider()
    private val aiStore get() = aiStoreProvider()

    suspend fun applySearchFilters(
        nonTrash: List<MediaItem>,
        filter: SearchFilterState,
        now: Long,
        customAlbums: List<CustomAlbum>,
        customTagsMap: Map<String, Set<String>>,
        customPeopleMap: Map<String, Set<String>>,
        favourites: Set<String>,
        faceEngineId: String,
        includeHeavyEnrichment: Boolean
    ): SearchFilterPipelineResult {
        var candidateList = applyCoreAttributeFilters(nonTrash, filter, favourites, now)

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
                val searchSettings = SearchSettingsStore.get(appContext)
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
                            paletteExtractor.trigger(candidateList)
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


        candidateList = filterByGps(candidateList, filter.gpsFilter)
        candidateList = filterByOcr(candidateList, filter.ocrTextFilter)
        candidateList = filterByFaces(candidateList, filter.faceFilter, customPeopleMap, faceEngineId)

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
        candidateList = filterByAiStatus(candidateList, filter.aiFilter, aiAnalysesForFilters)

        return SearchFilterPipelineResult(
            candidates = candidateList,
            selectedColorScores = selectedColorScores,
            aiAnalysesForFilters = aiAnalysesForFilters
        )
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

        var candidateList = applyCoreAttributeFilters(media, filter, favourites, System.currentTimeMillis())
        if (candidateList.isEmpty()) return@withContext emptyList()

        candidateList = filterByGps(candidateList, filter.gpsFilter)
        if (candidateList.isEmpty()) return@withContext emptyList()

        candidateList = filterByOcr(candidateList, filter.ocrTextFilter)
        if (candidateList.isEmpty()) return@withContext emptyList()

        candidateList = filterByFaces(candidateList, filter.faceFilter, customPeopleMap, faceEngineId)
        if (candidateList.isEmpty()) return@withContext emptyList()

        if (filter.aiFilter != AiFilter.ALL) {
            val aiAnalyses = withContext(Dispatchers.IO) {
                runCatchingNonCancellation { aiStore.getAllCompleted() }.getOrDefault(emptyMap())
            }
            candidateList = filterByAiStatus(candidateList, filter.aiFilter, aiAnalyses)
        }

        candidateList
    }

    private fun applyCoreAttributeFilters(
        media: List<MediaItem>,
        filter: SearchFilterState,
        favourites: Set<String>,
        now: Long
    ): List<MediaItem> {
        var list = when (filter.mediaType) {
            MediaTypeFilter.ALL -> media
            MediaTypeFilter.PHOTOS -> media.filterNot { it.isVideo || isSearchGif(it) }
            MediaTypeFilter.VIDEOS -> media.filter { it.isVideo }
            MediaTypeFilter.GIFS -> media.filter { isSearchGif(it) }
        }
        if (filter.favoritesOnly) {
            list = list.filter { it.uri in favourites }
        }
        return when (val time = filter.timeRange) {
            is TimeRangeFilter.AllTime -> list
            is TimeRangeFilter.Last30Days -> {
                val thirtyDaysAgo = now - 30L * 24 * 60 * 60 * 1000L
                list.filter { searchItemTimestamp(it) >= thirtyDaysAgo }
            }
            is TimeRangeFilter.Last90Days -> {
                val ninetyDaysAgo = now - 90L * 24 * 60 * 60 * 1000L
                list.filter { searchItemTimestamp(it) >= ninetyDaysAgo }
            }
            is TimeRangeFilter.Custom -> list.filter {
                val t = searchItemTimestamp(it)
                t in time.startMillis..time.endMillis
            }
        }
    }

    private suspend fun filterByGps(
        candidates: List<MediaItem>,
        gpsFilter: GpsFilter
    ): List<MediaItem> {
        if (gpsFilter == GpsFilter.ALL || !PhotoMapLocationCache.hasMediaLocationPermission(context)) {
            return candidates
        }
        val (cachedLocations, unifiedGpsUris) = withContext(Dispatchers.IO) {
            locationCache.prepareForMediaLocationPermission(context)
            locationCache.scanMediaBatch(context, candidates)
            val locs = locationCache.loadAll()
            val unified = runCatchingNonCancellation {
                com.amresalehin.emregallery.studio.metadata.UnifiedMetadataStore.getInstance(context).mediaUrisWithGps()
            }.getOrDefault(emptySet())
            locs to unified
        }
        return candidates.filter { item ->
            val hasLocation = cachedLocations[item.uri]?.point != null || item.uri in unifiedGpsUris
            when (gpsFilter) {
                GpsFilter.ALL -> true
                GpsFilter.HAS_GPS -> hasLocation
                GpsFilter.NO_GPS -> !hasLocation
            }
        }
    }

    private suspend fun filterByOcr(
        candidates: List<MediaItem>,
        ocrFilter: OcrTextFilter
    ): List<MediaItem> {
        if (ocrFilter == OcrTextFilter.ALL) return candidates
        val urisWithText = withContext(Dispatchers.IO) {
            runCatchingNonCancellation {
                com.amresalehin.emregallery.intelligence.ocr.OcrResultStore.get(context).mediaUrisWithText()
            }.getOrDefault(emptySet())
        }
        return when (ocrFilter) {
            OcrTextFilter.ALL -> candidates
            OcrTextFilter.HAS_TEXT -> candidates.filter { it.uri in urisWithText }
            OcrTextFilter.NO_TEXT -> candidates.filter { it.uri !in urisWithText }
        }
    }

    private suspend fun filterByFaces(
        candidates: List<MediaItem>,
        faceFilter: FaceFilter,
        customPeopleMap: Map<String, Set<String>>,
        faceEngineId: String
    ): List<MediaItem> {
        if (faceFilter == FaceFilter.ALL) return candidates
        val mediaWithFaces = withContext(Dispatchers.IO) {
            runCatchingNonCancellation {
                faceStore.getMediaUrisWithFaces(faceEngineId)
            }.getOrDefault(emptySet())
        }
        return when (faceFilter) {
            FaceFilter.ALL -> candidates
            FaceFilter.HAS_FACE -> candidates.filter {
                it.uri in mediaWithFaces || customPeopleMap[it.uri]?.isNotEmpty() == true
            }
            FaceFilter.NO_FACE -> candidates.filter {
                it.uri !in mediaWithFaces && customPeopleMap[it.uri].isNullOrEmpty()
            }
        }
    }

    private fun filterByAiStatus(
        candidates: List<MediaItem>,
        aiFilter: AiFilter,
        aiAnalyses: Map<String, AiMediaAnalysis>
    ): List<MediaItem> = when (aiFilter) {
        AiFilter.ALL -> candidates
        AiFilter.AI_ANALYZED -> candidates.filter { it.uri in aiAnalyses }
        AiFilter.NOT_ANALYZED -> candidates.filter { it.uri !in aiAnalyses }
    }
}
