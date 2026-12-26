package com.amresalehin.emregallery.intelligence.graph

import android.content.Context
import com.amresalehin.emregallery.intelligence.ask.AiChatMessage
import com.amresalehin.emregallery.intelligence.ask.CustomAiClient
import com.amresalehin.emregallery.core.preferences.AiFeatureSlot
import com.amresalehin.emregallery.core.preferences.AiPreferencesManager
import com.amresalehin.emregallery.core.preferences.EmreLimitsConfig
import com.amresalehin.emregallery.core.preferences.EmreLimitsStore
import com.amresalehin.emregallery.intelligence.ocr.vlm.LocalVlmVisionAnalyzer
import com.amresalehin.emregallery.intelligence.semantic.MediaKnowledgeEmbedder
import com.amresalehin.emregallery.intelligence.semantic.MediaKnowledgeStore
import com.amresalehin.emregallery.intelligence.semantic.SemanticIndexingSettings
import com.amresalehin.emregallery.intelligence.semantic.SemanticModelProfile
import com.amresalehin.emregallery.intelligence.semantic.SemanticModelManager
import com.amresalehin.emregallery.intelligence.semantic.SemanticVectorMath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.util.Locale
import com.amresalehin.emregallery.pkm.vault.KnowledgeUri

data class ExtractedTriple(
    val subject: String,
    val subjectKind: GraphNodeKind,
    val relation: GraphRelationType,
    val obj: String,
    val objectKind: GraphNodeKind,
    val description: String = ""
)

data class GraphEnrichResult(
    val triplesAdded: Int,
    val usedLlm: Boolean,
    val message: String,
    val shouldMarkEnriched: Boolean = true,
    val llmFailed: Boolean = false
)

/**
 * Hybrid entity-and-relation extractor combining:
 * 1. Optional on-device GLiNER ONNX zero-shot NER (`GlinerOnnxNerEngine`) when installed.
 * 2. Zero-latency deterministic structural extraction (headings, recurring phrases, ISO dates).
 * 3. Multi-chunk LLM semantic triple extraction with rich typed relations (`part_of`, `causes`,
 *    `relates_to`, `authored_by`, `contradicts`, `depends_on`, `supports`).
 * 4. Embedding-based entity deduplication (`Multilingual-E5-Base` / `MiniLM`) to merge duplicate nodes.
 */
object KnowledgeGraphExtractor {

    private val HEADING_REGEX = Regex("""(?m)^#{1,3}\s+([^\n#]{3,64})$""")
    private val TITLE_PHRASE_REGEX = Regex("""\b([A-Z][a-z]{2,}(?:\s+(?:of|and|the|in|for|on)?\s*[A-Z][a-z]{2,}){1,3})\b""")
    private val ISO_DATE_REGEX = Regex("""\b(19\d{2}|20\d{2})-(0[1-9]|1[0-2])-(0[1-9]|[12]\d|3[01])\b""")
    private val DEDUP_NON_ALNUM_REGEX = Regex("[^a-z0-9\\s]")
    private val DEDUP_WHITESPACE_REGEX = Regex("\\s+")

    private val STOP_PHRASES = setOf(
        "The", "This", "That", "These", "Those", "Table of Contents", "Introduction",
        "Conclusion", "Summary", "References", "Appendix", "Chapter", "Section",
        "Note", "Notes", "Overview", "Details", "Example", "Examples"
    )

    private val DEDUPLICABLE_KINDS = setOf(
        GraphNodeKind.CONCEPT,
        GraphNodeKind.PERSON,
        GraphNodeKind.LOCATION,
        GraphNodeKind.EVENT
    )

