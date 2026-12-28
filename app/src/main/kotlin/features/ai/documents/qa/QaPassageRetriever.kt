package com.amresalehin.emre.ai.documents.qa

import android.app.ActivityManager
import android.content.Context
import com.amresalehin.emre.ai.connections.KnowledgeGraphStore
import com.amresalehin.emre.ai.connections.TemporalQueryParser
import com.amresalehin.emre.ai.documents.AskEmrePromptProfile
import com.amresalehin.emre.ai.documents.KnowledgeIndexingConfig
import com.amresalehin.emre.ai.documents.KnowledgeIndexingSettings
import com.amresalehin.emre.ai.documents.UnifiedKnowledgeHit
import com.amresalehin.emre.ai.documents.UnifiedKnowledgeIndexer
import com.amresalehin.emre.ai.documents.VaultAiRequestDraft
import com.amresalehin.emre.ai.documents.VaultQaCitation
import com.amresalehin.emre.ai.embeddings.MediaKnowledgeEmbedder
import com.amresalehin.emre.ai.embeddings.MediaKnowledgeStore
import com.amresalehin.emre.ai.embeddings.OnDeviceReranker
import com.amresalehin.emre.ai.embeddings.SemanticIndexingSettings
import com.amresalehin.emre.core.preferences.AiConfig
import com.amresalehin.emre.ai.agent.ContextCompactor
import com.amresalehin.emre.ai.agent.GroundedContextChunk
import com.amresalehin.emre.notes.KnowledgeUri
import com.amresalehin.emre.notes.KnowledgeVaultManager
import com.amresalehin.emre.notes.SidecarTagCodec
import com.amresalehin.emre.notes.VaultWorkspace
import com.amresalehin.emre.notes.VaultWorkspaceStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import java.io.File
import java.util.Locale

internal data class GroundedRetrievalResult(
    val citations: List<VaultQaCitation>,
    val contextBlock: String
)

/**
 * Hybrid RAG passage retrieval pipeline: pinned full-context injection, parallel dense vector +
 * FTS4 BM25 search, RRF fusion, temporal & 1-hop knowledge graph expansion, optional cross-encoder
 * reranking, and MMR diversity deduplication.
 */
internal object QaPassageRetriever {

    private const val MAX_FILE_READ_CHARS = 64_000
    const val MAX_CHUNKS_PER_URI = Int.MAX_VALUE

    private val PAGE_MARKER_REGEX = Regex("""\[Page\s+(\d+)]""", RegexOption.IGNORE_CASE)
    private val HEADING_REGEX = Regex("""(?:^|\n)#{1,4}\s+([^\n]{2,48})""")

    private val EXCERPT_TEXT_EXTENSIONS = setOf(
        "md", "markdown", "txt", "json", "csv", "tsv", "log", "org", "html", "htm", "xhtml",
        "xml", "yaml", "yml", "toml", "ini", "conf", "srt", "vtt", "tex", "bib", "ics", "vcf",
        "kt", "java", "py", "js", "ts", "tsx", "c", "cpp", "h", "rs", "go", "sql", "sh"
    )

