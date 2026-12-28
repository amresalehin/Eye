package com.amresalehin.emre.search

import android.content.Context
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.core.catalog.RandomSortOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Handles post-ranking result sorting, limit application, match-category badge attribution,
 * and OCR preview snippet loading.
 */
internal class SearchResultPostProcessor(
    private val context: Context
) {
    fun sortAndLimit(
        matchedList: List<MediaItem>,
        parsedQuery: ParsedSearchQuery,
        sortMode: SearchSortMode?,
        sortOrder: String,
        hasRankingQuery: Boolean,
        hasColorRanking: Boolean,
        semanticScoresByUri: Map<String, Float>,
        knowledgeScoresByUri: Map<String, Float>,
        searchSettings: SearchSettings
    ): List<MediaItem> {
        // Apply inline `sort:` modifier if specified, otherwise fall back to sortMode / sortOrder.
        val inlineSort = parsedQuery.sortOverride?.lowercase(Locale.ROOT)
        val sortedList = if (inlineSort != null) {
            when (inlineSort) {
                "oldest", "date_asc", "date_taken_asc" ->
                    matchedList.sortedWith(compareBy<MediaItem>({ searchItemTimestamp(it) }, { it.id }))
                "newest", "date_desc", "date_taken_desc" ->
                    matchedList.sortedWith(compareByDescending<MediaItem> { searchItemTimestamp(it) }.thenBy { it.id })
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
                SearchSortMode.NEWEST_FIRST -> matchedList.sortedByDescending { searchItemTimestamp(it) }
                SearchSortMode.OLDEST_FIRST -> matchedList.sortedBy { searchItemTimestamp(it) }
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

        return finalList
    }

    fun buildMatchCategories(
        finalList: List<MediaItem>,
        parsedQuery: ParsedSearchQuery,
        filter: SearchFilterState,
        indexResult: ParallelSearchIndexResult,
        includeHeavyEnrichment: Boolean,
        searchSettings: SearchSettings
    ): Map<String, Set<SearchMatchCategory>> {
        val coreMatchScores = indexResult.coreMatchScores
        val customAlbumMatchUris = indexResult.customAlbumMatchUris
        val ocrMatchUris = indexResult.ocrMatchUris
        val aiQueryMatches = indexResult.aiQueryMatches
        val customTagMatchUris = indexResult.customTagMatchUris
        val semanticScoresByUri = indexResult.semanticScoresByUri
        val knowledgeScoresByUri = indexResult.knowledgeScoresByUri
        val facePersonMatchUris = indexResult.facePersonMatchUris
        val customPeopleMatchUris = indexResult.customPeopleMatchUris
        val cachedPlaceMatchUris = indexResult.cachedPlaceMatchUris
        val customPlaceMatchUris = indexResult.customPlaceMatchUris
        val noteMatchUris = indexResult.noteMatchUris
        val colorMatchUris = indexResult.colorMatchUris
        val exifFtsMatchUris = indexResult.exifFtsMatchUris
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
        val hasExifClause = parsedQuery.filterClauses.any {
            !it.negated && it.key in setOf(
                SearchOperatorKey.CAMERA,
                SearchOperatorKey.MAKE,
                SearchOperatorKey.MODEL,
                SearchOperatorKey.LENS,
                SearchOperatorKey.ISO,
                SearchOperatorKey.APERTURE,
                SearchOperatorKey.SHUTTER,
                SearchOperatorKey.FOCAL,
                SearchOperatorKey.FLASH,
                SearchOperatorKey.SOFTWARE,
                SearchOperatorKey.AUTHOR,
                SearchOperatorKey.COPYRIGHT,
                SearchOperatorKey.KEYWORD,
                SearchOperatorKey.CODEC,
                SearchOperatorKey.HDR,
                SearchOperatorKey.AUDIOCODEC,
                SearchOperatorKey.METADATA
            )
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
                uri in customTagMatchUris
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
                uri in customPeopleMatchUris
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
            if (hasExifClause || uri in exifFtsMatchUris) {
                cats.add(SearchMatchCategory.EXIF_METADATA)
            }
            if (cats.isNotEmpty()) {
                outCats[uri] = cats
            }
        }
        }

        return matchCategoriesByUri
    }

    suspend fun loadMatchSnippets(
        finalList: List<MediaItem>,
        freeText: String,
        ocrMatchUris: Set<String>,
        exifFtsMatchUris: Set<String>,
        includeHeavyEnrichment: Boolean,
        @Suppress("UNUSED_PARAMETER")
        searchSettings: SearchSettings
    ): Map<String, String> {
        if (!includeHeavyEnrichment || freeText.isBlank()) return emptyMap()

        val merged = LinkedHashMap<String, String>()

        if (ocrMatchUris.isNotEmpty()) {
            val matchedOcrResultUris = finalList
                .asSequence()
                .map { it.uri }
                .filter { it in ocrMatchUris }
                .toList()
            if (matchedOcrResultUris.isNotEmpty()) {
                val ocrSnippets = withContext(Dispatchers.IO) {
                    runCatchingNonCancellation {
                        val index = com.amresalehin.emre.ai.ocr.OcrSearchIndex.get(context)
                        val matchedSet = matchedOcrResultUris.toHashSet()
                        val out = LinkedHashMap<String, String>(matchedOcrResultUris.size)
                        index.searchSnippets(freeText).forEach { (uri, snippet) ->
                            if (uri in matchedSet && snippet.isNotBlank()) {
                                out[uri] = snippet
                            }
                        }
                        val missing = matchedOcrResultUris.filter { it !in out }
                        if (missing.isNotEmpty()) {
                            out.putAll(index.searchSnippetsForUris(freeText, missing))
                        }
                        out
                    }.getOrDefault(emptyMap())
                }
                merged.putAll(ocrSnippets)
            }
        }

        if (exifFtsMatchUris.isNotEmpty()) {
            val matchedExifUris = finalList
                .asSequence()
                .map { it.uri }
                .filter { it in exifFtsMatchUris && it !in merged }
                .take(150)
                .toList()
            if (matchedExifUris.isNotEmpty()) {
                val exifSnippets = withContext(Dispatchers.IO) {
                    runCatchingNonCancellation {
                        val store = com.amresalehin.emre.metadata.UnifiedMetadataStore.getInstance(context)
                        val metas = store.getBatch(matchedExifUris)
                        val out = LinkedHashMap<String, String>(metas.size)
                        for (uri in matchedExifUris) {
                            val meta = metas[uri] ?: continue
                            val snippet = com.amresalehin.emre.metadata.UnifiedMetadataStore
                                .buildMetadataMatchSnippet(meta, freeText)
                            if (!snippet.isNullOrBlank()) {
                                out[uri] = snippet
                            }
                        }
                        out
                    }.getOrDefault(emptyMap())
                }
                merged.putAll(exifSnippets)
            }
        }

        return merged
    }
}
