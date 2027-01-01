package com.amresalehin.emre.ai.documents

import android.content.Context
import com.amresalehin.emre.ai.embeddings.MediaKnowledgeStore
import com.amresalehin.emre.ai.embeddings.SemanticIndexingSettings
import java.io.File
import java.util.Locale
import com.amresalehin.emre.ai.research.ResearchQueryFilters
import com.amresalehin.emre.ai.research.ResearchReranker
import com.amresalehin.emre.ai.agent.*
import com.amresalehin.emre.notes.*

/** Hybrid RRF fusion and multi-root lexical + semantic vault search for [UnifiedKnowledgeIndexer]. */
internal object UnifiedKnowledgeSearchEngine {

    private const val MAX_SEARCH_DIRS = Int.MAX_VALUE

    private const val MAX_SEARCH_DEPTH = Int.MAX_VALUE

    private const val MAX_SEARCH_FILES = Int.MAX_VALUE

    private val WHITESPACE_REGEX = Regex("\\s+")

    /**
     * Reciprocal Rank Fusion (RRF) combining ranked lexical hits and ranked semantic hits.
     *
     * Formula: `score(d) = lexicalWeight / (k + rank_lex) + semanticWeight / (k + rank_sem)`
     */
    fun fuseLexicalAndSemantic(
        lexicalRanked: List<UnifiedKnowledgeHit>,
        semanticRanked: List<UnifiedKnowledgeHit>,
        k: Float = UnifiedKnowledgePolicy.DEFAULT_RRF_K,
        lexicalWeight: Float = 1.0f,
        semanticWeight: Float = 1.0f,
        limit: Int = 500
    ): List<UnifiedKnowledgeHit> {
        val byUri = LinkedHashMap<String, UnifiedKnowledgeHit>()

        lexicalRanked.forEachIndexed { idx, hit ->
            val rank = idx + 1
            val rrf = lexicalWeight / (k + rank)
            val existing = byUri[hit.uri]
            if (existing == null) {
                byUri[hit.uri] = hit.copy(fusedScore = rrf, lexicalRank = rank)
            } else {
                byUri[hit.uri] = existing.copy(
                    fusedScore = existing.fusedScore + rrf,
                    lexicalRank = minOf(existing.lexicalRank ?: rank, rank),
                    snippet = existing.snippet.ifBlank { hit.snippet }
                )
            }
        }

        semanticRanked.forEachIndexed { idx, hit ->
            val rank = idx + 1
            val rrf = semanticWeight / (k + rank)
            val existing = byUri[hit.uri]
            if (existing == null) {
                byUri[hit.uri] = hit.copy(fusedScore = rrf, semanticRank = rank)
            } else {
                byUri[hit.uri] = existing.copy(
                    fusedScore = existing.fusedScore + rrf,
                    semanticRank = minOf(existing.semanticRank ?: rank, rank),
                    snippet = existing.snippet.ifBlank { hit.snippet }
                )
            }
        }

        return byUri.values
            .sortedByDescending { it.fusedScore }
            .take(limit)
    }

