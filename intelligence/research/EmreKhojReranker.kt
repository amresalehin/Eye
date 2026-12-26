package com.amresalehin.emregallery.intelligence.research

import com.amresalehin.emregallery.pkm.vault.UnifiedKnowledgeHit
import java.util.Locale
import kotlin.math.ln

/**
 * Optional pluggable Stage-2 cross-encoder scorer (e.g., local ONNX ms-marco-MiniLM reranker).
 * Return a relevance score in [0f, 1f] for a (query, documentText) pair.
 */
fun interface EmreCrossEncoderScorer {
    fun score(query: String, documentText: String): Float
}

data class KhojRerankCandidate<T>(
    val payload: T,
    val title: String,
    val text: String,
    val baseScore: Float,
    val modifiedAtMillis: Long = 0L
)

/**
 * Mobile-optimized Stage-2 reranker ported from Khoj's two-stage bi-encoder + cross-encoder
 * retrieval pipeline (`search_type/text_search.py` & `processor/conversation/utils.py`).
 *
 * Combines:
 * 1. Base Stage-1 score (SQLite Int8 cosine similarity / FTS4 BM25)
 * 2. Exact query phrase & contiguous bigram overlap
 * 3. Heading-ancestry (`section:` metadata) and title match boost
 * 4. Distinct non-stopword query term coverage
 * 5. Gentle logarithmic recency boost (disabled when explicit historical date filters are active)
 * 6. Optional pluggable ONNX [EmreCrossEncoderScorer] when installed on device
 */
object EmreKhojReranker {

    @Volatile
    var customCrossEncoder: EmreCrossEncoderScorer? = null

    private val TOKEN_SPLIT_REGEX = Regex("""[^\p{L}\p{N}]+""")
    private val SECTION_LINE_REGEX = Regex("""(?im)^section:\s*(.+)$""")
    private val STOPWORDS = setOf(
        "the", "a", "an", "and", "or", "of", "to", "in", "on", "for", "with", "at",
        "by", "from", "is", "are", "was", "were", "be", "been", "this", "that", "it", "as"
    )

    fun <T> rerank(
        query: String,
        candidates: List<KhojRerankCandidate<T>>,
        limit: Int = candidates.size,
        applyRecencyBoost: Boolean = true,
        nowMillis: Long = System.currentTimeMillis()
    ): List<Pair<T, Float>> {
        if (candidates.isEmpty()) return emptyList()
        val cleanQuery = EmreKhojQueryFilters.parse(query).cleanQuery.trim()
        val lowerQuery = cleanQuery.lowercase(Locale.ROOT)
        val queryTerms = tokenize(lowerQuery).filter { it.length >= 2 && it !in STOPWORDS }.distinct()
        val bigrams = if (queryTerms.size >= 2) {
            queryTerms.zipWithNext { a, b -> "$a $b" }
        } else {
            emptyList()
        }
        val crossEncoder = customCrossEncoder

        val maxBase = candidates.maxOfOrNull { it.baseScore }?.coerceAtLeast(0.0001f) ?: 1f

        return candidates.map { item ->
            val normalizedBase = (item.baseScore / maxBase).coerceIn(0f, 1.5f)
            val lowerTitle = item.title.lowercase(Locale.ROOT)
            val lowerText = item.text.lowercase(Locale.ROOT)
            val sectionHeader = SECTION_LINE_REGEX.find(item.text)?.groupValues?.getOrNull(1)
                ?.lowercase(Locale.ROOT).orEmpty()
            val combined = "$lowerTitle $sectionHeader $lowerText"

            // Exact phrase boost
            val exactPhraseBoost = if (lowerQuery.length >= 4 && lowerQuery in combined) 0.45f else 0f

            // Contiguous bigram boost
            val bigramBoost = if (bigrams.isNotEmpty()) {
                val hits = bigrams.count { it in combined }
                0.25f * (hits.toFloat() / bigrams.size.toFloat())
            } else 0f

            // Title + heading-ancestry boost
            val titleAndHeadingBoost = if (queryTerms.isNotEmpty()) {
                val titleHits = queryTerms.count { it in lowerTitle }
                val sectionHits = if (sectionHeader.isNotBlank()) queryTerms.count { it in sectionHeader } else 0
                val ratio = ((titleHits + sectionHits).toFloat() / (queryTerms.size * 2f)).coerceAtMost(1f)
                0.35f * ratio
            } else 0f

            // Distinct term coverage boost
            val coverageBoost = if (queryTerms.isNotEmpty()) {
                val covered = queryTerms.count { it in combined }
                0.30f * (covered.toFloat() / queryTerms.size.toFloat())
            } else 0f

            // Gentle logarithmic recency boost (max +0.12 for very recent notes)
            val recencyBoost = if (applyRecencyBoost && item.modifiedAtMillis > 0L) {
                val ageDays = ((nowMillis - item.modifiedAtMillis).coerceAtLeast(0L)) / 86_400_000.0
                (0.12 / (1.0 + ln(1.0 + ageDays / 7.0))).toFloat()
            } else 0f

            // Optional ONNX cross-encoder score blend
            val crossScore = if (crossEncoder != null && cleanQuery.isNotBlank()) {
                runCatching { crossEncoder.score(cleanQuery, item.text).coerceIn(0f, 1f) }.getOrNull()
            } else null

            val heuristicScore = normalizedBase +
                exactPhraseBoost +
                bigramBoost +
                titleAndHeadingBoost +
                coverageBoost +
                recencyBoost

            val finalScore = if (crossScore != null) {
                (heuristicScore * 0.45f) + (crossScore * 1.35f)
            } else {
                heuristicScore
            }

            item.payload to finalScore
        }
            .sortedByDescending { it.second }
            .take(limit.coerceAtLeast(0))
    }

    fun rerankUnifiedHits(
        query: String,
        hits: List<Pair<Long, UnifiedKnowledgeHit>>,
        limit: Int,
        hasExplicitDateFilter: Boolean = false
    ): List<UnifiedKnowledgeHit> {
        if (hits.isEmpty()) return emptyList()
        val wrapped = hits.map { (mtime, hit) ->
            KhojRerankCandidate(
                payload = hit,
                title = hit.title,
                text = "${hit.title}\n${hit.tags.joinToString(" ")}\n${hit.snippet}",
                baseScore = hit.fusedScore,
                modifiedAtMillis = mtime
            )
        }
        return rerank(
            query = query,
            candidates = wrapped,
            limit = limit,
            applyRecencyBoost = !hasExplicitDateFilter
        ).map { (hit, score) ->
            hit.copy(fusedScore = score)
        }
    }

    private fun tokenize(text: String): List<String> =
        TOKEN_SPLIT_REGEX.split(text).filter { it.isNotBlank() }
}
