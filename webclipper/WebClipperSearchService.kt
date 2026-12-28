package com.amresalehin.emregallery.pkm.webclipper

import android.content.Context
import com.amresalehin.emregallery.intelligence.semantic.MediaKnowledgeEmbedder
import com.amresalehin.emregallery.intelligence.semantic.MediaKnowledgeStore
import com.amresalehin.emregallery.intelligence.semantic.SemanticIndexingSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.max
import com.amresalehin.emregallery.pkm.vault.KnowledgeUri

internal object WebClipperSearchService : WebClipperSearchContract {

    override suspend fun searchClips(
        context: Context,
        scopedClips: List<WebClipRecord>,
        query: String,
        mode: BookmarkSearchMode): List<Pair<WebClipRecord, String?>> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@withContext scopedClips.map { it to null }
        val appCtx = context.applicationContext
        val byUri = scopedClips.associateBy { KnowledgeUri.forNote(it.file.absolutePath) }
        val candidateUris = byUri.keys
        val profile = SemanticIndexingSettings.getSelectedProfile(appCtx)
        val store = MediaKnowledgeStore.getInstance(appCtx)

        // Fast in-memory metadata match (zero disk I/O)
        val metaMatches = searchClipsMetadataOnly(scopedClips, trimmed)
        val ftsHits = if (candidateUris.isNotEmpty()) {
            runCatching {
                store.searchLexicalChunks(
                    query = trimmed,
                    modelId = profile.knowledgeModelId,
                    candidateUris = candidateUris,
                    limit = 60,
                    maxChunksPerUri = 1
                )
            }.getOrDefault(emptyList())
        } else {
            emptyList()
        }

        if (mode == BookmarkSearchMode.KEYWORD) {
            if (ftsHits.isNotEmpty() || scopedClips.size > 150) {
                val seen = LinkedHashSet<String>()
                val combined = ArrayList<Pair<WebClipRecord, String?>>()
                metaMatches.forEach { clip ->
                    if (seen.add(clip.file.absolutePath)) combined.add(clip to null)
                }
                ftsHits.forEach { hit ->
                    val clip = byUri[hit.mediaUri] ?: return@forEach
                    if (seen.add(clip.file.absolutePath)) {
                        val s = hit.chunkText.replace(Regex("\\s+"), " ").trim().take(160)
                        combined.add(clip to if (s.isNotBlank()) "…$s…" else null)
                    }
                }
                return@withContext combined
            }
            // Small unindexed library fallback
            return@withContext searchClipsFullText(scopedClips, trimmed)
        }

        val queryVec = runCatching {
            MediaKnowledgeEmbedder.embedQuery(appCtx, trimmed, profile)
        }.getOrNull()

        val semanticHits = if (queryVec != null && queryVec.isNotEmpty() && candidateUris.isNotEmpty()) {
            runCatching {
                store.searchSimilarChunks(
                    queryEmbedding = queryVec,
                    candidateUris = candidateUris,
                    minSimilarity = 0.22f,
                    limit = 40,
                    maxChunksPerUri = 1,
                    modelId = profile.knowledgeModelId
                )
            }.getOrDefault(emptyList())
        } else {
            emptyList()
        }

        if (mode == BookmarkSearchMode.SEMANTIC) {
            if (semanticHits.isNotEmpty()) {
                return@withContext semanticHits.mapNotNull { hit ->
                    val clip = byUri[hit.mediaUri] ?: return@mapNotNull null
                    val snippet = hit.chunkText.replace(Regex("\\s+"), " ").trim().take(160)
                    clip to if (snippet.isNotBlank()) "…$snippet…" else null
                }
            }
            // Graceful fallback when local embedding model isn't downloaded or indexed yet
            return@withContext if (ftsHits.isNotEmpty() || scopedClips.size > 150) {
                metaMatches.map { it to null } + ftsHits.mapNotNull { hit ->
                    val clip = byUri[hit.mediaUri] ?: return@mapNotNull null
                    if (metaMatches.any { it.file.absolutePath == clip.file.absolutePath }) return@mapNotNull null
                    val s = hit.chunkText.replace(Regex("\\s+"), " ").trim().take(160)
                    clip to if (s.isNotBlank()) "…$s…" else null
                }
            } else {
                searchClipsFullText(scopedClips, trimmed)
            }
        }