    fun buildExtractionPrompt(sourceText: String, maxTriples: Int = 12): String = buildString {
        appendLine("Extract up to $maxTriples factual entities and semantic relationships from the text below.")
        appendLine("Return ONLY a compact JSON array of objects with keys:")
        appendLine("  s (subject), sk (person|location|event|concept|date),")
        appendLine("  r (part_of|causes|relates_to|authored_by|contradicts|supersedes|depends_on|supports|features_person|taken_at|taken_on|appears_in|mentions_date),")
        appendLine("  o (object), ok (person|location|event|concept|date), d (short note).")
        appendLine("Prefer canonical entity names and specific semantic relations over co_occurs. Do not invent facts. If nothing concrete exists, return [].")
        appendLine()
        appendLine("TEXT:")
        append(sourceText)
    }

    /**
     * Splits long documents into overlapping chunks so multi-page notes and PDFs are
     * extracted across their full span rather than truncated at the first 2,800 characters.
     */
    fun splitIntoChunks(
        sourceText: String,
        chunkSize: Int = 2600,
        overlap: Int = 240,
        maxChunks: Int = Int.MAX_VALUE
    ): List<String> {
        val clean = sourceText.trim()
        if (clean.isEmpty()) return emptyList()
        if (clean.length <= chunkSize) return listOf(clean)

        val chunks = ArrayList<String>()
        var start = 0
        val step = (chunkSize - overlap).coerceAtLeast(500)
        while (start < clean.length && chunks.size < maxChunks) {
            val end = minOf(clean.length, start + chunkSize)
            chunks.add(clean.substring(start, end))
            if (end >= clean.length) break
            start += step
        }
        return chunks
    }

