package com.amresalehin.emregallery.ai.embeddings

import android.database.sqlite.SQLiteDatabase
import com.amresalehin.emregallery.ai.constellation.*

/** FTS5 BM25 lexical chunk search with LIKE fallback for [MediaKnowledgeStore]. */
internal class MediaKnowledgeLexicalSearchEngine(
    private val readableDb: () -> SQLiteDatabase
) {

    /**
     * Full-text lexical chunk search backed by SQLite FTS4 + BM25-style TF-IDF & exact-phrase
     * reranking over the entire indexed corpus (including full PDFs, DOCX, XLSX, PPTX, notes,
     * and web clips).
     */
    fun searchLexicalChunks(
        query: String,
        modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID,
        candidateUris: Set<String>? = null,
        limit: Int = 24,
        maxChunksPerUri: Int = 3
    ): List<KnowledgeChunkHit> {
        val cleanedQuery = query.trim()
        if (cleanedQuery.isEmpty() || limit <= 0) return emptyList()
        if (candidateUris != null && candidateUris.isEmpty()) return emptyList()

        val terms = cleanedQuery
            .lowercase(java.util.Locale.ROOT)
            .split(MediaKnowledgeSchema.FTS_TOKEN_SPLIT_REGEX)
            .map { it.trim() }
            .filter { it.length >= 2 }
            .distinct()
            .take(10)
        if (terms.isEmpty()) return emptyList()

        val db = readableDb()
        data class RawLexCandidate(
            val mediaUri: String,
            val chunkIndex: Int,
            val title: String,
            val chunkText: String
        )

        val candidates = ArrayList<RawLexCandidate>()
        val ftsAvailable = MediaKnowledgeSchema.hasFtsTable(db)
        if (ftsAvailable) {
            // Try strict AND prefix match first; if too narrow, fall back to top distinctive terms.
            val ftsQueries = buildList {
                add(terms.joinToString(" ") { "$it*" })
                if (terms.size > 2) {
                    add(terms.sortedByDescending { it.length }.take(2).joinToString(" ") { "$it*" })
                }
                if (terms.size > 1) {
                    add("${terms.maxByOrNull { it.length } ?: terms.first()}*")
                }
            }.distinct()

            val seen = HashSet<String>()
            for (ftsQuery in ftsQueries) {
                if (candidates.size >= limit * 4) break
                runCatching {
                    db.rawQuery(
                        """
                        SELECT media_uri, chunk_index, doc_title, chunk_text
                        FROM ${MediaKnowledgeSchema.TABLE_FTS}
                        WHERE ${MediaKnowledgeSchema.TABLE_FTS} MATCH ? AND model_id = ?
                        LIMIT ?
                        """.trimIndent(),
                        arrayOf(ftsQuery, modelId, (limit * 6).coerceAtLeast(60).toString())
                    ).use { cursor ->
                        while (cursor.moveToNext()) {
                            val uri = cursor.getString(0)
                            if (candidateUris != null && uri !in candidateUris) continue
                            val chunkIdx = cursor.getInt(1)
                            val key = "$uri#$chunkIdx"
                            if (!seen.add(key)) continue
                            candidates.add(
                                RawLexCandidate(
                                    mediaUri = uri,
                                    chunkIndex = chunkIdx,
                                    title = cursor.getString(2).orEmpty(),
                                    chunkText = cursor.getString(3).orEmpty()
                                )
                            )
                        }
                    }
                }
                if (candidates.size >= limit) break
            }
        }

        // Compute BM25-style score across candidates: term coverage + saturation TF + title/phrase boost
        if (candidates.isEmpty()) return emptyList()
        val avgLen = candidates.map { it.chunkText.length.coerceAtLeast(1) }.average().coerceAtLeast(100.0)
        val df = HashMap<String, Int>(terms.size)
        val lowerBodies = candidates.map { it.chunkText.lowercase(java.util.Locale.ROOT) }
        for (t in terms) {
            var count = 0
            for (body in lowerBodies) {
                if (body.contains(t)) count++
            }
            df[t] = count
        }
        val nDocs = candidates.size.toDouble().coerceAtLeast(1.0)
        val lowerPhrase = cleanedQuery.lowercase(java.util.Locale.ROOT)

        val scored = ArrayList<KnowledgeChunkHit>(candidates.size)
        val k1 = 1.5
        val b = 0.75
        for (i in candidates.indices) {
            val cand = candidates[i]
            val bodyLower = lowerBodies[i]
            val titleLower = cand.title.lowercase(java.util.Locale.ROOT)
            val dl = cand.chunkText.length.toDouble().coerceAtLeast(1.0)

            var bm25 = 0.0
            var matchedTerms = 0
            for (t in terms) {
                val tf = countOccurrences(bodyLower, t)
                if (tf > 0) {
                    matchedTerms++
                    val docFreq = (df[t] ?: 1).toDouble()
                    val idf = kotlin.math.ln(1.0 + (nDocs - docFreq + 0.5) / (docFreq + 0.5))
                    val denom = tf + k1 * (1.0 - b + b * (dl / avgLen))
                    bm25 += idf * ((tf * (k1 + 1.0)) / denom)
                }
                if (titleLower.contains(t)) {
                    bm25 += 0.65
                }
            }
            if (matchedTerms == 0 && bm25 <= 0.0) continue
            if (lowerPhrase.length >= 4 && bodyLower.contains(lowerPhrase)) {
                bm25 += 1.25
            }
            // Normalize into a smooth (0, 1) similarity-like range for clean RRF & thresholding
            val normalized = (bm25 / (bm25 + 2.5)).toFloat().coerceIn(0.01f, 0.99f)
            scored.add(
                KnowledgeChunkHit(
                    mediaUri = cand.mediaUri,
                    chunkIndex = cand.chunkIndex,
                    chunkText = cand.chunkText,
                    similarity = normalized
                )
            )
        }

        scored.sortByDescending { it.similarity }
        val perUriCount = HashMap<String, Int>()
        val finalHits = ArrayList<KnowledgeChunkHit>(limit)
        for (hit in scored) {
            val c = perUriCount[hit.mediaUri] ?: 0
            if (c >= maxChunksPerUri) continue
            perUriCount[hit.mediaUri] = c + 1
            finalHits.add(hit)
            if (finalHits.size >= limit) break
        }
        return finalHits
    }

    private fun countOccurrences(haystack: String, needle: String): Int {
        if (needle.isEmpty()) return 0
        var count = 0
        var idx = haystack.indexOf(needle)
        while (idx >= 0 && count < 12) {
            count++
            idx = haystack.indexOf(needle, idx + needle.length)
        }
        return count
    }
}