        // HYBRID: Reciprocal Rank Fusion (k = 60) over metadata + FTS4 lexical + dense semantic (no full-file disk scan)
        val keywordResults = if (ftsHits.isEmpty() && semanticHits.isEmpty() && scopedClips.size <= 150) {
            searchClipsFullText(scopedClips, trimmed)
        } else {
            metaMatches.map { it to null }
        }

        val rrfK = 60f
        val scores = LinkedHashMap<String, Float>()
        val snippets = HashMap<String, String?>()
        val clipByPath = scopedClips.associateBy { it.file.absolutePath }

        keywordResults.forEachIndexed { idx, (clip, snip) ->
            val path = clip.file.absolutePath
            scores[path] = (scores[path] ?: 0f) + 1.2f / (rrfK + idx + 1)
            if (snip != null && !snippets.containsKey(path)) snippets[path] = snip
        }
        ftsHits.forEachIndexed { idx, hit ->
            val clip = byUri[hit.mediaUri] ?: return@forEachIndexed
            val path = clip.file.absolutePath
            scores[path] = (scores[path] ?: 0f) + 1.0f / (rrfK + idx + 1)
            if (!snippets.containsKey(path)) {
                val s = hit.chunkText.replace(Regex("\\s+"), " ").trim().take(160)
                if (s.isNotBlank()) snippets[path] = "…$s…"
            }
        }
        semanticHits.forEachIndexed { idx, hit ->
            val clip = byUri[hit.mediaUri] ?: return@forEachIndexed
            val path = clip.file.absolutePath
            scores[path] = (scores[path] ?: 0f) + 1.1f / (rrfK + idx + 1)
            if (!snippets.containsKey(path)) {
                val s = hit.chunkText.replace(Regex("\\s+"), " ").trim().take(160)
                if (s.isNotBlank()) snippets[path] = "…$s…"
            }
        }

        scores.entries
            .sortedByDescending { it.value }
            .mapNotNull { (path, _) -> clipByPath[path]?.let { it to snippets[path] } }
    }

    private fun searchClipsMetadataOnly(
        scopedClips: List<WebClipRecord>,
        query: String
    ): List<WebClipRecord> {
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) return scopedClips
        val tokens = q.split(Regex("\\s+")).filter { it.isNotBlank() }
        return scopedClips.filter { clip ->
            val metaHaystack = "${clip.title} ${clip.domain} ${clip.url.orEmpty()} ${clip.summary.orEmpty()} ${clip.author.orEmpty()} ${clip.tags.joinToString(" ")}".lowercase(Locale.ROOT)
            tokens.all { metaHaystack.contains(it) }
        }
    }

    override fun searchClipsFullText(
        scopedClips: List<WebClipRecord>,
        query: String
    ): List<Pair<WebClipRecord, String?>> {
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) return scopedClips.map { it to null }
        val tokens = q.split(Regex("\\s+")).filter { it.isNotBlank() }
        val results = ArrayList<Pair<WebClipRecord, String?>>()
        for (clip in scopedClips) {
            val metaHaystack = "${clip.title} ${clip.domain} ${clip.url.orEmpty()} ${clip.summary.orEmpty()} ${clip.author.orEmpty()} ${clip.tags.joinToString(" ")}".lowercase(Locale.ROOT)
            if (tokens.all { metaHaystack.contains(it) }) {
                results.add(clip to null)
                continue
            }
            val body = WebClipperStorageDao.readClipBody(clip.file)
            val lowerBody = body.lowercase(Locale.ROOT)
            if (tokens.all { lowerBody.contains(it) }) {
                val idx = lowerBody.indexOf(tokens.first())
                val start = max(0, idx - 45)
                val end = minOf(body.length, idx + 115)
                val snippet = body.substring(start, end)
                    .replace(Regex("\\s+"), " ")
                    .trim()
                results.add(clip to "…$snippet…")
            }
        }
        return results
    }

}
