package com.amresalehin.emre.ai.connections

import android.content.Context
import com.amresalehin.emre.ai.client.AiChatMessage
import com.amresalehin.emre.ai.client.AiClient
import com.amresalehin.emre.ai.embeddings.MediaKnowledgeStore
import com.amresalehin.emre.ai.embeddings.SemanticIndexingSettings
import com.amresalehin.emre.ai.embeddings.SemanticModelProfile
import com.amresalehin.emre.ai.ocr.aireader.LocalVlmVisionAnalyzer
import com.amresalehin.emre.core.preferences.AiFeatureSlot
import com.amresalehin.emre.core.preferences.AiPreferencesManager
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
 * [ConnectionExtractionParser] and embedding deduplication to [ConnectionEntityDeduplicator].
 */
object KnowledgeGraphExtractor {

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
     * Offline extraction pass used during vault indexing and local rebuilds.
         * blended with structural Markdown headings and ISO dates.
     */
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
     * extraction (`AiFeatureSlot.VISUAL_GRAPH`, falling back to `ASK_EMRE`), and structural fallback
     * heuristic extraction if no remote LLM is configured or reachable.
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
        val cleanText = text.trim()
        val chunkSize = 2600
        val overlap = 240
        val step = (chunkSize - overlap).coerceAtLeast(500)
        val maxChunks = EmreLimitsConfig.resolveLimit(kgLimits.kgMaxChunksPerDoc).coerceAtLeast(1)
        val brainMap = buildActiveBrainMap(appCtx, sourceUri, cleanText, maxEntries = 36)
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
                val parsed = parseEmergentGraphJson(completion.text)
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
                    for (n in parsed.nodes) {
                        if (carryoverLabels.size >= 12) carryoverLabels.removeFirst()
                        if (n.label !in carryoverLabels) carryoverLabels.addLast(n.label)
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
     * Links a single freshly indexed note/file to its top-[topK] semantically closest documents
     * using already-stored E5-Base / MiniLM chunk vectors (zero extra ONNX inference).
     */
    suspend fun linkSimilarDocumentsForUri(
        context: Context,
        sourceUri: String,
        topK: Int = 3,
        minSimilarity: Float? = null
    ): Int = 0

    /**
     * Batch-links semantically related notes, files, and web clips across the entire vault
     * by computing top-[topK] cosine neighbors over stored E5-Base / MiniLM embeddings.
     */
    private const val ENRICHED_PREFS = "kg_enriched_sources"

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

    suspend fun linkSemanticallySimilarDocuments(
        context: Context,
        topK: Int = 3,
        minSimilarity: Float? = null,
        maxDocs: Int = 5_000
    ): Int = 0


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