    suspend fun retrieveGroundedContext(
        appCtx: Context,
        cleanQuery: String,
        conversationHistory: List<Pair<String, String>>,
        workspace: VaultWorkspace?,
        wsAttachedDocUris: Set<String>,
        wsDirectlyPinnedDocUris: Set<String>,
        isScopedWorkspace: Boolean,
        wsTopN: Int?,
        wsSimilarityThreshold: Float,
        wsUseReranker: Boolean,
        tuning: KnowledgeIndexingConfig,
        remoteConfig: AiConfig?,
        usingCloud: Boolean,
        onRequestReview: suspend (VaultAiRequestDraft) -> VaultAiRequestDraft?,
        onStatus: suspend (String) -> Unit
    ): GroundedRetrievalResult {
        val retrievalQuery = QaQueryRewriter.rewriteQueryForRetrieval(
            cleanQuery = cleanQuery,
            conversationHistory = conversationHistory,
            cloudConfig = if (usingCloud) remoteConfig else null,
            systemPrompt = tuning.promptFor(AskEmrePromptProfile.RETRIEVAL_REWRITING),
            onRequestReview = onRequestReview
        )

        onStatus("Searching storage…")
        val profile = SemanticIndexingSettings.getSelectedProfile(appCtx)
        val (pinnedUris, vaultHits, precomputedQueryVec) = coroutineScope {
            val pinnedDeferred = async(Dispatchers.IO) {
                if (workspace != null) {
                    VaultWorkspaceStore.resolveWorkspacePinnedUris(appCtx, workspace)
                } else {
                    emptySet()
                }
            }
            val lexicalDeferred = async(Dispatchers.IO) {
                QaPromptBuilder.suspendRunCatching {
                    UnifiedKnowledgeIndexer.searchVaultAndIndexedDocs(
                        context = appCtx,
                        query = retrievalQuery,
                        limit = if (usingCloud) 24 else 16
                    )
                }.getOrDefault(emptyList())
            }
            val embedDeferred = async(Dispatchers.IO) {
                QaPromptBuilder.suspendRunCatching {
                    MediaKnowledgeEmbedder.embedQuery(appCtx, retrievalQuery, profile)
                }.getOrNull()
            }
            Triple(pinnedDeferred.await(), lexicalDeferred.await(), embedDeferred.await())
        }

        val allWorkspaceScopeUris = LinkedHashSet<String>().apply {
            addAll(pinnedUris)
            addAll(wsAttachedDocUris)
        }
        val scopedHits = if (isScopedWorkspace) {
            val folders = workspace!!.pinnedFolders
            val files = workspace.pinnedFiles.map { p ->
                runCatching { File(p).canonicalPath }.getOrDefault(p).replace('\\', '/').trimEnd('/')
            }.toSet()
            vaultHits.filter { hit ->
                if (hit.uri in wsAttachedDocUris) return@filter true
                val rawPath = KnowledgeUri.extractLocalPath(hit.uri) ?: return@filter false
                val normPath = runCatching { File(rawPath).canonicalPath }.getOrDefault(rawPath)
                    .replace('\\', '/').trimEnd('/')
                normPath in files || folders.any { root -> UnifiedKnowledgeIndexer.isPathInsideRoot(normPath, root) }
            }
        } else {
            vaultHits
        }

        if (isScopedWorkspace && scopedHits.isEmpty() && allWorkspaceScopeUris.isEmpty()) {
            return GroundedRetrievalResult(emptyList(), "")
        }

        val maxChunks = wsTopN ?: tuning.qaMaxSourceChunks.coerceIn(1, KnowledgeIndexingSettings.MAX_QA_SOURCE_CHUNKS)
        val rankedChunks = buildPassageChunks(
            appCtx = appCtx,
            query = retrievalQuery,
            vaultHits = scopedHits,
            pinnedUris = allWorkspaceScopeUris,
            explicitPinnedFilePaths = workspace?.pinnedFiles.orEmpty(),
            explicitPinnedDocUris = wsDirectlyPinnedDocUris,
            isScopedWorkspace = isScopedWorkspace,
            maxChunks = maxChunks,
            minSimilarity = wsSimilarityThreshold,
            useReranker = wsUseReranker,
            usingCloud = usingCloud,
            precomputedQueryVec = precomputedQueryVec
        )
        if (rankedChunks.isEmpty()) return GroundedRetrievalResult(emptyList(), "")

        val selectedChunks = if (usingCloud) {
            rankedChunks
        } else {
            val totalRamBytes = runCatching {
                val am = appCtx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                val memInfo = ActivityManager.MemoryInfo()
                am?.getMemoryInfo(memInfo)
                memInfo.totalMem
            }.getOrDefault(0L)
            val window = if (tuning.qaContextWindowTokens > 0) {
                tuning.qaContextWindowTokens
            } else {
                ContextCompactor.recommendContextWindowTokens(totalRamBytes)
            }
            ContextCompactor.buildGroundedPrompt(
                userQuery = cleanQuery,
                rankedChunks = rankedChunks,
                contextWindowTokens = window,
                requestedMaxPredictTokens = tuning.qaMaxResponseTokens,
                conversationHistory = emptyList()
            ).includedCitations
        }

        val perChunkCharCap = if (usingCloud) 1800 else 900
        val citations = selectedChunks.mapIndexed { idx, chunk ->
            VaultQaCitation(
                index = idx + 1,
                title = chunk.title,
                uri = chunk.sourceUri,
                localPath = KnowledgeUri.extractLocalPath(chunk.sourceUri),
                chunkIndex = chunk.chunkIndex,
                sectionLabel = chunk.sectionLabel
            )
        }
        val contextBlock = buildString {
            appendLine("Retrieved files & documents from local storage (cite with [1], [2], etc. ONLY when relevant to the user's message):")
            selectedChunks.forEachIndexed { idx, chunk ->
                val sec = chunk.sectionLabel?.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
                appendLine("[${idx + 1}] ${chunk.title}$sec:")
                appendLine(chunk.text.take(perChunkCharCap))
                appendLine()
            }
        }.trim()
        return GroundedRetrievalResult(citations = citations, contextBlock = contextBlock)
    }

