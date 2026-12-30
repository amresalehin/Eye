package com.amresalehin.emre.gallery.albums

import android.content.Context
import com.amresalehin.emre.ai.client.AiChatMessage
import com.amresalehin.emre.ai.client.AiClient
import com.amresalehin.emre.ai.embeddings.MediaKnowledgeStore
import com.amresalehin.emre.ai.embeddings.OnDeviceReranker
import com.amresalehin.emre.ai.embeddings.QuantizedVector
import com.amresalehin.emre.ai.embeddings.SemanticEmbeddingStore
import com.amresalehin.emre.ai.embeddings.SemanticVectorMath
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
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

enum class AiAlbumStrictness(
    val key: String,
    val label: String,
    val minBlendedScore: Float,
    val minExemplarSimilarity: Float
) {
    STRICT("strict", "Strict", minBlendedScore = 0.56f, minExemplarSimilarity = 0.68f),
    BALANCED("balanced", "Balanced", minBlendedScore = 0.36f, minExemplarSimilarity = 0.56f),
    BROAD("broad", "Broad", minBlendedScore = 0.18f, minExemplarSimilarity = 0.44f);

    fun next(): AiAlbumStrictness = when (this) {
        STRICT -> BALANCED
        BALANCED -> BROAD
        BROAD -> STRICT
    }

    companion object {
        fun fromKey(raw: String?): AiAlbumStrictness =
            entries.firstOrNull { it.key.equals(raw?.trim(), ignoreCase = true) } ?: BALANCED
    }
}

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
    val excludeQueries: List<String> = emptyList(),
    val mediaType: MediaTypeFilter = MediaTypeFilter.ALL,
    val favoritesOnly: Boolean = false,
    val usedLlm: Boolean = false,
    val requiresLlmJudge: Boolean = false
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
    val summary: String,
    val usedReranker: Boolean = false,
    val usedLlmJudge: Boolean = false,
    val usedExemplarVectors: Boolean = false
)

internal data class GeoTaggedMedia(
    val item: MediaItem,
    val latitude: Double,
    val longitude: Double,
    val placeName: String,
    val timestampMillis: Long
)

/**
 * High-accuracy 3-stage hybrid AI Album Creator for Emre:
 *
 * 1. **Stage 1 — Multi-Signal Recall + Rocchio Exemplar Vectors**:
 *    Optional tiny LLM query planner (~300 tokens, zero media sent) + local [SearchEngine]
 *    (CLIP/SigLIP, OCR, EXIF, places, faces) + positive/negative photo exemplar prototype
 *    (`norm(mean(pos) - 0.5 * mean(neg))`) from [SemanticEmbeddingStore].
 * 2. **Stage 2 — On-Device Cross-Encoder Reranking & Confidence Cutoff**:
 *    Scores every candidate's local [MediaKnowledgeStore] / [AiMetadataStore] text card with
 *    [OnDeviceReranker] (zero cloud tokens), subtracts negative-query scores, drops near-duplicates
 *    of previously rejected photos, and applies [AiAlbumStrictness] cutoff to eliminate tail noise.
 * 3. **Stage 3 — Chunked Compact Text-Only LLM Judge (Optional / Logic-Triggered)**:
 *    Only for negation/threshold/nuanced prompts or when explicitly enabled; sends compact 1-line
 *    text cards in batches of 24 (zero image bytes, safe for 4K-8K context windows).
 */
class AiAlbumCreatorEngine(context: Context) {

