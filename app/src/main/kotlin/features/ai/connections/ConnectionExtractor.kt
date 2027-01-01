package com.amresalehin.emre.ai.connections

import android.content.Context
import com.amresalehin.emre.ai.embeddings.MediaKnowledgeStore
import com.amresalehin.emre.ai.embeddings.OnDeviceReranker
import com.amresalehin.emre.ai.embeddings.SemanticIndexingSettings
import com.amresalehin.emre.ai.embeddings.SemanticModelProfile
import com.amresalehin.emre.core.preferences.EmreLimitsConfig
import com.amresalehin.emre.core.preferences.EmreLimitsStore
import com.amresalehin.emre.notes.KnowledgeUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File

/**
 * LLM-only Knowledge Graph extraction facade. Delegates prompt/JSON parsing to
 * [ConnectionExtractionParser], Three-Graph span grounding & mutual-kNN pruning to
 * [ConnectionGraphVerifier], and 3-tier entity resolution to [ConnectionEntityDeduplicator].
 */
object KnowledgeGraphExtractor {

    private const val RERANKER_BORDERLINE_MARGIN = 0.08f
    private const val RERANKER_MIN_EDGE_SCORE = 0.42f

    fun buildExtractionPrompt(sourceText: String, maxTriples: Int = 12): String =
        ConnectionExtractionParser.buildExtractionPrompt(sourceText, maxTriples)

    fun buildSecondBrainPrompt(
        sourceText: String,
        brainMap: String,
        instructions: String = GraphPromptSlot.TRIPLE_EXTRACTION.defaultUserInstructions
    ): String = ConnectionExtractionParser.buildSecondBrainPrompt(sourceText, brainMap, instructions)

    fun buildActiveBrainMap(
        context: Context,
        sourceUri: String,
        sourceText: String,
        maxEntries: Int = 36
    ): String = ConnectionExtractionParser.buildActiveBrainMap(context, sourceUri, sourceText, maxEntries)

    fun splitIntoChunks(text: String, chunkSize: Int = 6000, overlap: Int = 400): List<String> =
        ConnectionExtractionParser.splitIntoChunks(text, chunkSize, overlap)

    fun parseLlmJson(rawResponse: String): List<ExtractedTriple> =
        ConnectionExtractionParser.parseLlmJson(rawResponse)

    fun parseEmergentGraphJson(rawResponse: String): EmergentGraphOps =
        ConnectionExtractionParser.parseEmergentGraphJson(rawResponse)

    fun parseSecondBrainJson(rawResponse: String): SecondBrainSynthesis =
        ConnectionExtractionParser.parseSecondBrainJson(rawResponse)

    fun normalizeFreeformPredicate(raw: String): String =
        ConnectionExtractionParser.normalizeFreeformPredicate(raw)

    fun inferStructuralRelationType(predicate: String): GraphRelationType =
        ConnectionExtractionParser.inferStructuralRelationType(predicate)

    fun extractHeuristicTriples(
        docTitle: String,
        sourceText: String,
        maxConcepts: Int = 8,
        includeTitlePhrases: Boolean = true
    ): List<ExtractedTriple> = emptyList()

    /**
     * Disabled: Emre's Connection Graph is strictly AI-driven (zero hardcoded regex/heuristic triples).
     * Retained as a clean no-op stub for FileIndexer compatibility.
     */
    fun ingestHeuristicTriples(
        context: Context,
        sourceUri: String,
        docTitle: String,
        sourceText: String
    ): Int = 0

    fun ingestTriplesFromLlmJson(
        context: Context,
        sourceUri: String,
        rawLlmResponse: String
    ): Int {
        val triples = ConnectionExtractionParser.deduplicateTriples(parseLlmJson(rawLlmResponse))
        if (triples.isEmpty()) return 0
        return KnowledgeGraphStore.getInstance(context).upsertExtractedTriples(
            sourceUri = sourceUri,
            triples = triples
        )
    }

    /**
     * Enriches a specific source URI in [KnowledgeGraphStore] using multi-chunk structured LLM
     * extraction (`AiFeatureSlot.VISUAL_GRAPH`, falling back to `ASK_EMRE` or local GGUF),
     * protected by Three-Graph verbatim span grounding ([ConnectionGraphVerifier]) and
     * Graphiti bi-temporal edge invalidation.
     */
    suspend fun enrichSource(
        context: Context,
        sourceUri: String,
        docTitle: String,
        replaceExistingForSource: Boolean = false,
        beforeEachChunk: suspend () -> Unit = {}
    ): GraphEnrichResult = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val text = resolveSourceText(appCtx, sourceUri)
        if (text.isNullOrBlank()) {
            return@withContext GraphEnrichResult(
                triplesAdded = 0,
                usedLlm = false,
                message = "No indexed text found",
                shouldMarkEnriched = false,
                llmFailed = false
            )
        }