    suspend fun buildPassageChunks(
        appCtx: Context,
        query: String,
        vaultHits: List<UnifiedKnowledgeHit>,
        pinnedUris: Set<String>,
        explicitPinnedFilePaths: List<String> = emptyList(),
        explicitPinnedDocUris: Set<String> = emptySet(),
        isScopedWorkspace: Boolean,
        maxChunks: Int,
        minSimilarity: Float = 0.15f,
        useReranker: Boolean = false,
        usingCloud: Boolean = true,
        precomputedQueryVec: FloatArray? = null
    ): List<GroundedContextChunk> {
        val hitByUri = LinkedHashMap<String, UnifiedKnowledgeHit>(vaultHits.size)
        vaultHits.forEach { hitByUri.putIfAbsent(it.uri, it) }

        val candidateUris = LinkedHashSet<String>()
        candidateUris.addAll(pinnedUris)
        vaultHits.forEach { candidateUris.add(it.uri) }

        val queryTerms = query.lowercase(Locale.US)
            .split(QaPromptBuilder.TOKEN_SPLIT_REGEX)
            .filter { it.length >= 3 && it !in QaPromptBuilder.STOP_WORDS }
            .distinct()
        val lowerPhrase = query.trim().lowercase(Locale.US)

        fun lexicalBoost(text: String, title: String): Float {
            if (queryTerms.isEmpty()) return 0f
            val lower = text.lowercase(Locale.US)
            val lowerTitle = title.lowercase(Locale.US)
            val matched = queryTerms.count { lower.contains(it) }
            val titleMatched = queryTerms.count { lowerTitle.contains(it) }
            val phraseBonus = if (lowerPhrase.length >= 5 && lower.contains(lowerPhrase)) 0.10f else 0f
            return (matched.toFloat() / queryTerms.size.toFloat()) * 0.14f +
                (titleMatched.toFloat() / queryTerms.size.toFloat()) * 0.08f +
                phraseBonus
        }

        val profile = SemanticIndexingSettings.getSelectedProfile(appCtx)
        val store = MediaKnowledgeStore.getInstance(appCtx)

        val pinnedDirectChunks = ArrayList<GroundedContextChunk>()
        val directlyPinnedUris = HashSet<String>()
        if (explicitPinnedFilePaths.isNotEmpty()) {
            val perPinnedBudget = if (usingCloud) 2400 else 1000
            val vaultRootPath = runCatching {
                KnowledgeVaultManager.resolveVaultRoot(appCtx).absolutePath
            }.getOrDefault("")
            for (rawPath in explicitPinnedFilePaths) {
                val file = File(rawPath)
                if (!file.exists() || !file.isFile) continue
                val ext = SidecarTagCodec.extractFileExtension(file.name)
                val isNote = (ext == "md" || ext == "markdown") &&
                    vaultRootPath.isNotBlank() &&
                    UnifiedKnowledgeIndexer.isPathInsideRoot(file.absolutePath, vaultRootPath)
                val uri = if (isNote) KnowledgeUri.forNote(file.absolutePath) else KnowledgeUri.forFile(file.absolutePath)
                val fullText = runCatching {
                    store.getDocumentFullText(uri, profile.knowledgeModelId)
                }.getOrNull()?.takeIf { it.isNotBlank() }
                    ?: readExcerptForQa(file.absolutePath, fallback = "").takeIf { it.isNotBlank() }
                    ?: runCatching {
                        val entry = com.amresalehin.emre.files.explorer.FileEntry(
                            path = file.absolutePath,
                            name = file.name,
                            isDirectory = false,
                            sizeBytes = file.length(),
                            lastModifiedMillis = file.lastModified(),
                            extension = ext,
                            mimeType = ""
                        )
                        com.amresalehin.emre.files.explorer.FileContentSearchEngine.extractSearchableText(entry)
                    }.getOrNull().orEmpty()
                if (fullText.isBlank()) continue
                directlyPinnedUris.add(uri)
                pinnedDirectChunks.add(
                    GroundedContextChunk(
                        sourceUri = uri,
                        title = file.name,
                        text = fullText.take(perPinnedBudget),
                        score = 10.0f,
                        chunkIndex = 0,
                        sectionLabel = "Pinned"
                    )
                )
            }
        }

        if (explicitPinnedDocUris.isNotEmpty()) {
            val perPinnedBudget = if (usingCloud) 2400 else 1000
            for (uri in explicitPinnedDocUris) {
                if (uri in directlyPinnedUris || pinnedDirectChunks.size >= 6) continue
                val fullText = runCatching {
                    store.getDocumentFullText(uri, profile.knowledgeModelId)
                }.getOrNull()?.takeIf { it.isNotBlank() }
                    ?: readExcerptForQa(KnowledgeUri.extractLocalPath(uri), fallback = "")
                if (fullText.isBlank()) continue
                directlyPinnedUris.add(uri)
                pinnedDirectChunks.add(
                    GroundedContextChunk(
                        sourceUri = uri,
                        title = resolveTitleForUri(uri, hitByUri),
                        text = fullText.take(perPinnedBudget),
                        score = 10.0f,
                        chunkIndex = 0,
                        sectionLabel = "Pinned"
                    )
                )
            }
        }

        val queryVec = precomputedQueryVec ?: QaPromptBuilder.suspendRunCatching {
            MediaKnowledgeEmbedder.embedQuery(appCtx, query, profile)
        }.getOrNull()

        val ragCandidateUris = candidateUris.filterNot { it in directlyPinnedUris }.toSet()
        val scopedFilter = if (isScopedWorkspace) ragCandidateUris else null
        val (vectorHits, lexicalHits) = coroutineScope {
            val vecDef = async(Dispatchers.IO) {
                if (queryVec != null && queryVec.isNotEmpty() && (!isScopedWorkspace || candidateUris.isNotEmpty())) {
                    QaPromptBuilder.suspendRunCatching {
                        store.searchSimilarChunks(
                            queryEmbedding = queryVec,
                            candidateUris = scopedFilter,
                            minSimilarity = minSimilarity,
                            limit = (maxChunks * 4).coerceAtLeast(16),
                            maxChunksPerUri = MAX_CHUNKS_PER_URI,
                            modelId = profile.knowledgeModelId
                        )
                    }.getOrDefault(emptyList())
                } else {
                    emptyList()
                }
            }
            val lexDef = async(Dispatchers.IO) {
                if (!isScopedWorkspace || candidateUris.isNotEmpty()) {
                    QaPromptBuilder.suspendRunCatching {
                        store.searchLexicalChunks(
                            query = query,
                            modelId = profile.knowledgeModelId,
                            candidateUris = scopedFilter,
                            limit = (maxChunks * 4).coerceAtLeast(16),
                            maxChunksPerUri = MAX_CHUNKS_PER_URI
                        )
                    }.getOrDefault(emptyList())
                } else {
                    emptyList()
                }
            }
            vecDef.await() to lexDef.await()
        }

        val rrfK = UnifiedKnowledgeIndexer.DEFAULT_RRF_K
        data class FusedChunk(
            val uri: String,
            val chunkIndex: Int,
            val text: String,
            val title: String,
            var rrfScore: Float,
            var bestRawSim: Float
        )
        val fusedByKey = LinkedHashMap<String, FusedChunk>()

        vectorHits.forEachIndexed { idx, hit ->
            if (hit.mediaUri in directlyPinnedUris) return@forEachIndexed
            val key = "${hit.mediaUri}#${hit.chunkIndex}"
            val rrf = 1.0f / (rrfK + idx + 1)
            val title = resolveTitleForUri(hit.mediaUri, hitByUri)
            val existing = fusedByKey[key]
            if (existing == null) {
                fusedByKey[key] = FusedChunk(hit.mediaUri, hit.chunkIndex, hit.chunkText, title, rrf, hit.similarity)
            } else {
                existing.rrfScore += rrf
                existing.bestRawSim = maxOf(existing.bestRawSim, hit.similarity)
            }
        }

        lexicalHits.forEachIndexed { idx, hit ->
            if (hit.mediaUri in directlyPinnedUris) return@forEachIndexed
            val key = "${hit.mediaUri}#${hit.chunkIndex}"
            val rrf = 0.95f / (rrfK + idx + 1)
            val title = resolveTitleForUri(hit.mediaUri, hitByUri)
            val existing = fusedByKey[key]
            if (existing == null) {
                fusedByKey[key] = FusedChunk(hit.mediaUri, hit.chunkIndex, hit.chunkText, title, rrf, hit.similarity)
            } else {
                existing.rrfScore += rrf
                existing.bestRawSim = maxOf(existing.bestRawSim, hit.similarity)
            }
        }

        val candidates = ArrayList<GroundedContextChunk>(fusedByKey.size + vaultHits.size)
        val coveredUris = HashSet<String>(directlyPinnedUris)
        for (item in fusedByKey.values) {
            val pinBoost = if (item.uri in pinnedUris) 0.015f else 0f
            val finalScore = item.rrfScore + pinBoost + (item.bestRawSim * 0.02f) + (lexicalBoost(item.text, item.title) * 0.05f)
            candidates.add(
                GroundedContextChunk(
                    sourceUri = item.uri,
                    title = item.title,
                    text = item.text,
                    score = finalScore,
                    chunkIndex = item.chunkIndex,
                    sectionLabel = extractSectionLabel(item.text, item.chunkIndex)
                )
            )
            coveredUris.add(item.uri)
        }

        for (hit in vaultHits) {
            if (candidates.size >= maxChunks * 3) break
            if (hit.uri in coveredUris) continue
            val localPath = KnowledgeUri.extractLocalPath(hit.uri)
            val richBody = readExcerptForQa(localPath, fallback = hit.snippet)
            if (richBody.isBlank()) continue
            candidates.add(
                GroundedContextChunk(
                    sourceUri = hit.uri,
                    title = hit.title,
                    text = richBody,
                    score = (1.0f / (rrfK + 20)) + (lexicalBoost(richBody, hit.title) * 0.05f),
                    chunkIndex = 0,
                    sectionLabel = extractSectionLabel(richBody, 0)
                )
            )
            coveredUris.add(hit.uri)
        }

        runCatching {
            val kgStore = KnowledgeGraphStore.getInstance(appCtx)
            val temporalRange = TemporalQueryParser.scanDateRange(query)
            if (temporalRange != null) {
                val temporalEntities = kgStore.getContentEntitiesInDateRange(temporalRange, limit = 24)
                for (ent in temporalEntities) {
                    if (isScopedWorkspace && ent.id !in candidateUris) continue
                    if (ent.id in coveredUris) continue
                    val fullText = store.getDocumentFullText(ent.id, profile.knowledgeModelId)
                        ?.takeIf { it.isNotBlank() }
                        ?: ent.description.takeIf { it.isNotBlank() }
                        ?: continue
                    candidates.add(
                        GroundedContextChunk(
                            sourceUri = ent.id,
                            title = ent.label.ifBlank { KnowledgeUri.displayLabel(ent.id) },
                            text = fullText,
                            score = 0.22f + lexicalBoost(fullText, ent.label),
                            chunkIndex = 0,
                            sectionLabel = "Date: ${temporalRange.matchedExpression}"
                        )
                    )
                    coveredUris.add(ent.id)
                }
            }

            val seedUris = candidates.sortedByDescending { it.score }.take(6).map { it.sourceUri }.distinct()
            if (seedUris.isNotEmpty()) {
                val graphHits = kgStore.getNeighborhood(seedIds = seedUris, maxDepth = 1, maxNodes = 20)
                for (hit in graphHits) {
                    val uri = hit.entity.sourceUri.ifBlank { hit.entity.id }
                    if (isScopedWorkspace && uri !in candidateUris) continue
                    if (uri in coveredUris) continue
                    val fullText = store.getDocumentFullText(uri, profile.knowledgeModelId)
                        ?.takeIf { it.isNotBlank() }
                        ?: hit.entity.description.takeIf { it.isNotBlank() }
                        ?: continue
                    candidates.add(
                        GroundedContextChunk(
                            sourceUri = uri,
                            title = hit.entity.label.ifBlank { KnowledgeUri.displayLabel(uri) },
                            text = fullText,
                            score = 0.14f + (hit.relation.weight * 0.04f) + lexicalBoost(fullText, hit.entity.label),
                            chunkIndex = 0,
                            sectionLabel = "Linked (${hit.relation.relationType.wire})"
                        )
                    )
                    coveredUris.add(uri)
                }
            }
        }

        val rerankedCandidates = if (useReranker && candidates.size > 1) {
            val pool = candidates.sortedByDescending { it.score }.take((maxChunks * 4).coerceAtLeast(16))
            val rerankScores = runCatching {
                OnDeviceReranker.scorePassages(appCtx, query, pool.map { it.text })
            }.getOrNull()
            if (rerankScores != null && rerankScores.size == pool.size) {
                pool.mapIndexed { idx, chunk ->
                    chunk.copy(score = (rerankScores[idx] * 0.80f) + (chunk.score * 0.20f))
                }.sortedByDescending { it.score }
            } else {
                pool
            }
        } else {
            candidates.sortedByDescending { it.score }
        }

        val ragBudget = (maxChunks - pinnedDirectChunks.size).coerceAtLeast(1)
        val diverseRag = selectDiverseChunks(
            ranked = rerankedCandidates,
            limit = ragBudget,
            maxPerUri = MAX_CHUNKS_PER_URI
        )

        return (pinnedDirectChunks + diverseRag).take(maxChunks)
    }

