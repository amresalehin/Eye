package com.amresalehin.emre.search

import android.content.Context
import com.amresalehin.emre.core.catalog.CustomAlbum
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.core.media.ExifMetadataCache
import com.amresalehin.emre.gallery.map.PhotoMapLocationCache
import com.amresalehin.emre.ai.settings.AiMetadataStore
import com.amresalehin.emre.ai.embeddings.MediaKnowledgeStore
import com.amresalehin.emre.ai.embeddings.SemanticEmbeddingStore
import com.amresalehin.emre.people.data.FaceClusterStore
import com.amresalehin.emre.people.data.FaceRecognitionSettings

/**
 * Public facade for Emre's search subsystem.
 *
 * Delegates work to focused single-responsibility collaborators:
 * - [LibrarySnapshotCache] for O(1)-amortized library snapshots & pre-lowercased indexes
 * - [SearchDiscoveryService] for State A instant & SQLite-backed discovery
 * - [SearchSuggestionEngine] & [SearchOperatorSuggestionProvider] for State B live typing suggestions
 * - [SearchMediaExecutor], [StructuredQueryEvaluator] & [SearchRankingAndChips] for State C search & ranking
 */
class SearchEngine(private val context: Context) {

    private val appContext = context.applicationContext
    private val faceStore get() = FaceClusterStore.getInstance(appContext)
    private val locationCache get() = PhotoMapLocationCache.getInstance(appContext)
    private val aiStore get() = AiMetadataStore.getInstance(appContext)
    private val exifCache get() = ExifMetadataCache.getInstance(appContext)
    private val semanticStore get() = SemanticEmbeddingStore.getInstance(appContext)
    private val knowledgeStore get() = MediaKnowledgeStore.getInstance(appContext)

    private val snapshotCache = LibrarySnapshotCache()
    private val paletteExtractor = BackgroundColorPaletteExtractor(appContext)
    private val metadataIndexer = BackgroundMetadataIndexer(appContext)

    private val discoveryService = SearchDiscoveryService(
        context = context,
        snapshotCache = snapshotCache,
        faceStoreProvider = { faceStore },
        locationCacheProvider = { locationCache },
        aiStoreProvider = { aiStore }
    )

    private val operatorSuggestionProvider = SearchOperatorSuggestionProvider(
        context = context,
        snapshotCache = snapshotCache,
        exifCacheProvider = { exifCache }
    )

    private val suggestionEngine = SearchSuggestionEngine(
        context = context,
        snapshotCache = snapshotCache,
        operatorSuggestions = operatorSuggestionProvider,
        faceStoreProvider = { faceStore },
        locationCacheProvider = { locationCache },
        aiStoreProvider = { aiStore }
    )

    private val structuredQueryEvaluator = StructuredQueryEvaluator(
        context = context,
        paletteExtractor = paletteExtractor,
        faceStoreProvider = { faceStore },
        locationCacheProvider = { locationCache },
        aiStoreProvider = { aiStore },
        exifCacheProvider = { exifCache }
    )

    private val mediaExecutor = SearchMediaExecutor(
        context = context,
        snapshotCache = snapshotCache,
        structuredQueryEvaluator = structuredQueryEvaluator,
        paletteExtractor = paletteExtractor,
        metadataIndexer = metadataIndexer,
        faceStoreProvider = { faceStore },
        locationCacheProvider = { locationCache },
        aiStoreProvider = { aiStore },
        semanticStoreProvider = { semanticStore },
        knowledgeStoreProvider = { knowledgeStore }
    )

    companion object {
        internal fun normalizeSemanticSimilarity(
            sim: Float,
            minSim: Float,
            maxExpectedSim: Float
        ): Float = SearchRankingAndChips.normalizeSemanticSimilarity(sim, minSim, maxExpectedSim)

        fun clearDiscoveryCache() {
            SearchDiscoveryService.clearCache()
        }

        fun isGif(item: MediaItem): Boolean = isSearchGif(item)
    }

    /**
     * Pre-warms the in-memory search snapshot on a background thread so the very first
     * keystroke or search submission has zero O(N) warmup cost.
     */
    fun prewarmSnapshot(
        media: List<MediaItem>,
        mediaByUri: Map<String, MediaItem>? = null
    ) {
        snapshotCache.prewarm(media, mediaByUri)
    }

    /**
     * Returns the last computed discovery data immediately (0ms, zero allocations) for
     * instant frame-0 rendering on Search screen re-entry.
     */
    fun peekCachedDiscoveryContent(): DiscoveryData? = SearchDiscoveryService.peekCached()

    /**
     * Pure in-memory discovery pass (<3ms) using the cached library snapshot.
     */
    fun getInstantDiscoveryContent(
        media: List<MediaItem>,
        customAlbums: List<CustomAlbum>,
        customTagsMap: Map<String, Set<String>>,
        favourites: Set<String>
    ): DiscoveryData = discoveryService.getInstantDiscoveryContent(
        media = media,
        customAlbums = customAlbums,
        customTagsMap = customTagsMap,
        favourites = favourites
    )

    /**
     * Builds full SQLite-backed discovery sections for State A (Search opened, no query entered).
     */
    suspend fun getDiscoveryContent(
        media: List<MediaItem>,
        customAlbums: List<CustomAlbum>,
        customTagsMap: Map<String, Set<String>>,
        customPeopleMap: Map<String, Set<String>>,
        favourites: Set<String>,
        faceEngineId: String = FaceRecognitionSettings.getActiveEngine(context)
    ): DiscoveryData = discoveryService.getDiscoveryContent(
        media = media,
        customAlbums = customAlbums,
        customTagsMap = customTagsMap,
        customPeopleMap = customPeopleMap,
        favourites = favourites,
        faceEngineId = faceEngineId
    )

    /**
     * Computes live suggestions (State B) while actively typing.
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
    ): List<SearchSuggestion> = suggestionEngine.getLiveSuggestions(
        query = query,
        media = media,
        recentSearches = recentSearches,
        customAlbums = customAlbums,
        customTagsMap = customTagsMap,
        customPeopleMap = customPeopleMap,
        mediaByUri = mediaByUri,
        faceEngineId = faceEngineId
    )

    /**
     * Executes multi-criteria search filtering and ranking for State C.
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
    ): SearchResultData = mediaExecutor.searchMedia(
        query = query,
        media = media,
        filter = filter,
        sortMode = sortMode,
        customAlbums = customAlbums,
        customTagsMap = customTagsMap,
        customPeopleMap = customPeopleMap,
        favourites = favourites,
        sortOrder = sortOrder,
        mediaByUri = mediaByUri,
        faceEngineId = faceEngineId,
        includeHeavyEnrichment = includeHeavyEnrichment,
        searchSettings = searchSettings
    )

    /**
     * Applies quick-filter-row attribute filters to any media collection such as
     * folder or album screens using the same indexed stores as global search.
     */
    suspend fun filterMediaByAttributes(
        media: List<MediaItem>,
        filter: SearchFilterState,
        favourites: Set<String> = emptySet(),
        customPeopleMap: Map<String, Set<String>> = emptyMap(),
        faceEngineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ): List<MediaItem> = mediaExecutor.filterMediaByAttributes(
        media = media,
        filter = filter,
        favourites = favourites,
        customPeopleMap = customPeopleMap,
        faceEngineId = faceEngineId
    )
}
