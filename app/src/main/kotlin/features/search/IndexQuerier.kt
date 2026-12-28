package com.amresalehin.emre.search

import android.content.Context
import com.amresalehin.emre.core.catalog.CustomAlbum
import com.amresalehin.emre.core.catalog.MediaColorPaletteStore
import com.amresalehin.emre.core.catalog.MediaNoteStore
import com.amresalehin.emre.gallery.map.CustomPlaceStore
import com.amresalehin.emre.gallery.map.PhotoMapLocationCache
import com.amresalehin.emre.ai.settings.AiMediaAnalysis
import com.amresalehin.emre.ai.settings.AiMetadataStore
import com.amresalehin.emre.ai.ocr.TesseractOcr
import com.amresalehin.emre.ai.embeddings.ClipOnnxEngine
import com.amresalehin.emre.ai.embeddings.MediaKnowledgeEmbedder
import com.amresalehin.emre.ai.embeddings.MediaKnowledgeStore
import com.amresalehin.emre.ai.embeddings.SemanticModelProfile
import com.amresalehin.emre.ai.embeddings.SemanticEmbeddingStore
import com.amresalehin.emre.ai.embeddings.SemanticIndexingSettings
import com.amresalehin.emre.ai.embeddings.SemanticModelManager
import com.amresalehin.emre.metadata.UnifiedMetadataStore
import com.amresalehin.emre.people.data.FaceClusterStore
import com.amresalehin.emre.people.data.PersonSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.util.Locale

internal data class ParallelSearchIndexResult(
    val allowFuzzy: Boolean,
    val activeSemanticProfile: SemanticModelProfile,
    val aiQueryMatches: Map<String, AiMediaAnalysis>,
    val ocrMatchUris: Set<String>,
    val semanticScoresByUri: Map<String, Float>,
    val knowledgeScoresByUri: Map<String, Float>,
    val facePersonMatchUris: Set<String>,
    val noteMatchUris: Set<String>,
    val colorMatchScores: Map<String, Float>,
    val customPlaceMatchUris: Set<String>,
    val exifFtsMatchUris: Set<String>,
    val cachedPlaceMatchUris: Set<String>,
    val coreMatchScores: Map<String, Int>,
    val customTagMatchUris: Set<String>,
    val customPeopleMatchUris: Set<String>,
    val customMetadataMatchUris: Set<String>,
    val exactAlbumMatchUris: Set<String>,
    val fuzzyAlbumMatchUris: Set<String>,
    val customAlbumMatchUris: Set<String>
) {
    val colorMatchUris: Set<String> get() = colorMatchScores.keys
}

/**
 * Executes all 8 independent local search indexes concurrently alongside O(unique folders)
 * lexical scoring and precomputed album/tag/people match sets.
 */