    fun selectDiverseChunks(
        ranked: List<GroundedContextChunk>,
        limit: Int,
        maxPerUri: Int = MAX_CHUNKS_PER_URI,
        maxJaccardOverlap: Float = 0.68f
    ): List<GroundedContextChunk> {
        if (ranked.isEmpty() || limit <= 0) return emptyList()
        val selected = ArrayList<GroundedContextChunk>(limit)
        val selectedTokenSets = ArrayList<Set<String>>(limit)
        val perUriCount = HashMap<String, Int>()

        for (cand in ranked) {
            if (selected.size >= limit) break
            val uriCount = perUriCount[cand.sourceUri] ?: 0
            if (uriCount >= maxPerUri) continue

            val candTokens = cand.text.lowercase(Locale.US)
                .split(QaPromptBuilder.TOKEN_SPLIT_REGEX)
                .filter { it.length >= 3 }
                .toSet()

            val isNearDuplicate = candTokens.isNotEmpty() && selectedTokenSets.any { existing ->
                val intersection = candTokens.count { it in existing }
                val union = candTokens.size + existing.size - intersection
                union > 0 && (intersection.toFloat() / union.toFloat()) >= maxJaccardOverlap
            }
            if (isNearDuplicate) continue

            selected.add(cand)
            selectedTokenSets.add(candTokens)
            perUriCount[cand.sourceUri] = uriCount + 1
        }
        return selected
    }