    fun parseLlmJson(rawResponse: String): List<ExtractedTriple> {
        val start = rawResponse.indexOf('[')
        val end = rawResponse.lastIndexOf(']')
        if (start < 0 || end <= start) return emptyList()
        val jsonSlice = rawResponse.substring(start, end + 1)
        val arr = runCatching { JSONArray(jsonSlice) }.getOrNull() ?: return emptyList()

        val out = ArrayList<ExtractedTriple>(arr.length())
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val s = item.optString("s").trim()
            val o = item.optString("o").trim()
            if (s.length < 2 || o.length < 2 || s.equals(o, ignoreCase = true)) continue
            out.add(
                ExtractedTriple(
                    subject = s,
                    subjectKind = parseKind(item.optString("sk")),
                    relation = parseRelation(item.optString("r")),
                    obj = o,
                    objectKind = parseKind(item.optString("ok")),
                    description = item.optString("d").trim().take(160)
                )
            )
        }
        return out
    }

    /**
     * Zero-LLM, deterministic structural concept extractor for offline indexing.
     * Extracts Markdown headings, recurring multi-word proper concepts, and explicit ISO dates
     * so separate documents discussing the same topic automatically link via shared CONCEPT nodes.
     */
    fun extractHeuristicTriples(
        docTitle: String,
        sourceText: String,
        maxConcepts: Int = 8,
        includeTitlePhrases: Boolean = true
    ): List<ExtractedTriple> {
        val cleanTitle = docTitle.substringBeforeLast('.').trim()
        if (cleanTitle.length < 2 || sourceText.isBlank()) return emptyList()

        val sample = sourceText
        val conceptScores = LinkedHashMap<String, Int>()

        // 1. Markdown headings are strong topic anchors
        for (m in HEADING_REGEX.findAll(sample)) {
            val heading = m.groupValues[1].trim().trimEnd(':', '.', '-')
            if (heading.length in 3..48 &&
                !heading.equals(cleanTitle, ignoreCase = true) &&
                heading !in STOP_PHRASES &&
                !heading.startsWith("http", ignoreCase = true)
            ) {
                conceptScores[heading] = (conceptScores[heading] ?: 0) + 5
            }
        }

        // 2. Recurring multi-word proper noun phrases (skipped when GLiNER neural NER is active)
        if (includeTitlePhrases) {
            val phraseCounts = HashMap<String, Int>()
            for (m in TITLE_PHRASE_REGEX.findAll(sample)) {
                val phrase = m.groupValues[1].trim()
                if (phrase.length in 5..44 &&
                    !phrase.equals(cleanTitle, ignoreCase = true) &&
                    phrase !in STOP_PHRASES
                ) {
                    phraseCounts[phrase] = (phraseCounts[phrase] ?: 0) + 1
                }
            }
            for ((phrase, count) in phraseCounts) {
                if (count >= 2) {
                    conceptScores[phrase] = (conceptScores[phrase] ?: 0) + count * 2
                }
            }
        }

        val topConcepts = conceptScores.entries
            .sortedByDescending { it.value }
            .take(maxConcepts)
            .map { it.key }

        val triples = ArrayList<ExtractedTriple>(topConcepts.size + 4)
        for (concept in topConcepts) {
            triples.add(
                ExtractedTriple(
                    subject = cleanTitle,
                    subjectKind = GraphNodeKind.CONCEPT,
                    relation = GraphRelationType.APPEARS_IN,
                    obj = concept,
                    objectKind = GraphNodeKind.CONCEPT,
                    description = "Key topic in $cleanTitle"
                )
            )
        }

        // 3. Explicit ISO dates
        val seenDates = LinkedHashSet<String>()
        for (m in ISO_DATE_REGEX.findAll(sample)) {
            seenDates.add(m.value)
        }
        for (date in seenDates) {
            triples.add(
                ExtractedTriple(
                    subject = cleanTitle,
                    subjectKind = GraphNodeKind.CONCEPT,
                    relation = GraphRelationType.MENTIONS_DATE,
                    obj = date,
                    objectKind = GraphNodeKind.DATE
                )
            )
        }

        return triples
    }

    /**
     * Offline extraction pass used during vault indexing and local rebuilds.
     * Automatically upgrades to on-device GLiNER ONNX zero-shot NER whenever installed,
     * blended with structural Markdown headings and ISO dates.
     */
    fun ingestHeuristicTriples(
        context: Context,
        sourceUri: String,
        docTitle: String,
        sourceText: String
    ): Int {
        val cleanTitle = docTitle.substringBeforeLast('.').trim()
        val combined = ArrayList<ExtractedTriple>()

        val hasGliner = GlinerOnnxNerEngine.isInstalled(context)
        // 1. On-device GLiNER ONNX zero-shot NER if installed
        if (cleanTitle.length >= 2 && hasGliner) {
            val nerEntities = GlinerOnnxNerEngine.extractEntities(
                context = context,
                text = sourceText,
                maxEntities = 14
            )
            for (ent in nerEntities) {
                if (ent.text.equals(cleanTitle, ignoreCase = true)) continue
                val rel = when (ent.kind) {
                    GraphNodeKind.PERSON -> GraphRelationType.FEATURES_PERSON
                    GraphNodeKind.LOCATION -> GraphRelationType.TAKEN_AT
                    else -> GraphRelationType.RELATES_TO
                }
                combined.add(
                    ExtractedTriple(
                        subject = cleanTitle,
                        subjectKind = GraphNodeKind.CONCEPT,
                        relation = rel,
                        obj = ent.text,
                        objectKind = ent.kind
                    )
                )
            }
            val coCap = nerEntities.size
            for (i in 0 until coCap) {
                for (j in i + 1 until coCap) {
                    if (nerEntities[i].text.equals(nerEntities[j].text, ignoreCase = true)) continue
                    combined.add(
                        ExtractedTriple(
                            subject = nerEntities[i].text,
                            subjectKind = nerEntities[i].kind,
                            relation = GraphRelationType.CO_OCCURS,
                            obj = nerEntities[j].text,
                            objectKind = nerEntities[j].kind
                        )
                    )
                }
            }
        }

        // 2. Structural Markdown headings + ISO dates (only use regex phrase fallback when GLiNER isn't installed)
        combined.addAll(
            extractHeuristicTriples(
                docTitle = docTitle,
                sourceText = sourceText,
                includeTitlePhrases = !hasGliner
            )
        )

        val deduped = deduplicateTriples(combined)
        if (deduped.isEmpty()) return 0
        return KnowledgeGraphStore.getInstance(context).upsertExtractedTriples(
            sourceUri = sourceUri,
            triples = deduped
        )
    }

    fun ingestTriplesFromLlmJson(
        context: Context,
        sourceUri: String,
        rawLlmResponse: String
    ): Int {
        val triples = deduplicateTriples(parseLlmJson(rawLlmResponse))
        if (triples.isEmpty()) return 0
        return KnowledgeGraphStore.getInstance(context).upsertExtractedTriples(
            sourceUri = sourceUri,
            triples = triples
        )
    }

    /**
     * Enriches a specific source URI in [KnowledgeGraphStore] using multi-chunk structured LLM
     * extraction (`AiFeatureSlot.VISUAL_GRAPH`, falling back to `ASK_EMRE`), and on-device GLiNER NER /
     * heuristic extraction if no remote LLM is configured or reachable.
     */
    suspend fun enrichSource(
        context: Context,
        sourceUri: String,
        docTitle: String,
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

        val remoteConfig = runCatching {
            AiPreferencesManager(appCtx).currentConfigFor(AiFeatureSlot.VISUAL_GRAPH)
        }.getOrNull()
        val cloudReady = remoteConfig != null &&
            remoteConfig.enabled &&
            remoteConfig.isConfigured &&
            !LocalVlmVisionAnalyzer.isOnDeviceEndpoint(remoteConfig.baseUrl)

        var cloudAttemptedAndFailed = false
        if (cloudReady && remoteConfig != null) {
            val kgLimits = EmreLimitsStore.load(context)
            val chunks = splitIntoChunks(text, chunkSize = 2600, overlap = 240, maxChunks = EmreLimitsConfig.resolveLimit(kgLimits.kgMaxChunksPerDoc))
            val allExtracted = ArrayList<ExtractedTriple>()
            val carryoverEntities = LinkedHashSet<String>()
            val client = CustomAiClient()
            val cleanTitle = docTitle.trim().take(80)
            var successfulChunks = 0
            for (idx in chunks.indices) {
                currentCoroutineContext().ensureActive()
                beforeEachChunk()
                val chunk = chunks[idx]
                // Cross-chunk context carryover so pronouns in chunks 2..N resolve cleanly
                val contextualChunk = if (idx == 0) {
                    if (cleanTitle.isNotBlank()) "Document: $cleanTitle\n\n$chunk" else chunk
                } else {
                    val known = carryoverEntities.take(8).joinToString(", ")
                    buildString {
                        if (cleanTitle.isNotBlank()) append("Document: ").append(cleanTitle)
                        if (known.isNotBlank()) {
                            if (isNotEmpty()) append(" | ")
                            append("Known entities from earlier sections: ").append(known)
                        }
                        if (isNotEmpty()) append("\n\n")
                        append(chunk)
                    }
                }
                val customInstructions = GraphPromptSettings.getUserInstructions(
                    context,
                    GraphPromptSlot.TRIPLE_EXTRACTION
                )
                val tripleSystem = GraphPromptSettings.getSystemPrompt(
                    context,
                    GraphPromptSlot.TRIPLE_EXTRACTION
                )
                val prompt = if (customInstructions == GraphPromptSlot.TRIPLE_EXTRACTION.defaultUserInstructions) {
                    buildExtractionPrompt(contextualChunk, maxTriples = 12)
                } else {
                    "$customInstructions\n\nText:\n$contextualChunk"
                }
                val sb = StringBuilder()
                val result = runCatching {
                    client.streamChat(
                        config = remoteConfig,
                        messages = listOf(AiChatMessage(role = "user", content = prompt)),
                        systemPrompt = tripleSystem,
                        temperature = 0.1,
                        maxTokens = kgLimits.kgExtractionMaxTokens,
                        onDelta = { delta -> sb.append(delta) }
                    )
                }.getOrNull()

                if (result != null && result.isSuccess) {
                    successfulChunks++
                    val raw = result.getOrNull().orEmpty().ifBlank { sb.toString() }
                    val parsed = parseLlmJson(raw)
                    allExtracted.addAll(parsed)
                    for (t in parsed) {
                        if (t.subject.length in 2..40) carryoverEntities.add(t.subject)
                        if (t.obj.length in 2..40) carryoverEntities.add(t.obj)
                    }
                }
            }

            if (chunks.isNotEmpty() && successfulChunks == 0) {
                cloudAttemptedAndFailed = true
            }

            val deduped = deduplicateTriples(allExtracted)
            if (deduped.isNotEmpty()) {
                val count = KnowledgeGraphStore.getInstance(appCtx).upsertExtractedTriples(
                    sourceUri = sourceUri,
                    triples = deduped
                )
                if (count > 0) {
                    return@withContext GraphEnrichResult(
                        triplesAdded = count,
                        usedLlm = true,
                        message = "Added $count AI links (${chunks.size} chunks)",
                        shouldMarkEnriched = true,
                        llmFailed = false
                    )
                }
            }
        }

        currentCoroutineContext().ensureActive()
        beforeEachChunk()
        val localCount = ingestHeuristicTriples(appCtx, sourceUri, docTitle, text)
        val engineLabel = if (GlinerOnnxNerEngine.isInstalled(appCtx)) "GLiNER" else "local"
        val fallbackMessage = if (cloudAttemptedAndFailed) {
            if (localCount > 0) "AI failed · added $localCount $engineLabel links" else "AI enrichment failed"
        } else {
            if (localCount > 0) "Added $localCount $engineLabel links" else "No new concepts found"
        }
        GraphEnrichResult(
            triplesAdded = localCount,
            usedLlm = false,
            message = fallbackMessage,
            shouldMarkEnriched = !cloudAttemptedAndFailed,
            llmFailed = cloudAttemptedAndFailed
        )
    }

    /**
     * Merges near-duplicate entity nodes (same [GraphNodeKind]) using lexical normalization plus
     * dense cosine similarity from the already-installed `Multilingual-E5-Base` or `MiniLM` model.
     * Returns the number of duplicate entities merged.
     */
    suspend fun deduplicateEntitiesWithEmbeddings(
        context: Context,
        similarityThreshold: Float = 0.88f,
        maxEntitiesPerKind: Int = 5_000,
        beforeEachBatch: suspend () -> Unit = {},
        onProgress: (processed: Int, total: Int) -> Unit = { _, _ -> }
    ): Int = withContext(Dispatchers.Default) {
        val appCtx = context.applicationContext
        val store = KnowledgeGraphStore.getInstance(appCtx)
        val allEntities = store.getAllEntities(limit = 50_000)
        val allRelations = store.getAllRelations(limit = 200_000)

        val degreeById = HashMap<String, Int>(allEntities.size)
        for (rel in allRelations) {
            degreeById[rel.sourceId] = (degreeById[rel.sourceId] ?: 0) + 1
            degreeById[rel.targetId] = (degreeById[rel.targetId] ?: 0) + 1
        }

        val profile = SemanticIndexingSettings.getSelectedProfile(appCtx)
        val canEmbed = SemanticModelManager.isKnowledgeModelInstalled(appCtx, profile)

        val aliasToCanonical = LinkedHashMap<String, String>()
        val byKind = allEntities
            .filter { it.kind in DEDUPLICABLE_KINDS && it.label.trim().length >= 3 }
            .groupBy { it.kind }
        val totalEntities = byKind.values
            .filter { it.size >= 2 }
            .sumOf { minOf(it.size, maxEntitiesPerKind) }
            .coerceAtLeast(1)
        val totalSteps = if (canEmbed) totalEntities * 2 else totalEntities
        var completedSteps = 0

        for ((_, group) in byKind) {
            if (group.size < 2) continue
            currentCoroutineContext().ensureActive()
            // Sort canonical candidates first: higher degree, then cleaner/longer label
            val sorted = group
                .sortedWith(
                    compareByDescending<GraphEntity> { degreeById[it.id] ?: 0 }
                        .thenByDescending { it.label.length }
                )
                .take(maxEntitiesPerKind)

            // Pass 1: Fast lexical stem/punctuation normalization
            val lexicalCanonicalByNorm = HashMap<String, GraphEntity>(sorted.size)
            val survivors = ArrayList<GraphEntity>(sorted.size)
            for ((entityIndex, entity) in sorted.withIndex()) {
                if (entityIndex % 16 == 0) {
                    currentCoroutineContext().ensureActive()
                    beforeEachBatch()
                }
                val norm = normalizeForDedup(entity.label)
                if (norm.length >= 3) {
                    val existing = lexicalCanonicalByNorm[norm]
                    if (existing != null && existing.id != entity.id) {
                        aliasToCanonical[entity.id] = existing.id
                    } else {
                        lexicalCanonicalByNorm[norm] = entity
                        survivors.add(entity)
                    }
                }
                completedSteps++
                if (completedSteps % 4 == 0 || completedSteps >= totalSteps) {
                    onProgress(completedSteps.coerceAtMost(totalSteps), totalSteps)
                }
            }

            // Pass 2: Dense E5-Base / MiniLM cosine similarity deduplication
            if (canEmbed) {
                val lexicalSkipped = (sorted.size - survivors.size).coerceAtLeast(0)
                if (survivors.size >= 2) {
                    val vectors = arrayOfNulls<FloatArray>(survivors.size)
                    val embedChunkSize = 32
                    var offset = 0
                    while (offset < survivors.size) {
                        currentCoroutineContext().ensureActive()
                        beforeEachBatch()
                        val end = minOf(offset + embedChunkSize, survivors.size)
                        val chunkLabels = survivors.subList(offset, end).map { it.label }
                        val chunkVectors = MediaKnowledgeEmbedder.embedBatch(
                            context = appCtx,
                            texts = chunkLabels,
                            profile = profile,
                            batchSize = 8
                        )
                        for (k in chunkVectors.indices) {
                            vectors[offset + k] = chunkVectors[k]
                        }
                        offset = end
                        val stepNow = (completedSteps + lexicalSkipped + (offset / 2)).coerceAtMost(totalSteps)
                        onProgress(stepNow, totalSteps)
                    }
                    val mergedIndices = BooleanArray(survivors.size)
                    for (i in survivors.indices) {
                        if (i % 16 == 0) {
                            currentCoroutineContext().ensureActive()
                            beforeEachBatch()
                        }
                        if (mergedIndices[i]) continue
                        val vecI = vectors[i] ?: continue
                        val canonical = survivors[i]
                        for (j in (i + 1) until survivors.size) {
                            if (mergedIndices[j]) continue
                            val vecJ = vectors[j] ?: continue
                            val sim = SemanticVectorMath.dotProduct(vecI, vecJ)
                            if (sim >= similarityThreshold) {
                                mergedIndices[j] = true
                                aliasToCanonical[survivors[j].id] = canonical.id
                            }
                        }
                        if (i % 16 == 0) {
                            val stepNow = (completedSteps + lexicalSkipped + (survivors.size / 2) + ((i + 1) / 2))
                                .coerceAtMost(totalSteps)
                            onProgress(stepNow, totalSteps)
                        }
                    }
                }
                completedSteps = (completedSteps + sorted.size).coerceAtMost(totalSteps)
                onProgress(completedSteps, totalSteps)
            }
        }
        onProgress(totalSteps, totalSteps)

        if (aliasToCanonical.isEmpty()) return@withContext 0
        withContext(Dispatchers.IO) {
            store.mergeEntities(aliasToCanonical)
        }
    }

    /**
     * Profile-calibrated cosine similarity threshold for automatic `SIMILAR_TO` document links.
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
    ): Int = withContext(Dispatchers.Default) {
        val appCtx = context.applicationContext
        val profile = SemanticIndexingSettings.getSelectedProfile(appCtx)
        val threshold = minSimilarity ?: defaultDocumentSimilarityThreshold(profile)
        val matches = MediaKnowledgeStore.getInstance(appCtx).findSimilarDocumentsForUri(
            sourceUri = sourceUri,
            modelId = profile.knowledgeModelId,
            onlyFilesAndNotes = true,
            topK = topK,
            minSimilarity = threshold
        )
        withContext(Dispatchers.IO) {
            KnowledgeGraphStore.getInstance(appCtx).replaceDocumentSimilarityLinks(
                sourceUri = sourceUri,
                targets = matches
            )
        }
    }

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
    ): Int = withContext(Dispatchers.Default) {
        currentCoroutineContext().ensureActive()
        val appCtx = context.applicationContext
        val profile = SemanticIndexingSettings.getSelectedProfile(appCtx)
        val threshold = minSimilarity ?: defaultDocumentSimilarityThreshold(profile)
        val pairs = MediaKnowledgeStore.getInstance(appCtx).findTopSimilarDocumentPairs(
            modelId = profile.knowledgeModelId,
            onlyFilesAndNotes = true,
            topK = topK,
            minSimilarity = threshold,
            maxDocs = maxDocs
        )
        withContext(Dispatchers.IO) {
            KnowledgeGraphStore.getInstance(appCtx).replaceAllDocumentSimilarityLinks(pairs)
        }
    }

    private fun normalizeForDedup(raw: String): String {
        val cleaned = DEDUP_WHITESPACE_REGEX.replace(
            DEDUP_NON_ALNUM_REGEX.replace(raw.lowercase(Locale.ROOT), " "),
            " "
        ).trim()
        return if (cleaned.length > 4 && cleaned.endsWith("s") && !cleaned.endsWith("ss")) {
            cleaned.dropLast(1)
        } else {
            cleaned
        }
    }

    private fun deduplicateTriples(triples: List<ExtractedTriple>): List<ExtractedTriple> {
        if (triples.size <= 1) return triples
        val seen = LinkedHashSet<String>(triples.size)
        val out = ArrayList<ExtractedTriple>(triples.size)
        for (t in triples) {
            val key = "${t.subject.lowercase(Locale.ROOT)}|${t.relation.wire}|${t.obj.lowercase(Locale.ROOT)}"
            if (seen.add(key)) out.add(t)
        }
        return out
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

    private fun parseKind(raw: String?): GraphNodeKind = when (raw?.trim()?.lowercase()) {
        "person" -> GraphNodeKind.PERSON
        "location", "place" -> GraphNodeKind.LOCATION
        "event" -> GraphNodeKind.EVENT
        "date" -> GraphNodeKind.DATE
        else -> GraphNodeKind.CONCEPT
    }

    private fun parseRelation(raw: String?): GraphRelationType = when (raw?.trim()?.lowercase()) {
        "part_of", "part of", "belongs_to" -> GraphRelationType.PART_OF
        "causes", "leads_to", "triggers" -> GraphRelationType.CAUSES
        "relates_to", "related_to", "associated_with" -> GraphRelationType.RELATES_TO
        "authored_by", "created_by", "written_by" -> GraphRelationType.AUTHORED_BY
        "contradicts", "opposes", "conflicts_with" -> GraphRelationType.CONTRADICTS
        "depends_on", "requires" -> GraphRelationType.DEPENDS_ON
        "supports", "proves", "confirms" -> GraphRelationType.SUPPORTS
        "supersedes", "replaces", "updates", "outdates" -> GraphRelationType.SUPERSEDES
        "features_person" -> GraphRelationType.FEATURES_PERSON
        "taken_at" -> GraphRelationType.TAKEN_AT
        "taken_on" -> GraphRelationType.TAKEN_ON
        "mentions_date" -> GraphRelationType.MENTIONS_DATE
        "co_occurs" -> GraphRelationType.CO_OCCURS
        "similar_to", "similar to" -> GraphRelationType.SIMILAR_TO
        else -> GraphRelationType.APPEARS_IN
    }
}