        val aiReady = ConnectionGraphAiEngine.isAnyAiAvailable(appCtx)

        if (!aiReady) {
            return@withContext GraphEnrichResult(
                triplesAdded = 0,
                usedLlm = false,
                message = "Configure Cloud or Local AI to grow graph",
                shouldMarkEnriched = false,
                llmFailed = false
            )
        }

        val kgLimits = EmreLimitsStore.load(context)
        val cleanText = if (com.amresalehin.emre.notes.KnowledgeUri.kindOf(sourceUri) == com.amresalehin.emre.notes.KnowledgeKind.MEDIA) {
            com.amresalehin.emre.ai.embeddings.MediaKnowledgeDocumentBuilder.stripTechnicalExifSection(text).trim()
        } else {
            text.trim()
        }
        val chunkSize = 2600
        val overlap = 240
        val step = (chunkSize - overlap).coerceAtLeast(500)
        val maxChunks = EmreLimitsConfig.resolveLimit(kgLimits.kgMaxChunksPerDoc).coerceAtLeast(1)
        val brainMap = buildActiveBrainMap(appCtx, sourceUri, cleanText, maxEntries = 36)
        val existingCanonicalLabels = brainMap.lineSequence()
            .mapNotNull { line ->
                val trimmed = line.removePrefix("- ").trim()
                val withoutType = if (trimmed.startsWith("[")) trimmed.substringAfter("]").trim() else trimmed
                withoutType.substringBefore(" — ").trim().takeIf { it.length >= 2 }
            }
            .toHashSet()
        val store = KnowledgeGraphStore.getInstance(appCtx)
        val carryoverLabels = ArrayDeque<String>(14)
        val cleanTitle = docTitle.trim().take(80)
        val userInstructions = GraphPromptSettings.getUserInstructions(context, GraphPromptSlot.TRIPLE_EXTRACTION)
        val brainSystem = GraphPromptSettings.getSystemPrompt(context, GraphPromptSlot.TRIPLE_EXTRACTION)

        var start = 0
        var chunkIndex = 0
        var successfulChunks = 0
        var totalChanges = 0
        var totalNodes = 0
        var totalEdges = 0
        var totalUpdates = 0
        var totalInvalidated = 0
        var prunedOld = false
        var lastEngineTag = "cloud_llm"

        // Stream chunks by sliding window and flush directly to SQLite (O(1) RAM even on huge PDFs)
        while (start < cleanText.length && chunkIndex < maxChunks) {
            currentCoroutineContext().ensureActive()
            beforeEachChunk()
            val end = minOf(cleanText.length, start + chunkSize)
            val chunk = cleanText.substring(start, end)
            val contextualChunk = if (chunkIndex == 0) {
                if (cleanTitle.isNotBlank()) "Source: $cleanTitle\n\n$chunk" else chunk
            } else {
                val known = carryoverLabels.joinToString(", ")
                buildString {
                    if (cleanTitle.isNotBlank()) append("Source: ").append(cleanTitle)
                    if (known.isNotBlank()) {
                        if (isNotEmpty()) append(" | ")
                        append("From earlier sections: ").append(known)
                    }
                    if (isNotEmpty()) append("\n\n")
                    append(chunk)
                }
            }
            val prompt = buildSecondBrainPrompt(
                sourceText = contextualChunk,
                brainMap = brainMap,
                instructions = userInstructions
            )
            val completion = ConnectionGraphAiEngine.completePrompt(
                context = appCtx,
                systemPrompt = brainSystem,
                userPrompt = prompt,
                maxTokens = kgLimits.kgExtractionMaxTokens,
                temperature = 0.2,
                expectJson = true
            )

            if (completion != null) {
                successfulChunks++
                lastEngineTag = completion.engineTag
                val rawParsed = parseEmergentGraphJson(completion.text)
                // Three-Graph Staging Quarantine & Verbatim Span Grounding gate
                val gated = ConnectionGraphVerifier.verifyAndFilterEmergentOps(
                    ops = rawParsed,
                    sourceText = contextualChunk,
                    existingCanonicalLabels = existingCanonicalLabels + carryoverLabels
                )
                val parsed = gated.verified
                if (replaceExistingForSource && !prunedOld) {
                    store.pruneRelationsForSource(sourceUri)
                    prunedOld = true
                }
                if (!parsed.isEmpty()) {
                    val flushed = store.upsertEmergentGraph(sourceUri = sourceUri, ops = parsed)
                    totalChanges += flushed
                    totalNodes += parsed.nodes.size
                    totalEdges += parsed.edges.size
                    totalUpdates += parsed.updates.size
                    totalInvalidated += parsed.invalidates.size
                    for (n in parsed.nodes) {
                        if (carryoverLabels.size >= 12) carryoverLabels.removeFirst()
                        if (n.label !in carryoverLabels) carryoverLabels.addLast(n.label)
                        existingCanonicalLabels.add(n.label)
                    }
                    for (e in parsed.edges) {
                        if (e.from.length in 2..50 && e.from !in carryoverLabels) {
                            if (carryoverLabels.size >= 12) carryoverLabels.removeFirst()
                            carryoverLabels.addLast(e.from)
                        }
                        if (e.to.length in 2..50 && e.to !in carryoverLabels) {
                            if (carryoverLabels.size >= 12) carryoverLabels.removeFirst()
                            carryoverLabels.addLast(e.to)
                        }
                    }
                }
            }
            chunkIndex++
            if (end >= cleanText.length) break
            start += step
        }

