package com.amresalehin.emre.gallery.albums

import android.content.Context
import com.amresalehin.emre.ai.client.AiChatMessage
import com.amresalehin.emre.ai.client.AiClient
import com.amresalehin.emre.ai.settings.AiMetadataStore
import com.amresalehin.emre.core.catalog.CustomAlbum
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.core.preferences.AiConfig
import com.amresalehin.emre.core.preferences.AiFeatureSlot
import com.amresalehin.emre.core.preferences.AiPreferencesManager
import com.amresalehin.emre.gallery.map.PhotoMapLocationCache
import com.amresalehin.emre.people.data.FaceClusterStore
import com.amresalehin.emre.people.data.FaceRecognitionSettings
import com.amresalehin.emre.search.MediaTypeFilter
import com.amresalehin.emre.search.PlaceLocationResolver
import com.amresalehin.emre.search.SearchEngine
import com.amresalehin.emre.search.SearchFilterState
import com.amresalehin.emre.search.SearchSortMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

data class AiAlbumSuggestion(
    val id: String,
    val title: String,
    val reason: String,
    val mediaItems: List<MediaItem>
) {
    val itemCount: Int get() = mediaItems.size
    val previewItems: List<MediaItem> get() = mediaItems.take(4)
}

data class AiAlbumPlan(
    val albumName: String,
    val parentPath: String = "",
    val queries: List<String>,
    val mediaType: MediaTypeFilter = MediaTypeFilter.ALL,
    val favoritesOnly: Boolean = false,
    val usedLlm: Boolean = false
)

data class AiAlbumRefineOptions(
    val mediaType: MediaTypeFilter = MediaTypeFilter.ALL,
    val excludeScreenshots: Boolean = false,
    val deduplicateBursts: Boolean = false,
    val favoritesOnly: Boolean = false,
    val chronologicalSort: Boolean = false
)

data class AiAlbumCurationResult(
    val plan: AiAlbumPlan,
    val matchedItems: List<MediaItem>,
    val summary: String
)

/**
 * Curates smart, reviewable albums from natural-language prompts or already-indexed library
 * signals (AI Vision collections, geocoded place/month trips, and named face clusters), and
 * supports Shots-Studio-style Magic Wand re-matching and quality refinement (screenshot
 * exclusion, burst deduplication, and chronological sorting).
 */
class AiAlbumCreatorEngine(context: Context) {

    private val appContext = context.applicationContext
    private val searchEngine by lazy { SearchEngine(appContext) }
    private val aiClient by lazy { AiClient() }
    private val aiPrefs by lazy { AiPreferencesManager(appContext) }
    private val aiStore by lazy { AiMetadataStore.getInstance(appContext) }
    private val faceStore by lazy { FaceClusterStore.getInstance(appContext) }
    private val locationCache by lazy { PhotoMapLocationCache.getInstance(appContext) }