    /**
     * Searches the local Markdown Vault (notes, clips, daily notes) and indexed local folders.
     * When [query] is blank, returns the most recently modified notes/docs.
     */
    fun searchVaultAndIndexedDocs(
        context: Context,
        query: String,
        limit: Int = 200
    ): List<UnifiedKnowledgeHit> {
        val appCtx = context.applicationContext
        val tuning = KnowledgeIndexingSettings.load(appCtx)
        val effectiveIgnored = tuning.effectiveIgnoredDirectories
        val effectiveExtensions = tuning.effectiveExtensions
        val maxFileSizeBytes = tuning.maxFileSizeBytes

        val parsedResearchQuery = ResearchQueryFilters.parse(query)
        val effectiveSearchQuery = parsedResearchQuery.cleanQuery
        val tokens = effectiveSearchQuery.lowercase(Locale.ROOT)
            .split(WHITESPACE_REGEX)
            .filter { it.isNotBlank() }

        val seenPaths = HashSet<String>()
        val candidates = ArrayList<Pair<Long, UnifiedKnowledgeHit>>()

        // 1. Primary: instant SQLite FTS4 + BM25 search across ALL indexed documents
        // with Khoj query filter enforcement (`dt>=`, `file:`, `+"exact"`, `-"exclude"`).
        if (tokens.isNotEmpty()) {
            val profile = SemanticIndexingSettings.getSelectedProfile(appCtx)
            val ftsHits = runCatching {
                MediaKnowledgeStore.getInstance(appCtx).searchLexicalChunks(
                    query = effectiveSearchQuery,
                    modelId = profile.knowledgeModelId,
                    limit = (limit * 3).coerceAtLeast(36),
                    maxChunksPerUri = 1
                )
            }.getOrDefault(emptyList())
            val vaultRootPath = runCatching {
                KnowledgeVaultManager.resolveVaultRoot(appCtx).absolutePath
            }.getOrDefault("")
            val includeMediaHits = MediaKnowledgeBridge.isMediaKnowledgeEnabled(tuning)
            for (hit in ftsHits) {
                val localPath = KnowledgeUri.extractLocalPath(hit.mediaUri)
                if (localPath == null) {
                    if (includeMediaHits && KnowledgeUri.kindOf(hit.mediaUri) == KnowledgeKind.MEDIA && seenPaths.add(hit.mediaUri)) {
                        val snippet = hit.chunkText
                            .replace(WHITESPACE_REGEX, " ")
                            .trim()
                            .take(180)
                        val title = hit.chunkText.lineSequence()
                            .firstOrNull { it.startsWith("# ") }
                            ?.removePrefix("# ")
                            ?.trim()
                            ?.takeIf { it.isNotBlank() }
                            ?: hit.chunkText.lineSequence()
                                .firstOrNull { it.startsWith("sourceDocument:") }
                                ?.removePrefix("sourceDocument:")
                                ?.trim()
                                ?.takeIf { it.isNotBlank() }
                            ?: hit.mediaUri.substringAfterLast('/')
                        candidates.add(
                            System.currentTimeMillis() to UnifiedKnowledgeHit(
                                uri = hit.mediaUri,
                                kind = KnowledgeKind.MEDIA,
                                title = title,
                                snippet = snippet,
                                fusedScore = hit.similarity + 0.5f,
                                tags = emptyList()
                            )
                        )
                    }
                    continue
                }
                val file = File(localPath)
                if (!file.exists() || !file.isFile) continue
                if (parsedResearchQuery.hasFilters && !ResearchQueryFilters.matches(
                        parsed = parsedResearchQuery,
                        filePath = file.absolutePath,
                        content = "${file.name}\n${hit.chunkText}",
                        modifiedAtMillis = file.lastModified()
                    )
                ) continue
                if (!seenPaths.add(file.absolutePath)) continue
                val ext = SidecarTagCodec.extractFileExtension(file.name)
                val isNote = (ext == "md" || ext == "markdown" || ext == "org") &&
                    vaultRootPath.isNotBlank() && UnifiedKnowledgePolicy.isPathInsideRoot(file.absolutePath, vaultRootPath)
                val kind = if (isNote) KnowledgeKind.NOTE else KnowledgeKind.FILE
                val snippet = hit.chunkText
                    .replace(WHITESPACE_REGEX, " ")
                    .trim()
                    .take(180)
                candidates.add(
                    file.lastModified() to UnifiedKnowledgeHit(
                        uri = hit.mediaUri,
                        kind = kind,
                        title = file.name,
                        snippet = snippet,
                        fusedScore = hit.similarity + 0.5f,
                        tags = SidecarTagCodec.extractFilenameTags(file.name)
                    )
                )
            }
            if (candidates.size >= limit) {
                return ResearchReranker.rerankUnifiedHits(
                    query = query,
                    hits = candidates,
                    limit = limit,
                    hasExplicitDateFilter = parsedResearchQuery.dateBounds != null
                )
            }
        }

        val roots = KnowledgeVaultManager.getAllKnowledgeRoots(appCtx)
        if (roots.isEmpty()) {
            return candidates
                .sortedWith(compareByDescending<Pair<Long, UnifiedKnowledgeHit>> { it.second.fusedScore }.thenByDescending { it.first })
                .take(limit)
                .map { it.second }
        }
        val visitedDirs = HashSet<String>()
        var scannedDirs = 0
        var scannedFiles = 0
        for ((root, isVaultRoot) in roots) {
            if (scannedDirs >= MAX_SEARCH_DIRS || scannedFiles >= MAX_SEARCH_FILES) break
            if (!root.exists() || !root.isDirectory) continue
            val stack = ArrayDeque<Pair<File, Int>>()
            stack.add(root to 0)
            while (stack.isNotEmpty() && scannedDirs < MAX_SEARCH_DIRS && scannedFiles < MAX_SEARCH_FILES) {
                val (dir, depth) = stack.removeFirst()
                val canonicalDir = runCatching { dir.canonicalPath }.getOrDefault(dir.absolutePath)
                if (!visitedDirs.add(canonicalDir)) continue
                scannedDirs++
                val children = dir.listFiles() ?: continue
                for (child in children) {
                    if (scannedFiles >= MAX_SEARCH_FILES) break
                    if (child.isDirectory) {
                        if (depth < MAX_SEARCH_DEPTH && !UnifiedKnowledgePolicy.isIgnoredDirectoryName(child.name, effectiveIgnored)) {
                            stack.add(child to (depth + 1))
                        }
                        continue
                    }
                    val ext = SidecarTagCodec.extractFileExtension(child.name)
                    if (ext !in effectiveExtensions || child.length() > maxFileSizeBytes) continue
                    if (!seenPaths.add(child.absolutePath)) continue
                    scannedFiles++

                    val rawText = when (ext) {
                        "md", "markdown", "txt", "org", "json", "csv", "log" -> {
                            UnifiedKnowledgePolicy.readHeadUtf8(child, UnifiedKnowledgePolicy.SEARCH_HEAD_BYTES)
                        }
                        else -> ""
                    }
                    val parsed = if (ext == "md" || ext == "markdown") {
                        KnowledgeVaultManager.parseMarkdownWithFrontmatter(rawText, child.nameWithoutExtension)
                    } else {
                        null
                    }
                    val sidecar = SidecarTagCodec.readFileSidecar(child)
                    val title = parsed?.metadata?.title ?: child.name
                    val body = parsed?.body ?: rawText
                    val tags = (
                        parsed?.metadata?.tags.orEmpty() +
                            sidecar?.tags?.map { it.title }.orEmpty() +
                            SidecarTagCodec.extractFilenameTags(child.name)
                    ).distinct()
                    val lowerTitle = title.lowercase(Locale.ROOT)
                    val lowerBody = body.lowercase(Locale.ROOT)
                    val searchable = buildString(lowerTitle.length + child.name.length + lowerBody.length + 64) {
                        append(lowerTitle).append(' ')
                        append(child.name.lowercase(Locale.ROOT)).append(' ')
                        if (tags.isNotEmpty()) append(tags.joinToString(" ").lowercase(Locale.ROOT)).append(' ')
                        sidecar?.description?.takeIf { it.isNotBlank() }?.let {
                            append(it.lowercase(Locale.ROOT)).append(' ')
                        }
                        append(lowerBody)
                    }

                    val score: Float
                    val snippet: String
                    if (tokens.isEmpty()) {
                        score = 1.0f
                        snippet = body.take(220).replace(WHITESPACE_REGEX, " ").trim().take(160)
                    } else {
                        val matchedTokens = tokens.count { it in searchable }
                        if (matchedTokens == 0) continue
                        val titleHits = tokens.count { it in lowerTitle }
                        score = (matchedTokens.toFloat() / tokens.size.toFloat()) + (titleHits * 0.5f)
                        val firstTok = tokens.firstOrNull { it in lowerBody }
                        snippet = if (firstTok != null) {
                            val idx = lowerBody.indexOf(firstTok)
                            val start = (idx - 40).coerceAtLeast(0)
                            val end = (idx + 120).coerceAtMost(body.length)
                            body.substring(start, end).replace(WHITESPACE_REGEX, " ").trim()
                        } else {
                            body.take(220).replace(WHITESPACE_REGEX, " ").trim().take(160)
                        }
                    }

                    if (parsedResearchQuery.hasFilters && !ResearchQueryFilters.matches(
                            parsed = parsedResearchQuery,
                            filePath = child.absolutePath,
                            content = "$title\n$body",
                            modifiedAtMillis = child.lastModified()
                        )
                    ) continue
                    val kind = if (isVaultRoot && (ext == "md" || ext == "markdown" || ext == "org")) KnowledgeKind.NOTE else KnowledgeKind.FILE
                    val uri = if (kind == KnowledgeKind.NOTE) {
                        KnowledgeUri.forNote(child.absolutePath)
                    } else {
                        KnowledgeUri.forFile(child.absolutePath)
                    }
                    candidates.add(
                        child.lastModified() to UnifiedKnowledgeHit(
                            uri = uri,
                            kind = kind,
                            title = title,
                            snippet = snippet,
                            fusedScore = score,
                            tags = tags
                        )
                    )
                }
            }
        }

        return ResearchReranker.rerankUnifiedHits(
            query = query,
            hits = candidates,
            limit = limit,
            hasExplicitDateFilter = parsedResearchQuery.dateBounds != null
        )
    }
}
