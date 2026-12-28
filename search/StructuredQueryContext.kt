package com.amresalehin.emregallery.search

import android.content.Context
import com.amresalehin.emregallery.core.catalog.CustomAlbum
import com.amresalehin.emregallery.core.catalog.MediaColorPaletteStore
import com.amresalehin.emregallery.core.catalog.MediaItem
import com.amresalehin.emregallery.core.catalog.MediaNoteStore
import com.amresalehin.emregallery.core.media.ExifMetadataCache
import com.amresalehin.emregallery.gallery.map.CustomMapPlace
import com.amresalehin.emregallery.gallery.map.CustomPlaceStore
import com.amresalehin.emregallery.gallery.map.PhotoMapLocationCache
import com.amresalehin.emregallery.intelligence.ask.AiMediaAnalysis
import com.amresalehin.emregallery.intelligence.ask.AiMetadataStore
import com.amresalehin.emregallery.intelligence.ocr.TesseractOcr
import com.amresalehin.emregallery.people.data.FaceClusterStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

internal data class StructuredItemTime(
    val timestamp: Long,
    val hasTimestamp: Boolean,
    val year: Int,
    val month: Int,
    val day: Int,
    val dayOfWeek: Int,
    val hour: Int
)

/**
 * Immutable per-query evaluation context holding only the auxiliary store snapshots
 * and pre-parsed ranges actually referenced by the current structured search clauses.
 */
internal class StructuredQueryContext(
    val nowMillis: Long,
    val customAlbums: List<CustomAlbum>,
    val customTagsMap: Map<String, Set<String>>,
    val customPeopleMap: Map<String, Set<String>>,
    val favourites: Set<String>,
    val allAiAnalyses: Map<String, AiMediaAnalysis>,
    val ocrCachedUris: Set<String>,
    val mediaUrisWithFaces: Set<String>,
    val faceCountsByUri: Map<String, Int>,
    val cachedLocations: Map<String, PhotoMapLocationCache.CachedLocation>,
    val hasLocationPermission: Boolean,
    val exifByUri: Map<String, ExifMetadataCache.CachedExif>,
    val unifiedMetaByUri: Map<String, com.amresalehin.emregallery.studio.metadata.UnifiedMediaMetadata>,
    val personClusterUrisByName: List<Pair<String, Set<String>>>,
    val ocrQueryHitMap: Map<String, Set<String>>,
    val aiQueryHitMap: Map<String, Set<String>>,
    val compiledRegexMap: Map<String, Regex?>,
    val albumMemberUris: Set<String>,
    val parsedNumericRanges: Map<Pair<SearchOperatorKey, String>, NumericRange?>,
    val parsedDoubleRanges: Map<Pair<SearchOperatorKey, String>, DoubleRange?>,
    val parsedDateRanges: Map<String, LongRange?>,
    val parsedBeforeCutoffs: Map<String, Long?>,
    val parsedAfterCutoffs: Map<String, Long?>,
    val parsedWeekdays: Map<String, Set<Int>?>,
    val parsedQuarters: Map<String, Int?>,
    val allNotesByUri: Map<String, String>,
    val colorQueryHitMap: Map<String, Set<String>>,
    val customPlaceLocations: Map<String, PhotoMapLocationCache.CachedLocation>,
    val allCustomPlaces: List<CustomMapPlace>
) {
    fun effectiveFaceCount(uri: String): Int {
        val detected = faceCountsByUri[uri] ?: 0
        val manual = customPeopleMap[uri]?.size ?: 0
        return maxOf(detected, manual)
    }
}

/**
 * Lazily hydrates only the SQLite/cache stores needed by the active structured query clauses.
 */
internal class StructuredQueryContextLoader(
    private val context: Context,
    private val paletteExtractor: BackgroundColorPaletteExtractor,
    private val faceStoreProvider: () -> FaceClusterStore,
    private val locationCacheProvider: () -> PhotoMapLocationCache,
    private val aiStoreProvider: () -> AiMetadataStore,
    private val exifCacheProvider: () -> ExifMetadataCache
) {
    private val faceStore get() = faceStoreProvider()
    private val locationCache get() = locationCacheProvider()
    private val aiStore get() = aiStoreProvider()
    private val exifCache get() = exifCacheProvider()

    suspend fun load(
        candidates: List<MediaItem>,
        parsed: ParsedSearchQuery,
        nowMillis: Long,
        customAlbums: List<CustomAlbum>,
        customTagsMap: Map<String, Set<String>>,
        customPeopleMap: Map<String, Set<String>>,
        favourites: Set<String>,
        existingAiAnalyses: Map<String, AiMediaAnalysis>,
        faceEngineId: String,
        includeHeavyEnrichment: Boolean,
        outColorOperatorScores: MutableMap<String, Float>?
    ): StructuredQueryContext {
        val clauses = parsed.filterClauses
        val excludedTerms = parsed.excludedTerms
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
                    paletteExtractor.trigger(candidates)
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

        return StructuredQueryContext(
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
}