    suspend fun discoverSuggestions(
        media: List<MediaItem>,
        existingAlbums: List<CustomAlbum>,
        faceEngineId: String = FaceRecognitionSettings.getActiveEngine(appContext),
        maxSuggestions: Int = 12
    ): List<AiAlbumSuggestion> = withContext(Dispatchers.IO) {
        if (media.isEmpty()) return@withContext emptyList()

        val mediaByUri = HashMap<String, MediaItem>(media.size * 2)
        media.forEach { mediaByUri[it.uri] = it }
        val allowedUris = mediaByUri.keys
        val existingNamesLower = existingAlbums
            .mapTo(HashSet(existingAlbums.size * 2)) { it.name.trim().lowercase(Locale.ROOT) }
        val seenTitles = HashSet<String>(existingNamesLower)
        val suggestions = mutableListOf<AiAlbumSuggestion>()

        // 1. AI Vision suggested collections (already analyzed photos)
        runCatching {
            aiStore.getCollectionSummaries(allowedUris)
                .filter { it.count >= 2 }
                .sortedByDescending { it.count }
                .forEach { summary ->
                    val cleanTitle = summary.name.trim()
                    val key = cleanTitle.lowercase(Locale.ROOT)
                    if (cleanTitle.isNotBlank() && seenTitles.add(key)) {
                        val items = summary.mediaUris
                            .mapNotNull { mediaByUri[it] }
                            .sortedByDescending { it.effectiveTimestampMillis() }
                        if (items.size >= 2) {
                            suggestions += AiAlbumSuggestion(
                                id = "ai_col:$key",
                                title = cleanTitle,
                                reason = "AI collection",
                                mediaItems = items
                            )
                        }
                    }
                }
        }

        // 2. Place + Month trip clusters from cached geocoded locations
        runCatching {
            PlaceLocationResolver.hydrateFromDisk(appContext)
            val allLocations = locationCache.loadAll()
            if (allLocations.isNotEmpty()) {
                val monthFmt = SimpleDateFormat("MMM yyyy", Locale.getDefault())
                val buckets = LinkedHashMap<String, MutableList<MediaItem>>()
                for ((uri, cached) in allLocations) {
                    val item = mediaByUri[uri] ?: continue
                    val pt = cached.point ?: continue
                    val place = PlaceLocationResolver.getCachedPlaceForPoint(pt.latitude, pt.longitude)
                        ?.trim()
                        ?.takeIf { it.isNotBlank() }
                        ?: continue
                    val ts = item.effectiveTimestampMillis()
                    val monthLabel = if (ts > 0L) monthFmt.format(Date(ts)) else ""
                    val title = if (monthLabel.isNotBlank()) "$place · $monthLabel" else place
                    buckets.getOrPut(title) { mutableListOf() }.add(item)
                }
                buckets.entries
                    .filter { it.value.size >= 4 }
                    .sortedByDescending { it.value.size }
                    .take(6)
                    .forEach { (title, items) ->
                        val key = title.lowercase(Locale.ROOT)
                        if (seenTitles.add(key)) {
                            suggestions += AiAlbumSuggestion(
                                id = "place:$key",
                                title = title,
                                reason = "Place",
                                mediaItems = items.sortedByDescending { it.effectiveTimestampMillis() }
                            )
                        }
                    }
            }
        }

        // 3. Named People highlights
        runCatching {
            val people = faceStore.loadVisiblePeopleCached(engineId = faceEngineId)
                .filter { it.isNamed && !it.isHidden && it.displayName.isNotBlank() && it.faceCount >= 4 }
                .sortedByDescending { it.faceCount }
                .take(6)
            for (person in people) {
                val cleanName = person.displayName.trim()
                val key = cleanName.lowercase(Locale.ROOT)
                if (!seenTitles.add(key)) continue
                val uris = faceStore.mediaUrisForPerson(person.id)
                val items = uris.mapNotNull { mediaByUri[it] }
                    .sortedByDescending { it.effectiveTimestampMillis() }
                if (items.size >= 4) {
                    suggestions += AiAlbumSuggestion(
                        id = "person:${person.id}",
                        title = cleanName,
                        reason = "Person",
                        mediaItems = items
                    )
                }
            }
        }

        suggestions.take(maxSuggestions)
    }