internal class SearchIndexQuerier(
    private val context: Context,
    private val paletteExtractor: BackgroundColorPaletteExtractor,
    private val metadataIndexer: BackgroundMetadataIndexer,
    private val faceStoreProvider: () -> FaceClusterStore,
    private val locationCacheProvider: () -> PhotoMapLocationCache,
    private val aiStoreProvider: () -> AiMetadataStore,
    private val semanticStoreProvider: () -> SemanticEmbeddingStore,
    private val knowledgeStoreProvider: () -> MediaKnowledgeStore
) {
    private val faceStore get() = faceStoreProvider()
    private val locationCache get() = locationCacheProvider()
    private val aiStore get() = aiStoreProvider()
    private val semanticStore get() = semanticStoreProvider()
    private val knowledgeStore get() = knowledgeStoreProvider()

    suspend fun queryAll(
        snapshot: LibrarySearchSnapshot,
        freeText: String,
        semanticQuery: String,
        filter: SearchFilterState,
        now: Long,
        customAlbums: List<CustomAlbum>,
        customTagsMap: Map<String, Set<String>>,
        customPeopleMap: Map<String, Set<String>>,
        favourites: Set<String>,
        visibleNamedPeople: List<PersonSummary>,
        faceEngineId: String,
        includeHeavyEnrichment: Boolean,
        searchSettings: SearchSettings
    ): ParallelSearchIndexResult {
        val mediaLookup = snapshot.nonTrashByUri
        val allowFuzzy = includeHeavyEnrichment && searchSettings.fuzzyMatchingEnabled
        val freeTextLower = freeText.lowercase(Locale.ROOT)
        fun matchesTextQuery(candidate: String, queryText: String): Boolean {
            if (candidate.contains(queryText, ignoreCase = true)) return true
            return allowFuzzy && FuzzySearchMatcher.matches(candidate, queryText)
        }

        // MediaStore supplies core metadata; Kotlin evaluates filename, folder, and
        // user-defined labels against the cached snapshot. All 8 independent index lookups
        // (AI, OCR, Visual Semantic, Knowledge, Faces, Notes, Colors, Custom Places) run in parallel.
        data class QueryIndexHits(
            val ai: Map<String, AiMediaAnalysis>,
            val ocr: Set<String>,
            val semantic: Map<String, Float>,
            val knowledge: Map<String, Float>,
            val facePersonUris: Set<String>,
            val noteUris: Set<String>,
            val colorScores: Map<String, Float>,
            val customPlaceUris: Set<String>,
            val exifFtsUris: Set<String>
        )
        val activeSemanticProfile = SemanticIndexingSettings.getSelectedProfile(context)
        val preFilteredVectorCandidateUris: Set<String>? = if (
            includeHeavyEnrichment &&
            (searchSettings.includeVisualSemantic || searchSettings.includeKnowledgeSemantic || searchSettings.includeAudioTranscripts) &&
            (freeText.isNotBlank() || semanticQuery.isNotBlank())
        ) {
            var seq = snapshot.nonTrashMedia.asSequence()
            seq = when (filter.mediaType) {
                MediaTypeFilter.ALL -> seq
                MediaTypeFilter.PHOTOS -> seq.filterNot { it.isVideo || isSearchGif(it) }
                MediaTypeFilter.VIDEOS -> seq.filter { it.isVideo }
                MediaTypeFilter.GIFS -> seq.filter { isSearchGif(it) }
            }
            if (filter.favoritesOnly) {
                seq = seq.filter { it.uri in favourites }
            }
            seq = when (val time = filter.timeRange) {
                is TimeRangeFilter.AllTime -> seq
                is TimeRangeFilter.Last30Days -> {
                    val thirtyDaysAgo = now - 30L * 24 * 60 * 60 * 1000L
                    seq.filter { searchItemTimestamp(it) >= thirtyDaysAgo }
                }
                is TimeRangeFilter.Last90Days -> {
                    val ninetyDaysAgo = now - 90L * 24 * 60 * 60 * 1000L
                    seq.filter { searchItemTimestamp(it) >= ninetyDaysAgo }
                }
                is TimeRangeFilter.Custom -> seq.filter {
                    val t = searchItemTimestamp(it)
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
        val freeTextColorKey: String? = if (!searchSettings.includeColors || freeText.isBlank()) null else {
            MediaColorPaletteStore.normalizeColorKey(freeText)
        }
        val indexHits = if (freeText.isBlank() && semanticQuery.isBlank()) {
            QueryIndexHits(
                ai = emptyMap(),
                ocr = emptySet(),
                semantic = emptyMap(),
                knowledge = emptyMap(),
                facePersonUris = emptySet(),
                noteUris = emptySet(),
                colorScores = emptyMap(),
                customPlaceUris = emptySet(),
                exifFtsUris = emptySet()
            )
        } else {
            coroutineScope {
                val ai = async(Dispatchers.IO) {
                    if (!searchSettings.includeAiMetadata || freeText.isBlank()) emptyMap()
                    else runCatchingNonCancellation {
                        aiStore.searchCompleted(freeText, allowFuzzy = allowFuzzy)
                    }.onFailure { e ->
                        runCatching { android.util.Log.w(SEARCH_ENGINE_TAG, "AI search failed: ${e.message}", e) }
                    }.getOrDefault(emptyMap())
                }
                val ocr = async(Dispatchers.IO) {
                    if (!searchSettings.includeOcrText || freeText.isBlank()) emptySet()
                    else runCatchingNonCancellation {
                        TesseractOcr.searchCachedResults(context, freeText, allowFuzzy = allowFuzzy)
                    }.onFailure { e ->
                        runCatching { android.util.Log.w(SEARCH_ENGINE_TAG, "OCR search failed: ${e.message}", e) }
                    }.getOrDefault(emptySet())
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
                                        ext in com.amresalehin.emre.ai.speech.SpeechToTextEngine.SUPPORTED_AUDIO_EXTENSIONS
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
                val facePeople = async(Dispatchers.IO) {
                    if (!searchSettings.includePeopleAndFaces || freeText.isBlank()) emptySet()
                    else runCatchingNonCancellation {
                        val eligibleFaceUris = if (searchSettings.includeVideoFaces) {
                            snapshot.allNonTrashUris
                        } else {
                            snapshot.visiblePhotoUris
                        }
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
                val notes = async(Dispatchers.IO) {
                    if (!searchSettings.includeNotes || freeText.isBlank()) emptySet()
                    else runCatchingNonCancellation {
                        MediaNoteStore.getInstance(context).searchUris(freeText)
                    }.getOrDefault(emptySet())
                }
                val colors = async(Dispatchers.IO) {
                    if (freeTextColorKey == null) emptyMap()
                    else runCatchingNonCancellation {
                        val store = MediaColorPaletteStore.getInstance(context)
                        if (includeHeavyEnrichment) {
                            paletteExtractor.trigger(snapshot.nonTrashMedia)
                        }
                        store.getRankedUrisForColor(freeTextColorKey)
                    }.getOrDefault(emptyMap())
                }
                val customPlaces = async(Dispatchers.IO) {
                    if (!searchSettings.includePlaces || freeText.isBlank()) emptySet()
                    else {
                        val matchedCustomPlaces = CustomPlaceStore.getInstance(context).searchByName(freeText)
                        if (matchedCustomPlaces.isEmpty()) emptySet()
                        else runCatchingNonCancellation {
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
                val exifFts = async(Dispatchers.IO) {
                    if (!searchSettings.includeExifMetadata || freeText.isBlank()) emptySet()
                    else runCatchingNonCancellation {
                        val store = UnifiedMetadataStore.getInstance(context)
                        if (includeHeavyEnrichment) {
                            metadataIndexer.trigger(snapshot.nonTrashMedia)
                        }
                        store.searchFts(freeText)
                    }.onFailure { e ->
                        runCatching { android.util.Log.w(SEARCH_ENGINE_TAG, "EXIF FTS search failed: ${e.message}", e) }
                    }.getOrDefault(emptySet())
                }
                QueryIndexHits(
                    ai = ai.await(),
                    ocr = ocr.await(),
                    semantic = semantic.await(),
                    knowledge = knowledge.await(),
                    facePersonUris = facePeople.await(),
                    noteUris = notes.await(),
                    colorScores = colors.await(),
                    customPlaceUris = customPlaces.await(),
                    exifFtsUris = exifFts.await()
                )
            }
        }
        currentCoroutineContext().ensureActive()

        val aiQueryMatches = indexHits.ai
        val ocrMatchUris = indexHits.ocr
        val semanticScoresByUri = indexHits.semantic
        val knowledgeScoresByUri = indexHits.knowledge
        val facePersonMatchUris = indexHits.facePersonUris
        val noteMatchUris = indexHits.noteUris
        val colorMatchScores = indexHits.colorScores
        val colorMatchUris: Set<String> = colorMatchScores.keys
        val customPlaceMatchUris = indexHits.customPlaceUris
        val exifFtsMatchUris = indexHits.exifFtsUris

        // O(unique folders) + zero-allocation lowerNames filename scoring with cooperative cancellation
        val coreMatchScores: Map<String, Int> = if (!searchSettings.includeFilenameAndFolder || freeText.isBlank()) {
            emptyMap()
        } else {
            val runFuzzy = allowFuzzy && freeTextLower.length > 3
            val folderScoreByIdx = IntArray(snapshot.folders.size) { idx ->
                val pLower = snapshot.folders[idx].pathLower
                if (pLower.contains(freeTextLower)) {
                    30
                } else if (runFuzzy) {
                    val f = FuzzySearchMatcher.score(pLower, freeTextLower)
                    if (f > 0) (f * 24) / 100 else 0
                } else {
                    0
                }
            }
            val out = HashMap<String, Int>()
            val nonTrashList = snapshot.nonTrashMedia
            val lowerNames = snapshot.lowerNames
            val pathIndices = snapshot.pathIndices
            for (i in nonTrashList.indices) {
                if ((i and 511) == 0) currentCoroutineContext().ensureActive()
                val name = lowerNames[i]
                var score = when {
                    name.startsWith(freeTextLower) -> 100
                    name.contains(freeTextLower) -> 60
                    runFuzzy -> {
                        val f = FuzzySearchMatcher.score(name, freeTextLower)
                        if (f > 0) (f * 45) / 100 else 0
                    }
                    else -> 0
                }
                val pIdx = pathIndices[i]
                if (pIdx >= 0) score += folderScoreByIdx[pIdx]
                if (score > 0) out[nonTrashList[i].uri] = score
            }
            out
        }

        val customTagMatchUris = HashSet<String>()
        val customPeopleMatchUris = HashSet<String>()
        val customMetadataMatchUris = if (freeText.isBlank()) emptySet() else {
            val out = HashSet<String>()
            if (searchSettings.includeAlbumsAndTags) {
                for ((uri, values) in customTagsMap) {
                    if (values.any { matchesTextQuery(it, freeText) }) {
                        customTagMatchUris.add(uri)
                        out.add(uri)
                    }
                }
            }
            if (searchSettings.includePeopleAndFaces) {
                for ((uri, values) in customPeopleMap) {
                    if (values.any { matchesTextQuery(it, freeText) }) {
                        customPeopleMatchUris.add(uri)
                        out.add(uri)
                    }
                }
            }
            out
        }
        val cachedPlaceMatchUris: Set<String> = if (!searchSettings.includePlaces || freeText.isBlank()) {
            emptySet()
        } else {
            val out = HashSet<String>()
            PlaceLocationResolver.searchCachedPlaces(freeText).values.forEach { out.addAll(it) }
            out
        }
        val exactAlbumMatchUris = HashSet<String>()
        val fuzzyAlbumMatchUris = HashSet<String>()
        val customAlbumMatchUris: Set<String> = if (!searchSettings.includeAlbumsAndTags || freeText.isBlank()) {
            emptySet()
        } else {
            val out = HashSet<String>()
            for (album in customAlbums) {
                if (album.name.contains(freeText, ignoreCase = true)) {
                    exactAlbumMatchUris.addAll(album.mediaUris)
                    out.addAll(album.mediaUris)
                } else if (allowFuzzy && FuzzySearchMatcher.matches(album.name, freeText)) {
                    fuzzyAlbumMatchUris.addAll(album.mediaUris)
                    out.addAll(album.mediaUris)
                }
            }
            out
        }

        return ParallelSearchIndexResult(
            allowFuzzy = allowFuzzy,
            activeSemanticProfile = activeSemanticProfile,
            aiQueryMatches = aiQueryMatches,
            ocrMatchUris = ocrMatchUris,
            semanticScoresByUri = semanticScoresByUri,
            knowledgeScoresByUri = knowledgeScoresByUri,
            facePersonMatchUris = facePersonMatchUris,
            noteMatchUris = noteMatchUris,
            colorMatchScores = colorMatchScores,
            customPlaceMatchUris = customPlaceMatchUris,
            exifFtsMatchUris = exifFtsMatchUris,
            cachedPlaceMatchUris = cachedPlaceMatchUris,
            coreMatchScores = coreMatchScores,
            customTagMatchUris = customTagMatchUris,
            customPeopleMatchUris = customPeopleMatchUris,
            customMetadataMatchUris = customMetadataMatchUris,
            exactAlbumMatchUris = exactAlbumMatchUris,
            fuzzyAlbumMatchUris = fuzzyAlbumMatchUris,
            customAlbumMatchUris = customAlbumMatchUris
        )
    }
}