    private val appContext = context.applicationContext
    private val searchEngine by lazy { SearchEngine(appContext) }
    private val aiClient by lazy { AiClient() }
    private val aiPrefs by lazy { AiPreferencesManager(appContext) }
    private val aiStore by lazy { AiMetadataStore.getInstance(appContext) }
    private val faceStore by lazy { FaceClusterStore.getInstance(appContext) }
    private val locationCache by lazy { PhotoMapLocationCache.getInstance(appContext) }
    private val embeddingStore by lazy { SemanticEmbeddingStore.getInstance(appContext) }
    private val knowledgeStore by lazy { MediaKnowledgeStore.getInstance(appContext) }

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
        }.getOrNull()

        // 2. Spatiotemporal event/trip clusters (GPS <= 35km & time gap <= 36h)
        runCatching {
            PlaceLocationResolver.hydrateFromDisk(appContext)
            val allLocations = locationCache.loadAll()
            if (allLocations.isNotEmpty()) {
                val geoTagged = ArrayList<GeoTaggedMedia>(allLocations.size)
                for ((uri, cached) in allLocations) {
                    val item = mediaByUri[uri] ?: continue
                    val pt = cached.point ?: continue
                    val place = PlaceLocationResolver.getCachedPlaceForPoint(pt.latitude, pt.longitude)
                        ?.trim()
                        ?.takeIf { it.isNotBlank() }
                        ?: continue
                    geoTagged += GeoTaggedMedia(
                        item = item,
                        latitude = pt.latitude,
                        longitude = pt.longitude,
                        placeName = place,
                        timestampMillis = item.effectiveTimestampMillis()
                    )
                }
                val tripClusters = clusterTripEvents(geoTagged)
                    .filter { it.size >= 4 }
                    .sortedByDescending { it.size }
                    .take(6)

                for (cluster in tripClusters) {
                    val title = formatTripClusterTitle(cluster)
                    val key = title.lowercase(Locale.ROOT)
                    if (title.isNotBlank() && seenTitles.add(key)) {
                        suggestions += AiAlbumSuggestion(
                            id = "trip:$key",
                            title = title,
                            reason = "Trip",
                            mediaItems = cluster.map { it.item }
                                .sortedByDescending { it.effectiveTimestampMillis() }
                        )
                    }
                }
            }
        }.getOrNull()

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
        }.getOrNull()

        suggestions.take(maxSuggestions)
    }

    suspend fun curateFromPrompt(
        prompt: String,
        media: List<MediaItem>,
        existingAlbums: List<CustomAlbum>,
        customTagsMap: Map<String, Set<String>>,
        customPeopleMap: Map<String, Set<String>>,
        favourites: Set<String>,
        faceEngineId: String = FaceRecognitionSettings.getActiveEngine(appContext),
        strictness: AiAlbumStrictness = AiAlbumStrictness.BALANCED,
        positiveExemplarUris: Set<String> = emptySet(),
        negativeExemplarUris: Set<String> = emptySet(),
        verifyWithLlm: Boolean = false
    ): AiAlbumCurationResult = withContext(Dispatchers.IO) {
        val cleanPrompt = prompt.trim()
        if ((cleanPrompt.isBlank() && positiveExemplarUris.isEmpty()) || media.isEmpty()) {
            return@withContext AiAlbumCurationResult(
                plan = AiAlbumPlan(
                    albumName = deriveFallbackAlbumTitle(cleanPrompt),
                    queries = emptyList()
                ),
                matchedItems = emptyList(),
                summary = "Enter a description to curate matching photos."
            )
        }

        val plan = if (cleanPrompt.isNotBlank()) {
            buildPlanWithOptionalLlm(cleanPrompt, existingAlbums)
        } else {
            AiAlbumPlan(albumName = "Similar Photos", queries = emptyList(), usedLlm = false)
        }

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
            if (cleanPrompt.isNotBlank() && none { it.equals(cleanPrompt, ignoreCase = true) }) {
                add(cleanPrompt)
            }
        }.take(4)

        // Stage 1A: Local multi-signal SearchEngine recall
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

        val rrfScores = computeRrfScores(rankedLists)

        // Stage 1B: Positive/Negative Photo Exemplar Rocchio Prototype (Immich-style)
        val allVectors = runCatching { embeddingStore.getAllQuantizedVectors() }.getOrDefault(emptyMap())
        val posVectors = positiveExemplarUris.mapNotNull { uri -> allVectors[uri]?.let { SemanticVectorMath.dequantizeInt8(it) } }
        val negVectors = negativeExemplarUris.mapNotNull { uri -> allVectors[uri]?.let { SemanticVectorMath.dequantizeInt8(it) } }
        val prototype = computePrototypeVector(posVectors, negVectors)
        val exemplarScoreByUri = HashMap<String, Float>()
        var usedExemplars = false

        if (prototype != null && allVectors.isNotEmpty()) {
            usedExemplars = true
            val exemplarMatches = ArrayList<Pair<String, Float>>()
            for ((uri, qVec) in allVectors) {
                val item = mediaByUri[uri] ?: continue
                if (uri in negativeExemplarUris) continue
                if (!matchesBasicFilter(item, filter, favourites)) continue
                if (qVec.dim != prototype.size) continue
                val sim = SemanticVectorMath.dotProductFloatQuantized(prototype, qVec)
                if (sim >= strictness.minExemplarSimilarity) {
                    exemplarScoreByUri[uri] = sim
                    exemplarMatches += uri to sim
                }
            }
            if (exemplarMatches.isNotEmpty()) {
                exemplarMatches.sortByDescending { it.second }
                rankedLists += exemplarMatches.take(80).mapNotNull { mediaByUri[it.first] }
            }
        }

        // Collect candidate pool (capped at 120 before Stage 2 rerank)
        val candidatePool = LinkedHashMap<String, MediaItem>()
        for (item in fuseRankedResults(rankedLists)) {
            if (item.uri in negativeExemplarUris) continue
            if (isTooCloseToRejected(item.uri, allVectors, negativeExemplarUris)) continue
            candidatePool[item.uri] = item
            if (candidatePool.size >= MAX_STAGE2_CANDIDATES) break
        }

        if (candidatePool.isEmpty()) {
            return@withContext AiAlbumCurationResult(
                plan = plan,
                matchedItems = emptyList(),
                summary = "No matching items found",
                usedExemplarVectors = usedExemplars
            )
        }

        val candidates = candidatePool.values.toList()

        // Stage 2: On-Device Cross-Encoder Reranker + Strictness Confidence Cutoff
        val allAnalyses = runCatching { aiStore.getAllCompleted() }.getOrDefault(emptyMap())
        val passages = candidates.map { item ->
            buildCandidateTextCard(
                item = item,
                analysis = allAnalyses[item.uri],
                knowledgeDoc = runCatching { knowledgeStore.getDocumentFullText(item.uri) }.getOrNull(),
                tags = customTagsMap[item.uri].orEmpty(),
                people = customPeopleMap[item.uri].orEmpty()
            )
        }

        val rerankScores = if (cleanPrompt.isNotBlank()) {
            runCatching { OnDeviceReranker.scorePassages(appContext, cleanPrompt, passages) }.getOrNull()
        } else {
            null
        }
        val usedReranker = rerankScores != null && rerankScores.size == candidates.size

        // Negative-query penalty (e.g. "without people" -> excludeQueries = ["people"])
        val negativePenalty = FloatArray(candidates.size)
        if (plan.excludeQueries.isNotEmpty()) {
            val negQuery = plan.excludeQueries.joinToString(", ")
            val negScores = runCatching { OnDeviceReranker.scorePassages(appContext, negQuery, passages) }.getOrNull()
            if (negScores != null && negScores.size == candidates.size) {
                for (i in negScores.indices) {
                    negativePenalty[i] = negScores[i]
                }
            }
        }

        val maxRrf = (rrfScores.values.maxOrNull() ?: 1.0).coerceAtLeast(1e-6)
        val scoredCandidates = candidates.mapIndexed { idx, item ->
            val normRrf = ((rrfScores[item.uri] ?: 0.0) / maxRrf).toFloat().coerceIn(0f, 1f)
            val rerank = if (usedReranker) rerankScores!![idx].coerceIn(0f, 1f) else normRrf
            val exemplar = exemplarScoreByUri[item.uri]?.coerceIn(0f, 1f)
            val neg = negativePenalty[idx].coerceIn(0f, 1f)

            val rawBlended = when {
                exemplar != null && usedReranker -> 0.35f * normRrf + 0.35f * rerank + 0.30f * exemplar
                exemplar != null -> 0.45f * normRrf + 0.55f * exemplar
                usedReranker -> 0.45f * normRrf + 0.55f * rerank
                else -> normRrf
            }
            val finalScore = (rawBlended - 0.45f * neg).coerceIn(0f, 1f)
            item to finalScore
        }

        var filteredScored = applyScoreCutoff(
            scoredItems = scoredCandidates,
            strictness = strictness,
            excludedUris = negativeExemplarUris
        )

        // Stage 3: Optional Chunked Compact Text-Only LLM Judge (zero image bytes)
        var usedLlmJudge = false
        val shouldRunJudge = cleanPrompt.isNotBlank() &&
            filteredScored.isNotEmpty() &&
            (verifyWithLlm || plan.requiresLlmJudge || needsLogicVerification(cleanPrompt))

        if (shouldRunJudge) {
            val judgeCandidates = filteredScored.take(MAX_LLM_JUDGE_CANDIDATES)
            val cardByUri = candidates.indices.associate { idx -> candidates[idx].uri to passages[idx] }
            val approvedUris = verifyCandidatesWithLlmJudge(
                prompt = cleanPrompt,
                candidates = judgeCandidates.map { it.first },
                cardByUri = cardByUri
            )
            if (approvedUris != null) {
                usedLlmJudge = true
                filteredScored = judgeCandidates.filter { it.first.uri in approvedUris }
            }
        }

        val finalItems = filteredScored.map { it.first }
        val summary = buildString {
            if (finalItems.isEmpty()) {
                append("No matching items found")
            } else {
                append("${finalItems.size} matched")
                when {
                    usedLlmJudge -> append(" · AI verified")
                    usedReranker && usedExemplars -> append(" · Reranked + Similar")
                    usedReranker -> append(" · Reranked (${strictness.label})")
                    usedExemplars -> append(" · Similar (${strictness.label})")
                    else -> append(" · ${strictness.label}")
                }
            }
        }

        AiAlbumCurationResult(
            plan = plan,
            matchedItems = finalItems,
            summary = summary,
            usedReranker = usedReranker,
            usedLlmJudge = usedLlmJudge,
            usedExemplarVectors = usedExemplars
        )
    }

    /**
     * Re-evaluates all auto-sync smart albums using their saved prompt, positive album exemplars,
     * remembered negative exclusions, and strictness setting.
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
                faceEngineId = faceEngineId,
                strictness = AiAlbumStrictness.fromKey(album.matchStrictness),
                positiveExemplarUris = album.mediaUris,
                negativeExemplarUris = album.excludedUris,
                verifyWithLlm = false
            )
            val newUris = result.matchedItems
                .asSequence()
                .map { it.uri }
                .filter { it !in album.mediaUris && it !in album.excludedUris }
                .toList()
            if (newUris.isNotEmpty()) {
                updates[album.id] = newUris
            }
        }
        updates
    }

    /**
     * Embedding-aware burst deduplication (Facet-style): collapses rapid-fire bursts within 3s
     * AND visually near-identical frames (cosine similarity >= 0.90) within 60s.
     */
    fun deduplicateBurstsSmart(items: List<MediaItem>): List<MediaItem> {
        val vectors = runCatching { embeddingStore.getAllQuantizedVectors() }.getOrDefault(emptyMap())
        return deduplicateBursts(items = items, quantizedVectors = vectors)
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
                usedLlm = false,
                requiresLlmJudge = needsLogicVerification(prompt)
            )
        }

        val existingPaths = existingAlbums.take(40).map { it.fullPath }
        val systemPrompt = buildString {
            appendLine("You curate photo albums for Emre, a local Android media gallery.")
            appendLine("Given the user's album request, return ONLY a compact JSON object with:")
            appendLine("{")
            appendLine("  \"albumName\": \"Concise Title Case album title (2-4 words)\",")
            appendLine("  \"parentPath\": \"Optional exact fullPath from existingAlbums if it clearly belongs inside one, else empty string\",")
            appendLine("  \"queries\": [\"1 to 3 focused positive gallery search queries (keywords, dates, places, people, visual concepts)\"],")
            appendLine("  \"excludeQueries\": [\"0 to 2 concepts to exclude if the user asked for negation like 'without people' or 'no screenshots'\"],")
            appendLine("  \"mediaType\": \"all | photos | videos\",")
            appendLine("  \"favoritesOnly\": false,")
            appendLine("  \"requiresLlmJudge\": false")
            appendLine("}")
            appendLine("Set requiresLlmJudge=true ONLY if the request has logical conditions, negation, numeric thresholds, or subjective curation.")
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
                usedLlm = false,
                requiresLlmJudge = needsLogicVerification(prompt)
            )
        }

        return parseAiAlbumPlanJson(
            rawResponse = rawResponse,
            fallbackPrompt = prompt,
            existingAlbums = existingAlbums
        )
    }

    /**
     * Stage 3: Sends compact 1-line text metadata cards in chunks of 24 (~1K tokens/batch,
     * zero image bytes) to Ask Emre and returns the approved URI set, or null if unavailable.
     */
    private suspend fun verifyCandidatesWithLlmJudge(
        prompt: String,
        candidates: List<MediaItem>,
        cardByUri: Map<String, String>
    ): Set<String>? {
        val config = runCatching {
            aiPrefs.currentConfigFor(AiFeatureSlot.ASK_EMRE)
        }.getOrNull() ?: return null
        if (!isConfigCallable(config)) return null

        val approvedUris = LinkedHashSet<String>()
        var anyBatchSucceeded = false
        val systemPrompt =
            "You are a strict photo album curator. Given the user's album rule and a numbered list " +
                "of candidate media metadata cards, return ONLY a JSON object {\"keep\": [0, 2, ...]} " +
                "containing the exact integer indices that genuinely satisfy ALL parts of the rule " +
                "(including negations and thresholds). Exclude uncertain or off-topic items."

        val batches = candidates.chunked(LLM_JUDGE_BATCH_SIZE)
        for (batch in batches) {
            val userPayload = buildString {
                appendLine("Album rule: $prompt")
                appendLine("Candidates:")
                batch.forEachIndexed { localIdx, item ->
                    val card = cardByUri[item.uri].orEmpty().take(MAX_CARD_CHARS)
                    appendLine("$localIdx | $card")
                }
            }
            val raw = withTimeoutOrNull(20_000L) {
                runCatching {
                    aiClient.streamChat(
                        config = config,
                        messages = listOf(AiChatMessage(role = "user", content = userPayload)),
                        systemPrompt = systemPrompt,
                        temperature = 0.0,
                        maxTokens = 256,
                        onDelta = {}
                    ).getOrNull()
                }.getOrNull()
            } ?: continue

            val keptIndices = parseLlmJudgeApprovedIds(raw, maxIndex = batch.lastIndex) ?: continue
            anyBatchSucceeded = true
            for (idx in keptIndices) {
                approvedUris.add(batch[idx].uri)
            }
        }
        return if (anyBatchSucceeded) approvedUris else null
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

    private fun matchesBasicFilter(
        item: MediaItem,
        filter: SearchFilterState,
        favourites: Set<String>
    ): Boolean {
        val typeOk = when (filter.mediaType) {
            MediaTypeFilter.ALL -> true
            MediaTypeFilter.PHOTOS -> !item.isVideo
            MediaTypeFilter.VIDEOS -> item.isVideo
            MediaTypeFilter.GIFS -> item.mimeType.equals("image/gif", ignoreCase = true) ||
                item.name.endsWith(".gif", ignoreCase = true)
        }
        val favOk = !filter.favoritesOnly || item.uri in favourites
        return typeOk && favOk
    }

    private fun isTooCloseToRejected(
        uri: String,
        vectors: Map<String, QuantizedVector>,
        rejectedUris: Set<String>
    ): Boolean {
        if (rejectedUris.isEmpty()) return false
        val target = vectors[uri] ?: return false
        for (negUri in rejectedUris) {
            val negVec = vectors[negUri] ?: continue
            if (negVec.dim != target.dim) continue
            if (SemanticVectorMath.dotProductQuantized(target, negVec) >= REJECTED_SIMILARITY_CEILING) {
                return true
            }
        }
        return false
    }

    private fun buildCandidateTextCard(
        item: MediaItem,
        analysis: com.amresalehin.emre.ai.settings.AiMediaAnalysis?,
        knowledgeDoc: String?,
        tags: Set<String>,
        people: Set<String>
    ): String = buildString {
        val ts = item.effectiveTimestampMillis()
        if (ts > 0L) {
            val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
            append(fmt.format(Date(ts)))
            append(" | ")
        }
        append(if (item.isVideo) "video" else "photo")
        if (isScreenshotMedia(item)) append(", screenshot")
        append(" | ")
        append(item.name)
        if (people.isNotEmpty()) {
            append(" | people: ")
            append(people.take(5).joinToString(", "))
        }
        if (tags.isNotEmpty()) {
            append(" | tags: ")
            append(tags.take(6).joinToString(", "))
        }
        if (analysis != null && analysis.isCompleted) {
            if (analysis.title.isNotBlank()) {
                append(" | ")
                append(analysis.title.trim())
            }
            if (analysis.description.isNotBlank()) {
                append(" | ")
                append(analysis.description.trim().take(120))
            }
            if (analysis.tags.isNotEmpty()) {
                append(" | ai-tags: ")
                append(analysis.tags.take(8).joinToString(", "))
            }
        }
        if (!knowledgeDoc.isNullOrBlank()) {
            val compactDoc = knowledgeDoc.replace(Regex("\\s+"), " ").trim().take(140)
            if (compactDoc.isNotBlank()) {
                append(" | ")
                append(compactDoc)
            }
        }
    }

    companion object {
        private const val MAX_STAGE2_CANDIDATES = 120
        private const val MAX_LLM_JUDGE_CANDIDATES = 48
        private const val LLM_JUDGE_BATCH_SIZE = 24
        private const val MAX_CARD_CHARS = 240
        private const val REJECTED_SIMILARITY_CEILING = 0.86f
        private const val BURST_VISUAL_WINDOW_MILLIS = 60_000L
        private const val BURST_VISUAL_SIMILARITY = 0.90f
        private const val TRIP_MAX_GAP_MILLIS = 36L * 60L * 60L * 1000L
        private const val TRIP_MAX_DISTANCE_KM = 35.0

        private val LEADING_FILLER_REGEX = Regex(
            pattern = "^(?:please\\s+)?(?:make|create|build|curate|generate|group|find|collect|put\\s+together)\\s+(?:me\\s+)?(?:an?\\s+)?(?:smart\\s+|ai\\s+)?(?:album|collection)\\s+(?:of|for|with|from|about)\\s+",
            option = RegexOption.IGNORE_CASE
        )
        private val MEDIA_PREFIX_REGEX = Regex(
            pattern = "^(?:all\\s+)?(?:my\\s+)?(?:best\\s+)?(?:photos|pictures|pics|images|videos|shots|memories)\\s+(?:of|from|with|in|at|about)\\s+",
            option = RegexOption.IGNORE_CASE
        )
        private val LOGIC_VERIFICATION_REGEX = Regex(
            pattern = "\\b(?:without|except|exclude|excluding|not\\s+containing|no\\s+people|no\\s+faces|over|under|above|below|more\\s+than|less\\s+than|at\\s+least|unpaid|paid|overdue|solo|alone|only\\s+me|aesthetic|best\\s+shots|blurry)\\b|[₹$€£]\\s*\\d+",
            option = RegexOption.IGNORE_CASE
        )
        private val LOWERCASE_TITLE_WORDS = setOf(
            "a", "an", "and", "as", "at", "by", "for", "from", "in", "of", "on", "or", "the", "to", "with"
        )

        fun needsLogicVerification(prompt: String): Boolean =
            LOGIC_VERIFICATION_REGEX.containsMatchIn(prompt)

        /**
         * Computes an L2-normalized Rocchio prototype vector from positive and negative exemplar
         * embeddings: `norm(mean(positive) - negativeWeight * mean(negative))`.
         */
        fun computePrototypeVector(
            positiveVectors: List<FloatArray>,
            negativeVectors: List<FloatArray>,
            negativeWeight: Float = 0.5f
        ): FloatArray? {
            if (positiveVectors.isEmpty()) return null
            val dim = positiveVectors.first().size
            if (dim == 0) return null
            val validPos = positiveVectors.filter { it.size == dim }
            if (validPos.isEmpty()) return null

            val centroid = FloatArray(dim)
            for (v in validPos) {
                for (i in 0 until dim) centroid[i] += v[i]
            }
            val invPos = 1f / validPos.size.toFloat()
            for (i in 0 until dim) centroid[i] *= invPos

            val validNeg = negativeVectors.filter { it.size == dim }
            if (validNeg.isNotEmpty() && negativeWeight > 0f) {
                val negMean = FloatArray(dim)
                for (v in validNeg) {
                    for (i in 0 until dim) negMean[i] += v[i]
                }
                val invNeg = 1f / validNeg.size.toFloat()
                for (i in 0 until dim) {
                    centroid[i] -= negativeWeight * (negMean[i] * invNeg)
                }
            }

            val normalized = SemanticVectorMath.l2Normalize(centroid)
            return if (normalized.all { it == 0f }) null else normalized
        }

        /**
         * Filters scored candidates by [strictness] and hard-excludes [excludedUris],
         * preserving descending confidence order.
         */
        fun applyScoreCutoff(
            scoredItems: List<Pair<MediaItem, Float>>,
            strictness: AiAlbumStrictness,
            excludedUris: Set<String> = emptySet()
        ): List<Pair<MediaItem, Float>> {
            val eligible = scoredItems
                .filter { it.first.uri !in excludedUris }
                .sortedWith(
                    compareByDescending<Pair<MediaItem, Float>> { it.second }
                        .thenByDescending { it.first.effectiveTimestampMillis() }
                )
            if (eligible.isEmpty()) return emptyList()
            return eligible.filter { it.second >= strictness.minBlendedScore }
        }

        /**
         * Parses the LLM Stage-3 judge JSON response (`{"keep":[0,2,5]}` or `[0,2,5]`).
         */
        fun parseLlmJudgeApprovedIds(rawResponse: String, maxIndex: Int): Set<Int>? {
            if (maxIndex < 0) return emptySet()
            val stripped = rawResponse
                .replace(Regex("```(?:json)?", RegexOption.IGNORE_CASE), "")
                .replace("```", "")
                .trim()

            return runCatching {
                val objStart = stripped.indexOf('{')
                val objEnd = stripped.lastIndexOf('}')
                val arrStart = stripped.indexOf('[')
                val arrEnd = stripped.lastIndexOf(']')
                val arr: JSONArray = when {
                    objStart >= 0 && objEnd > objStart -> {
                        val obj = JSONObject(stripped.substring(objStart, objEnd + 1))
                        obj.optJSONArray("keep") ?: obj.optJSONArray("ids") ?: return null
                    }
                    arrStart >= 0 && arrEnd > arrStart -> {
                        JSONArray(stripped.substring(arrStart, arrEnd + 1))
                    }
                    else -> return null
                }
                val out = LinkedHashSet<Int>(arr.length())
                for (i in 0 until arr.length()) {
                    val idx = arr.optInt(i, -1)
                    if (idx in 0..maxIndex) out.add(idx)
                }
                out
            }.getOrNull()
        }

        /**
         * LibrePhotos-style spatiotemporal trip clustering: groups geocoded media where
         * consecutive items are within [maxGapMillis] (default 36h) and [maxDistanceKm] (default 35km),
         * keeping multi-day trips that cross month boundaries unified.
         */
        internal fun clusterTripEvents(
            items: List<GeoTaggedMedia>,
            maxGapMillis: Long = TRIP_MAX_GAP_MILLIS,
            maxDistanceKm: Double = TRIP_MAX_DISTANCE_KM
        ): List<List<GeoTaggedMedia>> {
            if (items.isEmpty()) return emptyList()
            val sorted = items.filter { it.timestampMillis > 0L }.sortedBy { it.timestampMillis }
            if (sorted.isEmpty()) return emptyList()

            val clusters = mutableListOf<MutableList<GeoTaggedMedia>>()
            var current = mutableListOf(sorted.first())
            clusters += current

            for (i in 1 until sorted.size) {
                val prev = current.last()
                val next = sorted[i]
                val gap = next.timestampMillis - prev.timestampMillis
                val distKm = haversineKm(prev.latitude, prev.longitude, next.latitude, next.longitude)
                if (gap <= maxGapMillis && distKm <= maxDistanceKm) {
                    current.add(next)
                } else {
                    current = mutableListOf(next)
                    clusters += current
                }
            }
            return clusters
        }

        internal fun formatTripClusterTitle(cluster: List<GeoTaggedMedia>): String {
            if (cluster.isEmpty()) return ""
            val primaryPlace = cluster
                .groupingBy { it.placeName }
                .eachCount()
                .maxByOrNull { it.value }
                ?.key
                .orEmpty()
            if (primaryPlace.isBlank()) return ""

            val startTs = cluster.minOf { it.timestampMillis }
            val endTs = cluster.maxOf { it.timestampMillis }
            val dayFmt = SimpleDateFormat("MMM d", Locale.getDefault())
            val monthYearFmt = SimpleDateFormat("MMM yyyy", Locale.getDefault())
            val startDay = dayFmt.format(Date(startTs))
            val endDay = dayFmt.format(Date(endTs))
            return if (startDay == endDay) {
                "$primaryPlace · ${monthYearFmt.format(Date(startTs))}"
            } else {
                "$primaryPlace · $startDay – $endDay"
            }
        }

        fun haversineKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val r = 6371.0
            val dLat = Math.toRadians(lat2 - lat1)
            val dLon = Math.toRadians(lon2 - lon1)
            val a = sin(dLat / 2.0) * sin(dLat / 2.0) +
                cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
                sin(dLon / 2.0) * sin(dLon / 2.0)
            val c = 2.0 * atan2(sqrt(a), sqrt(1.0 - a))
            return r * c
        }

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
         * AND visually near-identical frames (cosine similarity >= 0.90 within 60s when
         * [quantizedVectors] are supplied) to the highest-resolution frame.
         */
        fun deduplicateBursts(
            items: List<MediaItem>,
            windowMillis: Long = 3_000L,
            quantizedVectors: Map<String, QuantizedVector> = emptyMap()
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
                val dt = if (ts > 0L && clusterLastTs > 0L) abs(ts - clusterLastTs) else Long.MAX_VALUE
                val rapidBurst = sameFolder && sameType && dt <= windowMillis

                val visuallyDuplicate = if (!rapidBurst && sameType && dt <= BURST_VISUAL_WINDOW_MILLIS) {
                    val v1 = quantizedVectors[clusterBest.uri]
                    val v2 = quantizedVectors[candidate.uri]
                    v1 != null && v2 != null && v1.dim == v2.dim &&
                        SemanticVectorMath.dotProductQuantized(v1, v2) >= BURST_VISUAL_SIMILARITY
                } else {
                    false
                }

                if (rapidBurst || visuallyDuplicate) {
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
                    usedLlm = false,
                    requiresLlmJudge = needsLogicVerification(fallbackPrompt)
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

                val excludeArray = obj.optJSONArray("excludeQueries")
                val parsedExcludes = buildList<String> {
                    if (excludeArray != null) {
                        for (i in 0 until excludeArray.length()) {
                            val q = excludeArray.optString(i, "").trim()
                            if (q.isNotBlank() && none { it.equals(q, ignoreCase = true) }) {
                                add(q)
                            }
                        }
                    }
                }

                val mediaType = when (obj.optString("mediaType", "all").trim().lowercase(Locale.ROOT)) {
                    "photos", "photo", "images", "image" -> MediaTypeFilter.PHOTOS
                    "videos", "video" -> MediaTypeFilter.VIDEOS
                    "gifs", "gif" -> MediaTypeFilter.GIFS
                    else -> MediaTypeFilter.ALL
                }
                val favoritesOnly = obj.optBoolean("favoritesOnly", false)
                val requiresJudge = obj.optBoolean("requiresLlmJudge", false) ||
                    parsedExcludes.isNotEmpty() ||
                    needsLogicVerification(fallbackPrompt)

                AiAlbumPlan(
                    albumName = albumName,
                    parentPath = validParent,
                    queries = parsedQueries.take(4),
                    excludeQueries = parsedExcludes.take(2),
                    mediaType = mediaType,
                    favoritesOnly = favoritesOnly,
                    usedLlm = true,
                    requiresLlmJudge = requiresJudge
                )
            }.getOrElse {
                AiAlbumPlan(
                    albumName = deriveFallbackAlbumTitle(fallbackPrompt),
                    queries = listOf(fallbackPrompt.trim()).filter { it.isNotBlank() },
                    usedLlm = false,
                    requiresLlmJudge = needsLogicVerification(fallbackPrompt)
                )
            }
        }

        private fun computeRrfScores(
            rankedLists: List<List<MediaItem>>,
            rrfK: Double = 60.0
        ): LinkedHashMap<String, Double> {
            val scoreByUri = LinkedHashMap<String, Double>()
            for (list in rankedLists) {
                val seenInList = HashSet<String>(list.size * 2)
                var rank = 0
                for (item in list) {
                    if (!seenInList.add(item.uri)) continue
                    val boost = 1.0 / (rrfK + rank + 1.0)
                    scoreByUri[item.uri] = (scoreByUri[item.uri] ?: 0.0) + boost
                    rank++
                }
            }
            return scoreByUri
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
                val seenInList = HashSet<String>(list.size * 2)
                var rank = 0
                for (item in list) {
                    if (!seenInList.add(item.uri)) continue
                    itemByUri.putIfAbsent(item.uri, item)
                    val boost = 1.0 / (rrfK + rank + 1.0)
                    scoreByUri[item.uri] = (scoreByUri[item.uri] ?: 0.0) + boost
                    rank++
                }
            }

            return scoreByUri.entries
                .sortedWith(
                    compareByDescending<Map.Entry<String, Double>> { it.value }
                        .thenByDescending { itemByUri[it.key]?.effectiveTimestampMillis() ?: 0L }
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