    suspend fun curateFromPrompt(
        prompt: String,
        media: List<MediaItem>,
        existingAlbums: List<CustomAlbum>,
        customTagsMap: Map<String, Set<String>>,
        customPeopleMap: Map<String, Set<String>>,
        favourites: Set<String>,
        faceEngineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ): AiAlbumCurationResult = withContext(Dispatchers.IO) {
        val cleanPrompt = prompt.trim()
        if (cleanPrompt.isBlank() || media.isEmpty()) {
            return@withContext AiAlbumCurationResult(
                plan = AiAlbumPlan(
                    albumName = deriveFallbackAlbumTitle(cleanPrompt),
                    queries = emptyList()
                ),
                matchedItems = emptyList(),
                summary = "Enter a description to curate matching photos."
            )
        }

        val plan = buildPlanWithOptionalLlm(cleanPrompt, existingAlbums)
        val mediaByUri = HashMap<String, MediaItem>(media.size * 2)
        media.forEach { mediaByUri[it.uri] = it }

        val filter = SearchFilterState(
            mediaType = plan.mediaType,
            favoritesOnly = plan.favoritesOnly
        )

        val queriesToRun = buildList<String> {
            plan.queries.forEach { q ->
                val trimmed = q.trim()
                if (trimmed.isNotBlank() && none { it.equals(trimmed, ignoreCase = true) }) {
                    add(trimmed)
                }
            }
            if (none { it.equals(cleanPrompt, ignoreCase = true) }) {
                add(cleanPrompt)
            }
        }.take(4)

        val rankedLists = mutableListOf<List<MediaItem>>()
        for (query in queriesToRun) {
            val result = runCatching {
                searchEngine.searchMedia(
                    query = query,
                    media = media,
                    filter = filter,
                    sortMode = SearchSortMode.RELEVANCE,
                    customAlbums = existingAlbums,
                    customTagsMap = customTagsMap,
                    customPeopleMap = customPeopleMap,
                    favourites = favourites,
                    mediaByUri = mediaByUri,
                    faceEngineId = faceEngineId,
                    includeHeavyEnrichment = true
                )
            }.getOrNull()
            if (result != null && result.items.isNotEmpty()) {
                rankedLists += result.items
            }
        }

        val fused = fuseRankedResults(rankedLists)
        val summary = when {
            fused.isEmpty() -> "No matching items found"
            plan.usedLlm -> "${fused.size} matched via AI plan"
            else -> "${fused.size} matched via on-device search"
        }

        AiAlbumCurationResult(
            plan = plan,
            matchedItems = fused,
            summary = summary
        )
    }

    /**
     * Re-evaluates all auto-sync smart albums against the current library and returns
     * newly discovered URIs per album ID (without duplicating URIs already in each album).
     */
    suspend fun findNewMatchesForAutoSyncAlbums(
        media: List<MediaItem>,
        albums: List<CustomAlbum>,
        customTagsMap: Map<String, Set<String>>,
        customPeopleMap: Map<String, Set<String>>,
        favourites: Set<String>,
        faceEngineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ): Map<String, List<String>> = withContext(Dispatchers.IO) {
        val smartAlbums = albums.filter { it.autoSync && it.aiDescription.isNotBlank() }
        if (smartAlbums.isEmpty() || media.isEmpty()) return@withContext emptyMap()

        val updates = LinkedHashMap<String, List<String>>()
        for (album in smartAlbums) {
            val result = curateFromPrompt(
                prompt = album.aiDescription,
                media = media,
                existingAlbums = albums,
                customTagsMap = customTagsMap,
                customPeopleMap = customPeopleMap,
                favourites = favourites,
                faceEngineId = faceEngineId
            )
            val newUris = result.matchedItems
                .asSequence()
                .map { it.uri }
                .filter { it !in album.mediaUris }
                .toList()
            if (newUris.isNotEmpty()) {
                updates[album.id] = newUris
            }
        }
        updates
    }

