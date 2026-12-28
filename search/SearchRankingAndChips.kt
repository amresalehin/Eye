package com.amresalehin.emregallery.search

import android.content.Context
import com.amresalehin.emregallery.core.catalog.CustomAlbum
import com.amresalehin.emregallery.core.catalog.MediaItem
import com.amresalehin.emregallery.gallery.map.CustomPlaceStore
import com.amresalehin.emregallery.gallery.map.PhotoMapLocationCache
import com.amresalehin.emregallery.intelligence.ask.AiMediaAnalysis
import java.util.Locale
import com.amresalehin.emregallery.gallery.map.CustomMapPlace

/**
 * Scoring, similarity normalization, and dynamic entity chip extraction for search results.
 */
internal object SearchRankingAndChips {

    fun normalizeSemanticSimilarity(
        sim: Float,
        minSim: Float,
        maxExpectedSim: Float
    ): Float {
        if (!sim.isFinite()) return 0f
        val span = (maxExpectedSim - minSim).coerceAtLeast(0.05f)
        return ((sim - minSim) / span).coerceIn(0f, 1f)
    }

    fun computeMatchScore(
        item: MediaItem,
        query: String,
        customTagsMap: Map<String, Set<String>>,
        customPeopleMap: Map<String, Set<String>>,
        aiAnalysis: AiMediaAnalysis? = null,
        ocrMatched: Boolean = false,
        facePersonMatched: Boolean = false,
        searchSettings: SearchSettings = SearchSettings(),
        allowFuzzy: Boolean = true,
        exactAlbumMatchUris: Set<String> = emptySet(),
        fuzzyAlbumMatchUris: Set<String> = emptySet()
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

        // Custom album (precomputed O(1) URI membership sets)
        if (searchSettings.includeAlbumsAndTags) {
            if (item.uri in exactAlbumMatchUris) score += 50
            else if (item.uri in fuzzyAlbumMatchUris) score += 34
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
            val tokens = q.split(SEARCH_WHITESPACE_REGEX).filter { it.length >= 3 }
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

    fun extractDynamicChips(
        context: Context,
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
}
