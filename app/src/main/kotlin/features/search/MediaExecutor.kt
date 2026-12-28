package com.amresalehin.emre.search

import android.content.Context
import com.amresalehin.emre.core.catalog.CustomAlbum
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.gallery.map.CustomPlaceStore
import com.amresalehin.emre.gallery.map.PhotoMapLocationCache
import com.amresalehin.emre.ai.settings.AiMetadataStore
import com.amresalehin.emre.ai.embeddings.MediaKnowledgeStore
import com.amresalehin.emre.ai.embeddings.SemanticEmbeddingStore
import com.amresalehin.emre.people.data.FaceClusterStore
import com.amresalehin.emre.people.data.FaceRecognitionSettings
import com.amresalehin.emre.people.data.PersonSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Coordinates the State C search pipeline:
 * 1. Natural language & structured query parsing
 * 2. Parallel 8-way index querying ([SearchIndexQuerier])
 * 3. Filter pills ([SearchFilterPipeline]) & structured clauses ([StructuredQueryEvaluator])
 * 4. Composite scoring ([SearchRankingAndChips])
 * 5. Sorting, dynamic chips, match badges & OCR snippets ([SearchResultPostProcessor])
 */
internal class SearchMediaExecutor(
    private val context: Context,
    private val snapshotCache: LibrarySnapshotCache,
    private val structuredQueryEvaluator: StructuredQueryEvaluator,
    paletteExtractor: BackgroundColorPaletteExtractor,
    metadataIndexer: BackgroundMetadataIndexer,
    private val faceStoreProvider: () -> FaceClusterStore,
    private val locationCacheProvider: () -> PhotoMapLocationCache,
    aiStoreProvider: () -> AiMetadataStore,
    semanticStoreProvider: () -> SemanticEmbeddingStore,
    knowledgeStoreProvider: () -> MediaKnowledgeStore
) {
    private val appContext = context.applicationContext
    private val faceStore get() = faceStoreProvider()
    private val locationCache get() = locationCacheProvider()

    private val indexQuerier = SearchIndexQuerier(
        context = context,
        paletteExtractor = paletteExtractor,
        metadataIndexer = metadataIndexer,
        faceStoreProvider = faceStoreProvider,
        locationCacheProvider = locationCacheProvider,
        aiStoreProvider = aiStoreProvider,
        semanticStoreProvider = semanticStoreProvider,
        knowledgeStoreProvider = knowledgeStoreProvider
    )

    private val filterPipeline = SearchFilterPipeline(
        context = context,
        paletteExtractor = paletteExtractor,
        faceStoreProvider = faceStoreProvider,
        locationCacheProvider = locationCacheProvider,
        aiStoreProvider = aiStoreProvider
    )

    private val postProcessor = SearchResultPostProcessor(context)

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
        val snapshot = snapshotCache.getOrBuild(media, mediaByUri)

        // Hydrate persisted geocode buckets and load visible named people concurrently.
        val visibleNamedPeople: List<PersonSummary> = coroutineScope {
            val hydratePlaces = async(Dispatchers.IO) {
                PlaceLocationResolver.hydrateFromDisk(context)
            }
            val peopleDeferred = async(Dispatchers.IO) {
                if (rawParsedQuery.freeTextQuery.isNotBlank()) {
                    runCatchingNonCancellation {
                        faceStore.loadVisiblePeopleCached(faceEngineId)
                            .filter { it.allowSearch && it.isNamed && it.displayName.isNotBlank() }
                    }.getOrDefault(emptyList())
                } else {
                    emptyList()
                }
            }
            hydratePlaces.await()
            peopleDeferred.await()
        }

        // Layer 1 (On-device Natural Language Query Parser)
        val knownEntities = if (rawParsedQuery.freeTextQuery.isNotBlank()) {
            val knownPeople = buildSet {
                customPeopleMap.values.forEach { addAll(it) }
                visibleNamedPeople.forEach { add(it.displayName) }
            }
            NaturalLanguageKnownEntities(
                peopleNames = knownPeople,
                placeNames = PlaceLocationResolver.getAllKnownPlaceNames(context),
                albumNames = customAlbums.mapTo(HashSet()) { it.name },
                folderNames = snapshot.folderNamesSet,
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

        // Layer 2: 8-way parallel index query + lexical core scoring
        val indexResult = indexQuerier.queryAll(
            snapshot = snapshot,
            freeText = freeText,
            semanticQuery = semanticQuery,
            filter = filter,
            now = now,
            customAlbums = customAlbums,
            customTagsMap = customTagsMap,
            customPeopleMap = customPeopleMap,
            favourites = favourites,
            visibleNamedPeople = visibleNamedPeople,
            faceEngineId = faceEngineId,
            includeHeavyEnrichment = includeHeavyEnrichment,
            searchSettings = searchSettings
        )

        val hasRankingQuery = freeText.isNotBlank() ||
            indexResult.semanticScoresByUri.isNotEmpty() ||
            indexResult.knowledgeScoresByUri.isNotEmpty()
        val nonTrash = if (!hasRankingQuery) {
            snapshot.nonTrashMedia
        } else {
            val matchingUris = LinkedHashSet<String>()
            matchingUris.addAll(indexResult.coreMatchScores.keys)
            matchingUris.addAll(indexResult.aiQueryMatches.keys)
            matchingUris.addAll(indexResult.ocrMatchUris)
            matchingUris.addAll(indexResult.customMetadataMatchUris)
            matchingUris.addAll(indexResult.facePersonMatchUris)
            matchingUris.addAll(indexResult.semanticScoresByUri.keys)
            matchingUris.addAll(indexResult.knowledgeScoresByUri.keys)
            matchingUris.addAll(indexResult.noteMatchUris)
            matchingUris.addAll(indexResult.colorMatchUris)
            matchingUris.addAll(indexResult.customPlaceMatchUris)
            matchingUris.addAll(indexResult.exifFtsMatchUris)
            matchingUris.addAll(indexResult.customAlbumMatchUris)
            matchingUris.addAll(indexResult.cachedPlaceMatchUris)
            matchingUris.mapNotNull(snapshot.nonTrashByUri::get)
        }

        // Layer 3: UI filters + structured power-search clauses
        val filterResult = filterPipeline.applySearchFilters(
            nonTrash = nonTrash,
            filter = filter,
            now = now,
            customAlbums = customAlbums,
            customTagsMap = customTagsMap,
            customPeopleMap = customPeopleMap,
            favourites = favourites,
            faceEngineId = faceEngineId,
            includeHeavyEnrichment = includeHeavyEnrichment,
            searchSettings = searchSettings
        )
        var candidateList = filterResult.candidates
        val colorOperatorScores = HashMap<String, Float>()
        if (parsedQuery.hasStructuredOperators) {
            candidateList = structuredQueryEvaluator.applyStructuredQueryClauses(
                candidates = candidateList,
                parsed = parsedQuery,
                nowMillis = now,
                customAlbums = customAlbums,
                customTagsMap = customTagsMap,
                customPeopleMap = customPeopleMap,
                favourites = favourites,
                existingAiAnalyses = filterResult.aiAnalysesForFilters,
                faceEngineId = faceEngineId,
                includeHeavyEnrichment = includeHeavyEnrichment,
                outColorOperatorScores = colorOperatorScores
            )
        }

        val effectiveColorScores: Map<String, Float> = buildMap {
            putAll(indexResult.colorMatchScores)
            for ((uri, ratio) in filterResult.selectedColorScores) {
                val prev = this[uri]
                if (prev == null || ratio > prev) put(uri, ratio)
            }
            for ((uri, ratio) in colorOperatorScores) {
                val prev = this[uri]
                if (prev == null || ratio > prev) put(uri, ratio)
            }
        }
        val hasColorRanking = filterResult.selectedColorScores.isNotEmpty() || colorOperatorScores.isNotEmpty()

        // Layer 4: Composite relevance ranking
        val matchedList = rankCandidates(
            candidateList = candidateList,
            freeText = freeText,
            hasRankingQuery = hasRankingQuery,
            hasColorRanking = hasColorRanking,
            effectiveColorScores = effectiveColorScores,
            indexResult = indexResult,
            customTagsMap = customTagsMap,
            customPeopleMap = customPeopleMap,
            searchSettings = searchSettings
        )

        // Layer 5: Sort, limit, dynamic chips, match badges & OCR snippets
        val finalList = postProcessor.sortAndLimit(
            matchedList = matchedList,
            parsedQuery = parsedQuery,
            sortMode = sortMode,
            sortOrder = sortOrder,
            hasRankingQuery = hasRankingQuery,
            hasColorRanking = hasColorRanking,
            semanticScoresByUri = indexResult.semanticScoresByUri,
            knowledgeScoresByUri = indexResult.knowledgeScoresByUri,
            searchSettings = searchSettings
        )

        val dynamicChipLocations = if (CustomPlaceStore.getInstance(context).getPlaces().isNotEmpty() && finalList.isNotEmpty()) {
            withContext(Dispatchers.IO) {
                runCatchingNonCancellation { locationCache.loadAll() }.getOrDefault(emptyMap())
            }
        } else {
            emptyMap()
        }
        val dynamicChips = SearchRankingAndChips.extractDynamicChips(
            context = context,
            results = finalList,
            customAlbums = customAlbums,
            customTagsMap = customTagsMap,
            customPeopleMap = customPeopleMap,
            cachedLocations = dynamicChipLocations
        )

        val summaryText = buildString {
            val structured = parsedQuery.formatSummary()
            if (structured.isNotBlank()) append(structured)
            if (indexResult.knowledgeScoresByUri.isNotEmpty()) {
                if (isNotEmpty()) append(" · ")
                append("Knowledge")
            }
            if (indexResult.semanticScoresByUri.isNotEmpty() && semanticQuery.isNotBlank()) {
                if (isNotEmpty()) append(" · ")
                append("Visual")
            }
        }.takeIf { it.isNotBlank() }

        val matchCategoriesByUri = postProcessor.buildMatchCategories(
            finalList = finalList,
            parsedQuery = parsedQuery,
            filter = filter,
            indexResult = indexResult,
            includeHeavyEnrichment = includeHeavyEnrichment,
            searchSettings = searchSettings
        )

        val ocrSnippetsByUri = postProcessor.loadMatchSnippets(
            finalList = finalList,
            freeText = freeText,
            ocrMatchUris = indexResult.ocrMatchUris,
            exifFtsMatchUris = indexResult.exifFtsMatchUris,
            includeHeavyEnrichment = includeHeavyEnrichment,
            searchSettings = searchSettings
        )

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

    private suspend fun rankCandidates(
        candidateList: List<MediaItem>,
        freeText: String,
        hasRankingQuery: Boolean,
        hasColorRanking: Boolean,
        effectiveColorScores: Map<String, Float>,
        indexResult: ParallelSearchIndexResult,
        customTagsMap: Map<String, Set<String>>,
        customPeopleMap: Map<String, Set<String>>,
        searchSettings: SearchSettings
    ): List<MediaItem> {
        if (!hasRankingQuery) {
            return if (hasColorRanking) {
                candidateList.sortedWith(
                    compareByDescending<MediaItem> { effectiveColorScores[it.uri] ?: 0f }
                        .thenByDescending { searchItemTimestamp(it) }
                        .thenBy { it.id }
                )
            } else {
                candidateList
            }
        }
        val activeProfile = indexResult.activeSemanticProfile
        val scoredItems = candidateList.mapIndexedNotNull { idx, item ->
            if ((idx and 511) == 0) currentCoroutineContext().ensureActive()
            val coreScore = indexResult.coreMatchScores[item.uri] ?: 0
            val enrichmentScore = if (freeText.isBlank()) 0 else SearchRankingAndChips.computeMatchScore(
                item = item,
                query = freeText,
                customTagsMap = customTagsMap,
                customPeopleMap = customPeopleMap,
                aiAnalysis = indexResult.aiQueryMatches[item.uri],
                ocrMatched = item.uri in indexResult.ocrMatchUris,
                facePersonMatched = item.uri in indexResult.facePersonMatchUris,
                searchSettings = searchSettings,
                allowFuzzy = indexResult.allowFuzzy,
                exactAlbumMatchUris = indexResult.exactAlbumMatchUris,
                fuzzyAlbumMatchUris = indexResult.fuzzyAlbumMatchUris
            )
            val semanticSim = indexResult.semanticScoresByUri[item.uri]
            val semanticScore = if (semanticSim != null) {
                val norm = SearchRankingAndChips.normalizeSemanticSimilarity(
                    sim = semanticSim,
                    minSim = activeProfile.visionMinSimilarity,
                    maxExpectedSim = activeProfile.visionMaxExpectedSimilarity
                )
                (20f + norm * 95f).toInt()
            } else 0
            val knowledgeSim = indexResult.knowledgeScoresByUri[item.uri]
            val knowledgeScore = if (knowledgeSim != null) {
                val norm = SearchRankingAndChips.normalizeSemanticSimilarity(
                    sim = knowledgeSim,
                    minSim = activeProfile.knowledgeMinSimilarity,
                    maxExpectedSim = activeProfile.knowledgeMaxExpectedSimilarity
                )
                (25f + norm * 95f).toInt()
            } else 0
            val noteScore = if (item.uri in indexResult.noteMatchUris) 85 else 0
            val colorRatio = effectiveColorScores[item.uri]
            val colorScore = if (colorRatio != null) {
                45 + (colorRatio.coerceIn(0f, 1f) * 65f).toInt()
            } else 0
            val customPlaceScore = if (item.uri in indexResult.customPlaceMatchUris) 80 else 0
            val exifFtsScore = if (item.uri in indexResult.exifFtsMatchUris) 90 else 0
            val score = coreScore + enrichmentScore + semanticScore + knowledgeScore +
                noteScore + colorScore + customPlaceScore + exifFtsScore
            if (score > 0) item to score else null
        }
        return scoredItems.sortedByDescending { it.second }.map { it.first }
    }

    suspend fun filterMediaByAttributes(
        media: List<MediaItem>,
        filter: SearchFilterState,
        favourites: Set<String> = emptySet(),
        customPeopleMap: Map<String, Set<String>> = emptyMap(),
        faceEngineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ): List<MediaItem> = filterPipeline.filterMediaByAttributes(
        media = media,
        filter = filter,
        favourites = favourites,
        customPeopleMap = customPeopleMap,
        faceEngineId = faceEngineId
    )
}