        if (chunkIndex > 0 && successfulChunks == 0) {
            return@withContext GraphEnrichResult(
                triplesAdded = 0,
                usedLlm = false,
                message = "AI request failed",
                shouldMarkEnriched = false,
                llmFailed = true
            )
        }

        if (totalChanges > 0) {
            val modeTag = if (lastEngineTag == "local_llm") "Local AI" else "AI"
            val summaryMsg = buildString {
                if (totalNodes > 0) append("$totalNodes nodes · ")
                append("$totalEdges $modeTag links")
                if (totalUpdates > 0) append(" · $totalUpdates updated")
                if (totalInvalidated > 0) append(" · $totalInvalidated superseded")
            }
            return@withContext GraphEnrichResult(
                triplesAdded = totalChanges,
                usedLlm = true,
                message = summaryMsg,
                shouldMarkEnriched = true,
                llmFailed = false
            )
        }

        GraphEnrichResult(
            triplesAdded = 0,
            usedLlm = true,
            message = "No new links found",
            shouldMarkEnriched = true,
            llmFailed = false
        )
    }

    suspend fun deduplicateEntitiesWithEmbeddings(
        context: Context,
        similarityThreshold: Float = 0.88f,
        maxEntitiesPerKind: Int = Int.MAX_VALUE,
        beforeEachBatch: suspend () -> Unit = {},
        onProgress: (processed: Int, total: Int) -> Unit = { _, _ -> }
    ): Int = ConnectionEntityDeduplicator.deduplicateEntitiesWithEmbeddings(
        context = context,
        similarityThreshold = similarityThreshold,
        maxEntitiesPerKind = maxEntitiesPerKind,
        beforeEachBatch = beforeEachBatch,
        onProgress = onProgress
    )

    /**
     * Multilingual-E5-Base embeddings occupy a narrower cosine cone (unrelated ~0.75, related >= 0.84),
     * whereas all-MiniLM-L6-v2 spans a wider cosine range (related >= 0.58).
     */
    fun defaultDocumentSimilarityThreshold(profile: SemanticModelProfile): Float = when (profile) {
        SemanticModelProfile.ACCURATE_MULTILINGUAL -> 0.84f
        SemanticModelProfile.FAST -> 0.58f
    }

    /**
     * Links a single freshly indexed note/file to its mutual top-[topK] semantically closest documents
     * using stored E5-Base / MiniLM vectors + [OnDeviceReranker] cross-encoder pruning on borderline pairs.
     */
    suspend fun linkSimilarDocumentsForUri(
        context: Context,
        sourceUri: String,
        topK: Int = 5,
        minSimilarity: Float? = null
    ): Int = withContext(Dispatchers.IO) {
        val cleanSource = sourceUri.trim()
        if (cleanSource.isBlank() || topK <= 0) return@withContext 0
        val appCtx = context.applicationContext
        val profile = SemanticIndexingSettings.getSelectedProfile(appCtx)
        val modelId = profile.knowledgeModelId
        val threshold = minSimilarity ?: defaultDocumentSimilarityThreshold(profile)
        val mediaStore = MediaKnowledgeStore.getInstance(appCtx)
        val kgStore = KnowledgeGraphStore.getInstance(appCtx)

        val includeMedia = com.amresalehin.emre.ai.documents.MediaKnowledgeBridge.isMediaKnowledgeEnabled(
            com.amresalehin.emre.ai.documents.KnowledgeIndexingSettings.load(appCtx)
        )
        val forward = mediaStore.findSimilarDocumentsForUri(
            sourceUri = cleanSource,
            modelId = modelId,
            onlyFilesAndNotes = !includeMedia,
            topK = topK,
            minSimilarity = threshold
        )
        if (forward.isEmpty()) return@withContext 0

        // Mutual-kNN verification: confirm cleanSource is also in each target's top-k
        val mutual = ArrayList<Pair<String, Float>>(forward.size)
        for ((targetUri, sim) in forward) {
            currentCoroutineContext().ensureActive()
            val reverse = mediaStore.findSimilarDocumentsForUri(
                sourceUri = targetUri,
                modelId = modelId,
                onlyFilesAndNotes = !includeMedia,
                topK = topK,
                minSimilarity = threshold
            )
            val revSim = reverse.firstOrNull { it.first == cleanSource }?.second ?: continue
            mutual.add(targetUri to ((sim + revSim) * 0.5f))
        }
        if (mutual.isEmpty()) return@withContext 0

        // Cross-encoder verification via OnDeviceReranker on borderline edges
        val verified = pruneBorderlineWithReranker(
            context = appCtx,
            mediaStore = mediaStore,
            modelId = modelId,
            sourceUri = cleanSource,
            candidates = mutual,
            borderlineCeiling = threshold + RERANKER_BORDERLINE_MARGIN
        )
        if (verified.isEmpty()) return@withContext 0
        kgStore.replaceDocumentSimilarityLinks(cleanSource, verified)
    }

    /**
     * Batch-links semantically related notes, files, and web clips across the entire vault
     * using **Mutual-kNN** filtering + [OnDeviceReranker] cross-encoder pruning on borderline edges.
     */
    suspend fun linkSemanticallySimilarDocuments(
        context: Context,
        topK: Int = 5,
        minSimilarity: Float? = null,
        maxDocs: Int = Int.MAX_VALUE
    ): Int = withContext(Dispatchers.IO) {
        if (topK <= 0) return@withContext 0
        val appCtx = context.applicationContext
        val profile = SemanticIndexingSettings.getSelectedProfile(appCtx)
        val modelId = profile.knowledgeModelId
        val threshold = minSimilarity ?: defaultDocumentSimilarityThreshold(profile)
        val mediaStore = MediaKnowledgeStore.getInstance(appCtx)
        val kgStore = KnowledgeGraphStore.getInstance(appCtx)

        val includeMedia = com.amresalehin.emre.ai.documents.MediaKnowledgeBridge.isMediaKnowledgeEnabled(
            com.amresalehin.emre.ai.documents.KnowledgeIndexingSettings.load(appCtx)
        )
        val rawPairs = mediaStore.findTopSimilarDocumentPairs(
            modelId = modelId,
            onlyFilesAndNotes = !includeMedia,
            topK = topK,
            minSimilarity = threshold,
            maxDocs = maxDocs.coerceAtLeast(2)
        )
        if (rawPairs.isEmpty()) return@withContext 0

        // Build directed top-k map and apply Mutual-kNN filter to kill hub hairballs
        val directed = HashMap<String, ArrayList<Pair<String, Float>>>()
        for ((a, b, sim) in rawPairs) {
            directed.getOrPut(a) { ArrayList() }.add(b to sim)
            directed.getOrPut(b) { ArrayList() }.add(a to sim)
        }
        val mutualEdges = ConnectionGraphVerifier.filterMutualKnnEdges(directed, k = topK)
        if (mutualEdges.isEmpty()) return@withContext 0

        val borderlineCeiling = threshold + RERANKER_BORDERLINE_MARGIN
        val snippetCache = HashMap<String, String>()
        fun snippetFor(uri: String): String = snippetCache.getOrPut(uri) {
            runCatching { mediaStore.getDocumentFullText(uri, modelId = modelId) }
                .getOrNull().orEmpty().replace('\n', ' ').trim().take(360)
        }

        val finalEdges = ArrayList<Triple<String, String, Float>>(mutualEdges.size)
        for ((a, b, sim) in mutualEdges) {
            currentCoroutineContext().ensureActive()
            if (sim >= borderlineCeiling) {
                finalEdges.add(Triple(a, b, sim))
            } else {
                val txtA = snippetFor(a)
                val txtB = snippetFor(b)
                if (txtA.isBlank() || txtB.isBlank()) {
                    finalEdges.add(Triple(a, b, sim))
                } else {
                    val rerankScore = OnDeviceReranker.scorePassages(appCtx, txtA, listOf(txtB)).firstOrNull() ?: 0f
                    if (rerankScore >= RERANKER_MIN_EDGE_SCORE) {
                        val blended = (sim * 0.65f + rerankScore * 0.35f).coerceIn(0.1f, 1.0f)
                        finalEdges.add(Triple(a, b, blended))
                    }
                }
            }
        }
        kgStore.replaceAllDocumentSimilarityLinks(finalEdges)
    }

    private fun pruneBorderlineWithReranker(
        context: Context,
        mediaStore: MediaKnowledgeStore,
        modelId: String,
        sourceUri: String,
        candidates: List<Pair<String, Float>>,
        borderlineCeiling: Float
    ): List<Pair<String, Float>> {
        val highConf = candidates.filter { it.second >= borderlineCeiling }
        val borderline = candidates.filter { it.second < borderlineCeiling }
        if (borderline.isEmpty()) return highConf

        val srcSnippet = runCatching { mediaStore.getDocumentFullText(sourceUri, modelId = modelId) }
            .getOrNull().orEmpty().replace('\n', ' ').trim().take(360)
        if (srcSnippet.isBlank()) return candidates

        val passages = borderline.map { (uri, _) ->
            runCatching { mediaStore.getDocumentFullText(uri, modelId = modelId) }
                .getOrNull().orEmpty().replace('\n', ' ').trim().take(360)
        }
        val scores = OnDeviceReranker.scorePassages(context, srcSnippet, passages)
        val acceptedBorderline = ArrayList<Pair<String, Float>>(borderline.size)
        for (i in borderline.indices) {
            val (uri, sim) = borderline[i]
            val rScore = scores.getOrElse(i) { 0f }
            if (passages[i].isBlank() || rScore >= RERANKER_MIN_EDGE_SCORE) {
                val blended = if (passages[i].isBlank()) sim else (sim * 0.65f + rScore * 0.35f).coerceIn(0.1f, 1.0f)
                acceptedBorderline.add(uri to blended)
            }
        }
        return (highConf + acceptedBorderline).sortedByDescending { it.second }
    }

    private const val ENRICHED_PREFS = "kg_enriched_sources"

    fun getEnrichedFingerprints(context: Context): Map<String, String> {
        val prefs = context.applicationContext.getSharedPreferences(ENRICHED_PREFS, Context.MODE_PRIVATE)
        val out = HashMap<String, String>(prefs.all.size)
        for ((k, v) in prefs.all) {
            if (v is String) out[k] = v
        }
        return out
    }

    fun isSourceEnriched(context: Context, sourceUri: String, fingerprint: String): Boolean {
        val prefs = context.applicationContext.getSharedPreferences(ENRICHED_PREFS, Context.MODE_PRIVATE)
        val saved = prefs.getString(sourceUri, null) ?: return false
        return saved == fingerprint.ifBlank { "v1" }
    }

    fun wasSourcePreviouslyEnriched(context: Context, sourceUri: String): Boolean {
        val prefs = context.applicationContext.getSharedPreferences(ENRICHED_PREFS, Context.MODE_PRIVATE)
        return prefs.contains(sourceUri)
    }

    fun markSourceEnriched(context: Context, sourceUri: String, fingerprint: String) {
        val prefs = context.applicationContext.getSharedPreferences(ENRICHED_PREFS, Context.MODE_PRIVATE)
        prefs.edit().putString(sourceUri, fingerprint.ifBlank { "v1" }).apply()
    }

    fun clearEnrichedHistory(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(ENRICHED_PREFS, Context.MODE_PRIVATE)
        prefs.edit().clear().apply()
    }

    private fun resolveSourceText(context: Context, sourceUri: String): String? {
        val appCtx = context.applicationContext
        val activeModelId = SemanticIndexingSettings.getSelectedProfile(appCtx).knowledgeModelId
        val store = MediaKnowledgeStore.getInstance(appCtx)
        val fromActiveProfile = runCatching {
            store.getDocumentFullText(sourceUri, modelId = activeModelId)
        }.getOrNull()
        if (!fromActiveProfile.isNullOrBlank()) return fromActiveProfile
        val fromDefaultStore = runCatching {
            store.getDocumentFullText(sourceUri)
        }.getOrNull()
        if (!fromDefaultStore.isNullOrBlank()) return fromDefaultStore

        val localPath = KnowledgeUri.extractLocalPath(sourceUri)
        if (!localPath.isNullOrBlank()) {
            val file = File(localPath)
            if (file.exists() && file.isFile && file.length() in 1L..2_000_000L) {
                return runCatching { file.readText() }.getOrNull()
            }
        }
        return null
    }
}