    fun extractSectionLabel(chunkText: String, chunkIndex: Int): String? {
        val lines = chunkText.lineSequence().take(6)
        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.startsWith("section:", ignoreCase = true)) {
                val sec = trimmed.substringAfter(":").trim()
                if (sec.isNotEmpty()) return sec.take(36)
            }
            if (trimmed.startsWith("[") && trimmed.endsWith("]") && trimmed.length in 3..80) {
                return trimmed.substring(1, trimmed.length - 1).trim().take(36)
            }
        }
        PAGE_MARKER_REGEX.find(chunkText)?.let { match ->
            return "Page ${match.groupValues[1]}"
        }
        HEADING_REGEX.find(chunkText)?.let { match ->
            val heading = match.groupValues[1].trim()
            if (heading.isNotEmpty()) return heading.take(28)
        }
        return if (chunkIndex > 0) "Part ${chunkIndex + 1}" else null
    }

    private fun resolveTitleForUri(
        uri: String,
        hitByUri: Map<String, UnifiedKnowledgeHit>
    ): String {
        hitByUri[uri]?.title?.takeIf { it.isNotBlank() }?.let { return it }
        val localPath = KnowledgeUri.extractLocalPath(uri)
        if (!localPath.isNullOrBlank()) {
            return File(localPath).name.ifBlank { uri }
        }
        return uri
    }

    private fun readExcerptForQa(localPath: String?, fallback: String): String {
        if (localPath.isNullOrBlank()) return fallback
        val file = File(localPath)
        if (!file.exists() || !file.isFile || !file.canRead()) return fallback
        val ext = SidecarTagCodec.extractFileExtension(file.name)
        if (ext !in EXCERPT_TEXT_EXTENSIONS) return fallback
        return runCatching {
            val raw = UnifiedKnowledgeIndexer.readHeadUtf8(file, MAX_FILE_READ_CHARS * 4)
            val cleaned = if (ext == "md" || ext == "markdown") {
                KnowledgeVaultManager.parseMarkdownWithFrontmatter(raw, file.nameWithoutExtension).body
            } else {
                raw
            }
            cleaned.trim().take(MAX_FILE_READ_CHARS).ifBlank { fallback }
        }.getOrDefault(fallback)
    }
}