    private suspend fun buildPlanWithOptionalLlm(
        prompt: String,
        existingAlbums: List<CustomAlbum>
    ): AiAlbumPlan {
        val config = runCatching {
            aiPrefs.currentConfigFor(AiFeatureSlot.ASK_EMRE)
        }.getOrNull()

        if (config == null || !isConfigCallable(config)) {
            return AiAlbumPlan(
                albumName = deriveFallbackAlbumTitle(prompt),
                queries = listOf(prompt),
                usedLlm = false
            )
        }

        val existingPaths = existingAlbums.take(40).map { it.fullPath }
        val systemPrompt = buildString {
            appendLine("You curate photo albums for Emre, a local Android media gallery.")
            appendLine("Given the user's album request, return ONLY a compact JSON object with:")
            appendLine("{")
            appendLine("  \"albumName\": \"Concise Title Case album title (2-4 words)\",")
            appendLine("  \"parentPath\": \"Optional exact fullPath from existingAlbums if it clearly belongs inside one, else empty string\",")
            appendLine("  \"queries\": [\"1 to 3 focused gallery search queries (keywords, dates, places, people, visual concepts)\"],")
            appendLine("  \"mediaType\": \"all | photos | videos\",")
            appendLine("  \"favoritesOnly\": false")
            appendLine("}")
            appendLine("Keep queries concise so semantic CLIP, OCR, EXIF, place, and face search all match accurately.")
        }

        val userPayload = buildString {
            appendLine("Request: $prompt")
            if (existingPaths.isNotEmpty()) {
                appendLine("Existing albums: ${existingPaths.joinToString(", ")}")
            }
        }

        val rawResponse = withTimeoutOrNull(18_000L) {
            runCatching {
                aiClient.streamChat(
                    config = config,
                    messages = listOf(AiChatMessage(role = "user", content = userPayload)),
                    systemPrompt = systemPrompt,
                    temperature = 0.2,
                    maxTokens = 512,
                    onDelta = {}
                ).getOrNull()
            }.getOrNull()
        }

        if (rawResponse.isNullOrBlank()) {
            return AiAlbumPlan(
                albumName = deriveFallbackAlbumTitle(prompt),
                queries = listOf(prompt),
                usedLlm = false
            )
        }

        return parseAiAlbumPlanJson(
            rawResponse = rawResponse,
            fallbackPrompt = prompt,
            existingAlbums = existingAlbums
        )
    }

    private fun isConfigCallable(config: AiConfig): Boolean {
        if (!config.enabled || config.baseUrl.isBlank() || config.modelId.isBlank()) return false
        if (config.apiKey.isNotBlank()) return true
        return runCatching {
            val uri = URI(config.baseUrl.trim())
            val host = uri.host.orEmpty().lowercase(Locale.ROOT)
            uri.port == 11434 ||
                host == "localhost" ||
                host == "127.0.0.1" ||
                host == "::1" ||
                host.startsWith("10.") ||
                host.startsWith("192.168.") ||
                host.endsWith(".local")
        }.getOrDefault(false)
    }

