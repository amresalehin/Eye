package com.amresalehin.emregallery.search

import android.content.Context
import android.net.Uri
import com.amresalehin.emregallery.core.catalog.CustomAlbum
import com.amresalehin.emregallery.core.catalog.MediaColorPaletteStore
import com.amresalehin.emregallery.core.catalog.MediaItem
import com.amresalehin.emregallery.core.catalog.MediaNoteStore
import com.amresalehin.emregallery.gallery.map.CustomPlaceStore
import com.amresalehin.emregallery.gallery.map.PhotoMapLocationCache
import com.amresalehin.emregallery.intelligence.ask.AiMediaAnalysis
import com.amresalehin.emregallery.intelligence.ask.AiMetadataStore
import com.amresalehin.emregallery.intelligence.ocr.TesseractOcr
import com.amresalehin.emregallery.people.data.FaceClusterStore
import com.amresalehin.emregallery.people.data.FaceRecognitionSettings
import com.amresalehin.emregallery.people.data.PersonMediaIndex
import com.amresalehin.emregallery.people.data.PersonSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Computes fast, cooperatively-cancellable live suggestions for State B while typing.
 */
internal class SearchSuggestionEngine(
    private val context: Context,
    private val snapshotCache: LibrarySnapshotCache,
    private val operatorSuggestions: SearchOperatorSuggestionProvider,
    private val faceStoreProvider: () -> FaceClusterStore,
    private val locationCacheProvider: () -> PhotoMapLocationCache,
    private val aiStoreProvider: () -> AiMetadataStore
) {
    private val faceStore get() = faceStoreProvider()
    private val locationCache get() = locationCacheProvider()
    private val aiStore get() = aiStoreProvider()

    private data class LiveSuggestionIndexHits(
        val people: List<PersonSummary>,
        val relationMatches: List<PersonSummary>,
        val factMatches: List<PersonSummary>,
        val ocrUris: Set<String>,
        val aiMatches: Map<String, AiMediaAnalysis>,
        val noteUris: Set<String>
    )

    /**
     * Computes live suggestions (State B) while actively typing.
     * Returns rich per-category matches (grouped in the UI with section dividers and "See all").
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
        val parsed = SearchQueryParser.parse(q)
        val completion = SearchQueryParser.inspectCompletion(query)
        val effectiveQuery = if (parsed.hasStructuredOperators) parsed.freeTextQuery else q

        // When typing a structured operator value (e.g. `year:`, `month: m`, `year:2026, tag: bo`),
        // prioritize fast, real-library contextual operator suggestions without noisy raw-query FTS hits.
        if (completion != null && completion.hasColon) {
            val personSummaries = if (completion.canonicalKey == SearchOperatorKey.PERSON) {
                runCatching {
                    faceStore.loadVisiblePeopleCached(faceEngineId)
                        .filter { it.allowSearch }
                }.getOrDefault(emptyList())
            } else {
                emptyList()
            }
            val operatorSuggestions = operatorSuggestions.buildOperatorSuggestions(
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
                operatorSuggestions.buildOperatorKeySuggestions(completion).take(6)
            )
        }

        if (effectiveQuery.isBlank()) {
            return@withContext suggestions
        }

        val snapshot = snapshotCache.getOrBuild(media, mediaByUri)
        val nonTrashMedia = snapshot.nonTrashMedia
        val mediaLookup = snapshot.nonTrashByUri
        val effectiveLower = effectiveQuery.lowercase(Locale.ROOT)
        currentCoroutineContext().ensureActive()

        // All independent local indexes run concurrently in one coroutineScope.
        val liveIndexHits = coroutineScope {
            val people = async { runCatchingNonCancellation {
                faceStore.loadVisiblePeopleCached(faceEngineId)
                    .filter { it.allowSearch }
            }.getOrDefault(emptyList()) }
            val relations = async { runCatchingNonCancellation {
                faceStore.findPeopleByRelationQuery(effectiveQuery, faceEngineId)
            }.getOrDefault(emptyList()) }
            val facts = async { runCatchingNonCancellation {
                faceStore.findPeopleByFactOrAlias(effectiveQuery, faceEngineId)
            }.getOrDefault(emptyList()) }
            val ocr = async { runCatchingNonCancellation {
                TesseractOcr.searchCachedResults(context, effectiveQuery, limit = 10, allowFuzzy = false)
            }.getOrDefault(emptySet()) }
            val ai = async { runCatchingNonCancellation {
                aiStore.searchCompleted(effectiveQuery, limit = 16, allowFuzzy = false)
            }.getOrDefault(emptyMap()) }
            val notes = async { runCatchingNonCancellation {
                MediaNoteStore.getInstance(context).searchUris(effectiveQuery)
            }.getOrDefault(emptySet()) }
            LiveSuggestionIndexHits(
                people = people.await(),
                relationMatches = relations.await(),
                factMatches = facts.await(),
                ocrUris = ocr.await(),
                aiMatches = ai.await(),
                noteUris = notes.await()
            )
        }
        currentCoroutineContext().ensureActive()

        // 0. Instant color filter suggestions when query matches a named color (e.g. "red", "blue", "yel")
        if (effectiveLower.length >= 2) {
            val normalizedColor = MediaColorPaletteStore.normalizeColorKey(effectiveLower)
            val matchedColors = MediaColorPaletteStore.NAMED_COLORS.filter { color ->
                color.key == normalizedColor ||
                    color.key.startsWith(effectiveLower) ||
                    color.label.lowercase(Locale.ROOT).startsWith(effectiveLower)
            }.take(3)
            for (color in matchedColors) {
                suggestions.add(
                    SearchSuggestion(
                        id = "color_filter_${color.key}",
                        type = SuggestionType.OPERATOR,
                        title = "${color.label} photos",
                        subtitle = "Filter by ${color.label.lowercase(Locale.ROOT)} color",
                        targetQuery = color.label,
                        targetFilter = SearchFilterState(selectedColor = color.key)
                    )
                )
            }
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
            .take(8)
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

        // 2. Matching People. Match by name, relationship graph ("my sister", "wife", "me"), and saved facts/aliases.
        val scoredByPersonId = LinkedHashMap<String, Pair<PersonSummary, Int>>()
        for (person in liveIndexHits.people) {
            if (person.displayName.isBlank()) continue
            val nameScore = FuzzySearchMatcher.score(person.displayName, effectiveQuery)
            if (nameScore > 0) scoredByPersonId[person.id] = person to nameScore
        }
        for (person in liveIndexHits.relationMatches) {
            val prev = scoredByPersonId[person.id]?.second ?: 0
            if (95 > prev) scoredByPersonId[person.id] = person to 95
        }
        for (person in liveIndexHits.factMatches) {
            val prev = scoredByPersonId[person.id]?.second ?: 0
            if (85 > prev) scoredByPersonId[person.id] = person to 85
        }
        val nameMatchedPeople = scoredByPersonId.values.toList()
        val matchingPeople = if (nameMatchedPeople.isEmpty()) {
            emptyList()
        } else {
            val visiblePhotoUris = snapshot.visiblePhotoUris
            val availablePhotoUris = snapshot.visiblePhotoUriSet
            val personMediaIndex = runCatchingNonCancellation {
                faceStore.personMediaIndex(faceEngineId, visiblePhotoUris)
            }.getOrDefault(emptyMap())
            val minimumGroupFaces = FaceRecognitionSettings.minGroupFaces(context, faceEngineId)
            nameMatchedPeople.mapNotNull { (person, nameScore) ->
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
            ).map { it.first }.take(12)
        }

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
                    personEngineId = person.engineId.ifBlank { faceEngineId },
                    targetQuery = person.displayName,
                    targetFilter = SearchFilterState(selectedPersonId = person.id)
                )
            )
        }

        // Custom people suggestions fill remaining person slots (up to 12 total).
        if (matchingPeople.size < 12 && customPeopleMap.isNotEmpty()) {
            val peopleUris = customPeopleMap.keys.filter { mediaLookup[it]?.isVideo == false }
            val peopleNames = customPeopleMap.values.asSequence().flatten()
            val remainingSlots = (12 - suggestions.count { it.type == SuggestionType.PERSON }).coerceAtLeast(0)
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

        // 3. Matching Places across BOTH user-defined Custom Places (by ID) and reverse-geocoded places.
        PlaceLocationResolver.hydrateFromDisk(context)
        var placeSuggestionCount = 0
        val suggestedCustomIds = HashSet<String>()
        val suggestedGeoKeys = HashSet<String>()
        val matchedCustomPlaces = CustomPlaceStore.getInstance(context).searchByName(effectiveQuery)
        if (matchedCustomPlaces.isNotEmpty()) {
            val allLocs = runCatchingNonCancellation { locationCache.loadAll() }.getOrDefault(emptyMap())
            for (cp in matchedCustomPlaces) {
                if (placeSuggestionCount >= 12) break
                if (!suggestedCustomIds.add(cp.id)) continue
                val items = allLocs.entries.mapNotNull { (uri, cached) ->
                    val pt = cached.point ?: return@mapNotNull null
                    if (cp.contains(pt.latitude, pt.longitude)) mediaLookup[uri] else null
                }
                suggestions.add(
                    SearchSuggestion(
                        id = "custom_place_${cp.id}",
                        type = SuggestionType.PLACE,
                        title = cp.name,
                        subtitle = "${items.size} ${if (items.size == 1) "item" else "items"} · Custom place",
                        thumbnailUri = items.firstOrNull()?.uri,
                        targetQuery = cp.name,
                        targetFilter = SearchFilterState(selectedPlace = cp.name, selectedCustomPlaceId = cp.id)
                    )
                )
                placeSuggestionCount++
            }
        }
        val matchingPlaces = PlaceLocationResolver.searchCachedPlaces(effectiveQuery)
        for ((placeName, uris) in matchingPlaces.entries) {
            if (placeSuggestionCount >= 12) break
            if (!suggestedGeoKeys.add(placeName.lowercase(Locale.ROOT))) continue
            val items = uris.mapNotNull(mediaLookup::get)
            if (items.isEmpty()) continue
            suggestions.add(
                SearchSuggestion(
                    id = "place_$placeName",
                    type = SuggestionType.PLACE,
                    title = placeName,
                    subtitle = "${items.size} ${if (items.size == 1) "item" else "items"} · Location",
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
            .take(8)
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

        // 4b. Matching Device Folders in O(unique folders) using cached snapshot
        val folderScores = IntArray(snapshot.folders.size)
        val scoredFolders = ArrayList<Pair<CachedFolderBucket, Int>>()
        for (idx in snapshot.folders.indices) {
            val bucket = snapshot.folders[idx]
            val s = maxOf(
                FuzzySearchMatcher.score(bucket.name, effectiveQuery),
                FuzzySearchMatcher.score(bucket.path, effectiveQuery)
            )
            folderScores[idx] = s
            if (s > 0 && bucket.count > 0) {
                scoredFolders.add(bucket to s)
            }
        }
        scoredFolders.sortWith(
            compareByDescending<Pair<CachedFolderBucket, Int>> { it.second }
                .thenByDescending { it.first.count }
        )
        for ((bucket, _) in scoredFolders.take(8)) {
            suggestions.add(
                SearchSuggestion(
                    id = "folder_${bucket.path}",
                    type = SuggestionType.ALBUM,
                    title = bucket.name,
                    subtitle = "${bucket.count} items · Folder",
                    thumbnailUri = bucket.firstUri,
                    targetQuery = bucket.name,
                    targetFilter = SearchFilterState(selectedAlbumId = "folder:${bucket.path}")
                )
            )
        }

        // 5. Matching files: 2-pass cooperatively-cancellable top-12 selection (no full-library sort,
        // no per-item lowercase() allocations, and O(unique folders) path scoring).
        val maxFileSuggestions = 12
        val topFiles = ArrayList<Pair<MediaItem, Int>>(maxFileSuggestions + 1)
        val matchedFileIndices = HashSet<Int>(maxFileSuggestions * 2)
        fun offerTopFile(item: MediaItem, score: Int) {
            if (score <= 0) return
            if (topFiles.size < maxFileSuggestions) {
                topFiles.add(item to score)
                if (topFiles.size == maxFileSuggestions) {
                    topFiles.sortByDescending { it.second }
                }
            } else if (score > topFiles.last().second) {
                topFiles[topFiles.lastIndex] = item to score
                var pos = topFiles.lastIndex
                while (pos > 0 && topFiles[pos].second > topFiles[pos - 1].second) {
                    val tmp = topFiles[pos]
                    topFiles[pos] = topFiles[pos - 1]
                    topFiles[pos - 1] = tmp
                    pos--
                }
            }
        }

        val lowerNames = snapshot.lowerNames
        val pathIndices = snapshot.pathIndices
        // Pass 1: Fast exact/prefix/substring match on pre-lowercased names + pre-scored folders
        for (i in nonTrashMedia.indices) {
            if ((i and 511) == 0) currentCoroutineContext().ensureActive()
            val nameLower = lowerNames[i]
            val pIdx = pathIndices[i]
            val pathScore = if (pIdx >= 0) folderScores[pIdx] else 0
            val nameScore = when {
                nameLower == effectiveLower -> 100
                nameLower.startsWith(effectiveLower) -> 92
                nameLower.contains(effectiveLower) -> 80
                else -> 0
            }
            val combined = maxOf(nameScore, pathScore)
            if (combined > 0) {
                matchedFileIndices.add(i)
                offerTopFile(nonTrashMedia[i], combined)
            }
        }
        // Pass 2: Fuzzy fallback only when Pass 1 has < 12 hits and query is long enough for edit distance
        if (topFiles.size < maxFileSuggestions && effectiveLower.length >= 4) {
            for (i in nonTrashMedia.indices) {
                if ((i and 255) == 0) currentCoroutineContext().ensureActive()
                if (i in matchedFileIndices) continue
                val fuzzy = FuzzySearchMatcher.score(lowerNames[i], effectiveLower)
                if (fuzzy > 0) {
                    offerTopFile(nonTrashMedia[i], fuzzy)
                }
            }
        }
        if (topFiles.size > 1) {
            topFiles.sortByDescending { it.second }
        }
        for ((file, _) in topFiles) {
            val dateStr = formatSearchItemDate(file)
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
        if (customTagsMap.isNotEmpty()) {
            val tagUris = customTagsMap.keys
            val tagNames = customTagsMap.values.asSequence().flatten()
            val matchingTags = tagNames.distinct()
                .mapNotNull { tag ->
                    val s = FuzzySearchMatcher.score(tag, effectiveQuery)
                    if (s > 0) tag to s else null
                }
                .sortedByDescending { it.second }
                .map { it.first }
                .take(12)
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
        }

        // 7. Matching Documents from the OCR full-text index — read snippets concurrently.
        val ocrItems = liveIndexHits.ocrUris.mapNotNull(mediaLookup::get)
        val ocrItemUris = HashSet<String>(ocrItems.size * 2)
        if (ocrItems.isNotEmpty()) {
            val ocrSuggestions = coroutineScope {
                ocrItems.map { item ->
                    async {
                        val ocrText = runCatchingNonCancellation {
                            TesseractOcr.readCachedResult(context, Uri.parse(item.uri)).orEmpty()
                        }.getOrDefault("")
                        val snippet = (ocrText.lineSequence().firstOrNull { it.contains(effectiveQuery, ignoreCase = true) }
                            ?: ocrText.lineSequence().firstOrNull { FuzzySearchMatcher.matches(it, effectiveQuery) })
                            ?.trim()
                            ?.take(40)
                        SearchSuggestion(
                            id = "ocr_${item.id}",
                            type = SuggestionType.DOCUMENT,
                            title = item.name,
                            subtitle = snippet ?: "Text found in image",
                            thumbnailUri = item.uri,
                            targetQuery = q
                        )
                    }
                }.awaitAll()
            }
            for (item in ocrItems) ocrItemUris.add(item.uri)
            suggestions.addAll(ocrSuggestions)
        }

        // 7b. Matching Notes from MediaNoteStore (up to 6 items not already shown via OCR)
        if (liveIndexHits.noteUris.isNotEmpty()) {
            var noteCount = 0
            for (uri in liveIndexHits.noteUris) {
                if (noteCount >= 6) break
                if (uri in ocrItemUris) continue
                val item = mediaLookup[uri] ?: continue
                suggestions.add(
                    SearchSuggestion(
                        id = "note_${item.id}",
                        type = SuggestionType.DOCUMENT,
                        title = item.name,
                        subtitle = "Note match · ${item.relativePath.substringAfterLast('/').ifBlank { "Library" }}",
                        thumbnailUri = item.uri,
                        targetQuery = q
                    )
                )
                noteCount++
            }
        }

        // 8. Matching AI-enriched media titles. Fetch matching analyses in SQLite
        // instead of materializing the complete AI metadata table on every keystroke.
        val aiMatches = liveIndexHits.aiMatches
        if (aiMatches.isNotEmpty()) {
            var aiTitleCount = 0
            for ((uri, analysis) in aiMatches) {
                if (aiTitleCount >= 10) break
                val item = mediaLookup[uri] ?: continue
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
}