    companion object {
        private val LEADING_FILLER_REGEX = Regex(
            pattern = "^(?:please\\s+)?(?:make|create|build|curate|generate|group|find|collect|put\\s+together)\\s+(?:me\\s+)?(?:an?\\s+)?(?:smart\\s+|ai\\s+)?(?:album|collection)\\s+(?:of|for|with|from|about)\\s+",
            option = RegexOption.IGNORE_CASE
        )
        private val MEDIA_PREFIX_REGEX = Regex(
            pattern = "^(?:all\\s+)?(?:my\\s+)?(?:best\\s+)?(?:photos|pictures|pics|images|videos|shots|memories)\\s+(?:of|from|with|in|at|about)\\s+",
            option = RegexOption.IGNORE_CASE
        )
        private val LOWERCASE_TITLE_WORDS = setOf(
            "a", "an", "and", "as", "at", "by", "for", "from", "in", "of", "on", "or", "the", "to", "with"
        )

        fun isScreenshotMedia(item: MediaItem): Boolean {
            val pathLower = item.relativePath.lowercase(Locale.ROOT)
            val nameLower = item.name.lowercase(Locale.ROOT)
            return pathLower.contains("screenshot") ||
                pathLower.contains("screen_shot") ||
                nameLower.startsWith("screenshot") ||
                nameLower.startsWith("screen_shot") ||
                nameLower.startsWith("screenrecord")
        }

        /**
         * Collapses rapid-fire bursts (same folder, same media type, within [windowMillis])
         * to the highest-resolution / largest-file frame while preserving original relative order.
         */
        fun deduplicateBursts(
            items: List<MediaItem>,
            windowMillis: Long = 3_000L
        ): List<MediaItem> {
            if (items.size <= 1) return items
            val indexByUri = HashMap<String, Int>(items.size * 2)
            items.forEachIndexed { idx, item -> indexByUri[item.uri] = idx }

            val byTime = items.sortedBy { it.effectiveTimestampMillis() }
            val winners = HashSet<String>(items.size)
            var clusterBest = byTime.first()
            var clusterLastTs = clusterBest.effectiveTimestampMillis()

            for (i in 1 until byTime.size) {
                val candidate = byTime[i]
                val ts = candidate.effectiveTimestampMillis()
                val sameFolder = candidate.relativePath.equals(clusterBest.relativePath, ignoreCase = true)
                val sameType = candidate.isVideo == clusterBest.isVideo
                val closeInTime = ts > 0L && clusterLastTs > 0L && abs(ts - clusterLastTs) <= windowMillis

                if (sameFolder && sameType && closeInTime) {
                    if (candidate.qualityScore() > clusterBest.qualityScore()) {
                        clusterBest = candidate
                    }
                    clusterLastTs = ts
                } else {
                    winners.add(clusterBest.uri)
                    clusterBest = candidate
                    clusterLastTs = ts
                }
            }
            winners.add(clusterBest.uri)

            return items.filter { it.uri in winners }
                .sortedBy { indexByUri[it.uri] ?: Int.MAX_VALUE }
        }

        fun applyRefinements(
            items: List<MediaItem>,
            options: AiAlbumRefineOptions,
            favourites: Set<String>
        ): List<MediaItem> {
            var filtered = items.filter { item ->
                val matchesType = when (options.mediaType) {
                    MediaTypeFilter.ALL -> true
                    MediaTypeFilter.PHOTOS -> !item.isVideo
                    MediaTypeFilter.VIDEOS -> item.isVideo
                    MediaTypeFilter.GIFS -> item.mimeType.equals("image/gif", ignoreCase = true) ||
                        item.name.endsWith(".gif", ignoreCase = true)
                }
                val matchesScreenshot = !options.excludeScreenshots || !isScreenshotMedia(item)
                val matchesFavourite = !options.favoritesOnly || item.uri in favourites
                matchesType && matchesScreenshot && matchesFavourite
            }
            if (options.deduplicateBursts) {
                filtered = deduplicateBursts(filtered)
            }
            if (options.chronologicalSort) {
                filtered = filtered.sortedByDescending { it.effectiveTimestampMillis() }
            }
            return filtered
        }

        fun deriveFallbackAlbumTitle(rawPrompt: String): String {
            var cleaned = rawPrompt.trim()
                .replace(Regex("\\s+"), " ")
                .trimEnd('.', '!', '?')
            if (cleaned.isBlank()) return "Smart Album"
            cleaned = cleaned.replace(LEADING_FILLER_REGEX, "").trim()
            cleaned = cleaned.replace(MEDIA_PREFIX_REGEX, "").trim()
            if (cleaned.isBlank()) cleaned = rawPrompt.trim()

            val words = cleaned.split(" ").filter { it.isNotBlank() }.take(6)
            return words.mapIndexed { index, word ->
                val lower = word.lowercase(Locale.ROOT)
                when {
                    word.length >= 2 && word.all { it.isUpperCase() || it.isDigit() } -> word
                    index > 0 && lower in LOWERCASE_TITLE_WORDS -> lower
                    else -> lower.replaceFirstChar { ch ->
                        if (ch.isLowerCase()) ch.titlecase(Locale.ROOT) else ch.toString()
                    }
                }
            }.joinToString(" ").ifBlank { "Smart Album" }
        }

        fun parseAiAlbumPlanJson(
            rawResponse: String,
            fallbackPrompt: String,
            existingAlbums: List<CustomAlbum>
        ): AiAlbumPlan {
            val jsonSlice = extractJsonObject(rawResponse)
                ?: return AiAlbumPlan(
                    albumName = deriveFallbackAlbumTitle(fallbackPrompt),
                    queries = listOf(fallbackPrompt.trim()).filter { it.isNotBlank() },
                    usedLlm = false
                )

            return runCatching {
                val obj = JSONObject(jsonSlice)
                val albumName = obj.optString("albumName", "")
                    .trim()
                    .ifBlank { deriveFallbackAlbumTitle(fallbackPrompt) }

                val requestedParent = obj.optString("parentPath", "").trim()
                val validParent = if (requestedParent.isNotBlank()) {
                    existingAlbums.firstOrNull {
                        it.fullPath.equals(requestedParent, ignoreCase = true) ||
                            it.name.equals(requestedParent, ignoreCase = true)
                    }?.fullPath.orEmpty()
                } else {
                    ""
                }

                val queriesArray = obj.optJSONArray("queries")
                val parsedQueries = buildList<String> {
                    if (queriesArray != null) {
                        for (i in 0 until queriesArray.length()) {
                            val q = queriesArray.optString(i, "").trim()
                            if (q.isNotBlank() && none { it.equals(q, ignoreCase = true) }) {
                                add(q)
                            }
                        }
                    }
                }.ifEmpty { listOf(fallbackPrompt.trim()).filter { it.isNotBlank() } }

                val mediaType = when (obj.optString("mediaType", "all").trim().lowercase(Locale.ROOT)) {
                    "photos", "photo", "images", "image" -> MediaTypeFilter.PHOTOS
                    "videos", "video" -> MediaTypeFilter.VIDEOS
                    "gifs", "gif" -> MediaTypeFilter.GIFS
                    else -> MediaTypeFilter.ALL
                }
                val favoritesOnly = obj.optBoolean("favoritesOnly", false)

                AiAlbumPlan(
                    albumName = albumName,
                    parentPath = validParent,
                    queries = parsedQueries.take(4),
                    mediaType = mediaType,
                    favoritesOnly = favoritesOnly,
                    usedLlm = true
                )
            }.getOrElse {
                AiAlbumPlan(
                    albumName = deriveFallbackAlbumTitle(fallbackPrompt),
                    queries = listOf(fallbackPrompt.trim()).filter { it.isNotBlank() },
                    usedLlm = false
                )
            }
        }

        fun fuseRankedResults(
            rankedLists: List<List<MediaItem>>,
            rrfK: Double = 60.0
        ): List<MediaItem> {
            if (rankedLists.isEmpty()) return emptyList()
            if (rankedLists.size == 1) return rankedLists.first().distinctBy { it.uri }

            val scoreByUri = LinkedHashMap<String, Double>()
            val itemByUri = HashMap<String, MediaItem>()
            for (list in rankedLists) {
                val matchCountByUri = HashMap<String, Int>()
            for (list in rankedLists) {
                val seenInList = HashSet<String>(list.size * 2)
                var rank = 0
                for (item in list) {
                    if (!seenInList.add(item.uri)) continue
                    itemByUri.putIfAbsent(item.uri, item)
                    matchCountByUri[item.uri] = (matchCountByUri[item.uri] ?: 0) + 1
                    val boost = 1.0 / (rrfK + rank + 1.0)
                    scoreByUri[item.uri] = (scoreByUri[item.uri] ?: 0.0) + boost
                    rank++
                }
            }

            return scoreByUri.entries
                .sortedWith(
                    compareByDescending<Map.Entry<String, Double>> { matchCountByUri[it.key] ?: 0 }
                        // Query overlap is stronger evidence than an item's rank in just one query.
                        // Within the same overlap tier, prefer recent media before using RRF as a
                        // final relevance tie-breaker because rank positions across queries differ.
                        .thenByDescending { itemByUri[it.key]?.effectiveTimestampMillis() ?: 0L }
                        .thenByDescending { it.value }
                )
                .mapNotNull { itemByUri[it.key] }
        }

        private fun extractJsonObject(raw: String): String? {
            val stripped = raw
                .replace(Regex("```(?:json)?", RegexOption.IGNORE_CASE), "")
                .replace("```", "")
                .trim()
            val start = stripped.indexOf('{')
            val end = stripped.lastIndexOf('}')
            if (start < 0 || end <= start) return null
            return stripped.substring(start, end + 1)
        }

        private fun MediaItem.qualityScore(): Long {
            val pixels = width.toLong().coerceAtLeast(0L) * height.toLong().coerceAtLeast(0L)
            return pixels * 1024L + sizeBytes.coerceAtLeast(0L)
        }

        private fun MediaItem.effectiveTimestampMillis(): Long =
            when {
                dateTakenMillis > 0L -> dateTakenMillis
                dateAddedSeconds > 0L -> dateAddedSeconds * 1000L
                else -> dateModifiedSeconds * 1000L
            }
    }
}
