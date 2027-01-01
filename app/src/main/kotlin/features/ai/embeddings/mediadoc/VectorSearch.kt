package com.amresalehin.emre.ai.embeddings

import com.amresalehin.emre.ai.gallery3d.*
import java.util.concurrent.Executors
import java.util.concurrent.Future



/** Dense vector similarity search (document, chunk, and pairwise graph similarity) for [MediaKnowledgeStore]. */
internal class MediaKnowledgeVectorSearchEngine(
    private val vectorCache: MediaKnowledgeVectorCache,
    private val documentDao: MediaKnowledgeDocumentDao
) {

    /**
     * Searches across all indexed media chunks in the full MediaStore and returns
     * the highest-scoring hit per media item.
     */
    fun searchSimilar(
        queryEmbedding: FloatArray,
        candidateUris: Set<String>? = null,
        minSimilarity: Float = SemanticSearchConstants.KNOWLEDGE_MIN_SIMILARITY,
        limit: Int = SemanticSearchConstants.DEFAULT_MAX_RESULTS,
        modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID
    ): List<KnowledgeSearchHit> {
        if (queryEmbedding.isEmpty()) return emptyList()
        val chunksByUri = vectorCache.loadAllChunkVectors(modelId)
        if (chunksByUri.isEmpty()) return emptyList()

        val qNorm = SemanticVectorMath.l2Normalize(queryEmbedding)
        if (qNorm.all { it == 0f }) return emptyList()
        val qQuant = SemanticVectorMath.quantizeInt8(qNorm)
        data class RawHit(val uri: String, val chunkIndex: Int, val similarity: Float)
        val uncapped = limit <= 0 || limit == Int.MAX_VALUE
        val topHits = ArrayList<RawHit>(if (uncapped) 128 else minOf(limit + 1, 256))
        var minTopSim = minSimilarity

        for ((uri, chunks) in chunksByUri) {
            if (candidateUris != null && uri !in candidateUris) continue
            var bestSim = Float.NEGATIVE_INFINITY
            var bestIdx = -1
            for (chunk in chunks) {
                if (chunk.embedding.dim != qQuant.dim) continue
                val sim = SemanticVectorMath.dotProductQuantized(qQuant, chunk.embedding)
                if (sim >= minTopSim && sim > bestSim) {
                    bestSim = sim
                    bestIdx = chunk.chunkIndex
                }
            }
            if (bestIdx >= 0) {
                if (uncapped) {
                    topHits.add(RawHit(uri = uri, chunkIndex = bestIdx, similarity = bestSim))
                } else {
                    var pos = topHits.size
                    while (pos > 0 && topHits[pos - 1].similarity < bestSim) {
                        pos--
                    }
                    if (pos < limit) {
                        topHits.add(pos, RawHit(uri = uri, chunkIndex = bestIdx, similarity = bestSim))
                        if (topHits.size > limit) {
                            topHits.removeAt(topHits.lastIndex)
                        }
                        if (topHits.size == limit) {
                            minTopSim = maxOf(minSimilarity, topHits.last().similarity)
                        }
                    }
                }
            }
        }
        if (uncapped) {
            topHits.sortByDescending { it.similarity }
        }
        if (topHits.isEmpty()) return emptyList()
        return topHits.map { hit ->
            KnowledgeSearchHit(
                mediaUri = hit.uri,
                similarity = hit.similarity
            )
        }
    }

    /**
     * Passage-level semantic chunk retrieval for RAG Q&A.
     *
     * Unlike [searchSimilar] (which collapses each document to a single hit and discards chunk text),
     * this returns up to [maxChunksPerUri] highest-scoring passages per document hydrated with their
     * exact stored `chunk_text`, so long PDFs and multi-section notes can be cited by passage.
     */
    fun searchSimilarChunks(
        queryEmbedding: FloatArray,
        candidateUris: Set<String>? = null,
        minSimilarity: Float = SemanticSearchConstants.KNOWLEDGE_MIN_SIMILARITY,
        limit: Int = 12,
        maxChunksPerUri: Int = 3,
        modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID
    ): List<KnowledgeChunkHit> {
        if (queryEmbedding.isEmpty() || limit <= 0) return emptyList()
        val chunksByUri = vectorCache.loadAllChunkVectors(modelId)
        if (chunksByUri.isEmpty()) return emptyList()

        val qNorm = SemanticVectorMath.l2Normalize(queryEmbedding)
        if (qNorm.all { it == 0f }) return emptyList()
        val qQuant = SemanticVectorMath.quantizeInt8(qNorm)

        data class ScoredChunk(val uri: String, val chunkIndex: Int, val similarity: Float)
        val perUriLimit = maxChunksPerUri.coerceAtLeast(1)
        val scored = ArrayList<ScoredChunk>(limit * 2)

        val activeCache = vectorCache.chunkCache?.takeIf { it.modelId == modelId }
        val ivf = if (candidateUris == null && activeCache != null) vectorCache.ensureIvfIndex(activeCache) else null

        if (ivf != null) {
            val probeBuckets = vectorCache.selectProbeBuckets(ivf, qQuant)
            val hitsByUri = HashMap<String, MutableList<ScoredChunk>>()
            for (bucket in probeBuckets) {
                for (posting in bucket) {
                    if (posting.embedding.dim != qQuant.dim) continue
                    val sim = SemanticVectorMath.dotProductQuantized(qQuant, posting.embedding)
                    if (sim >= minSimilarity) {
                        hitsByUri.getOrPut(posting.uri) { ArrayList(2) }
                            .add(ScoredChunk(uri = posting.uri, chunkIndex = posting.chunkIndex, similarity = sim))
                    }
                }
            }
            for (docHits in hitsByUri.values) {
                docHits.sortByDescending { it.similarity }
                scored.addAll(docHits.take(perUriLimit))
            }
        } else {
            for ((uri, chunks) in chunksByUri) {
                if (candidateUris != null && uri !in candidateUris) continue
                val docHits = ArrayList<ScoredChunk>(chunks.size)
                for (chunk in chunks) {
                    if (chunk.embedding.dim != qQuant.dim) continue
                    val sim = SemanticVectorMath.dotProductQuantized(qQuant, chunk.embedding)
                    if (sim >= minSimilarity) {
                        docHits.add(ScoredChunk(uri = uri, chunkIndex = chunk.chunkIndex, similarity = sim))
                    }
                }
                if (docHits.isNotEmpty()) {
                    docHits.sortByDescending { it.similarity }
                    scored.addAll(docHits.take(perUriLimit))
                }
            }
        }
        if (scored.isEmpty()) return emptyList()
        scored.sortByDescending { it.similarity }
        val top = scored.take(limit)

        val result = ArrayList<KnowledgeChunkHit>(top.size)
        for (item in top) {
            val text = documentDao.getChunkText(item.uri, item.chunkIndex, modelId) ?: continue
            if (text.isNotBlank()) {
                result.add(
                    KnowledgeChunkHit(
                        mediaUri = item.uri,
                        chunkIndex = item.chunkIndex,
                        chunkText = text,
                        similarity = item.similarity
                    )
                )
            }
        }
        return result
    }

    private fun isDocumentUri(uri: String): Boolean =
        uri.startsWith("note://") || uri.startsWith("file://") || uri.startsWith("web://")

    private fun isPhotoUri(uri: String): Boolean =
        uri.startsWith("content://")

    private fun maxPairwiseChunkSim(
        chunksA: Array<QuantizedVector>,
        chunksB: Array<QuantizedVector>
    ): Float {
        var best = Float.NEGATIVE_INFINITY
        for (i in chunksA.indices) {
            val a = chunksA[i]
            val dimA = a.dim
            for (j in chunksB.indices) {
                val b = chunksB[j]
                if (dimA != b.dim) continue
                val sim = SemanticVectorMath.dotProductQuantized(a, b)
                if (sim > best) best = sim
            }
        }
        return best
    }

    /**
     * Finds the top-[topK] semantically similar indexed documents for a single [sourceUri]
     * by comparing already-stored Int8 embeddings in memory (zero ONNX inference, fixed-size top-K).
     */
    fun findSimilarDocumentsForUri(
        sourceUri: String,
        modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID,
        onlyFilesAndNotes: Boolean = true,
        includeCrossModalPhotos: Boolean = true,
        topK: Int = 3,
        minSimilarity: Float = 0.60f
    ): List<Pair<String, Float>> {
        if (sourceUri.isBlank() || topK <= 0) return emptyList()
        val chunksByUri = vectorCache.loadAllChunkVectors(modelId)
        val rawSource = chunksByUri[sourceUri] ?: return emptyList()
        if (rawSource.isEmpty()) return emptyList()
        val sourceIsPhoto = isPhotoUri(sourceUri)
        val srcCount = minOf(rawSource.size, 3)
        val sourceVecs = Array(srcCount) { rawSource[it].embedding }

        val topUris = arrayOfNulls<String>(topK)
        val topSims = FloatArray(topK) { Float.NEGATIVE_INFINITY }
        var filled = 0
        var minTopSim = minSimilarity

        for ((candidateUri, candidateChunks) in chunksByUri) {
            if (candidateUri == sourceUri || candidateChunks.isEmpty()) continue
            val candIsDoc = isDocumentUri(candidateUri)
            val candIsPhoto = isPhotoUri(candidateUri)
            if (onlyFilesAndNotes) {
                val allowed = if (includeCrossModalPhotos) {
                    if (sourceIsPhoto) candIsDoc else (candIsDoc || candIsPhoto)
                } else {
                    candIsDoc
                }
                if (!allowed) continue
            }
            val candCount = minOf(candidateChunks.size, 3)
            var bestSim = Float.NEGATIVE_INFINITY
            for (i in 0 until srcCount) {
                val a = sourceVecs[i]
                val dimA = a.dim
                for (j in 0 until candCount) {
                    val b = candidateChunks[j].embedding
                    if (dimA != b.dim) continue
                    val sim = SemanticVectorMath.dotProductQuantized(a, b)
                    if (sim > bestSim) bestSim = sim
                }
            }
            if (bestSim < minTopSim) continue
            var pos = filled
            while (pos > 0 && topSims[pos - 1] < bestSim) {
                if (pos < topK) {
                    topSims[pos] = topSims[pos - 1]
                    topUris[pos] = topUris[pos - 1]
                }
                pos--
            }
            if (pos < topK) {
                topSims[pos] = bestSim
                topUris[pos] = candidateUri
                if (filled < topK) filled++
                if (filled == topK) {
                    minTopSim = maxOf(minSimilarity, topSims[topK - 1])
                }
            }
        }
        if (filled == 0) return emptyList()
        val out = ArrayList<Pair<String, Float>>(filled)
        for (i in 0 until filled) {
            val u = topUris[i] ?: continue
            out.add(u to topSims[i])
        }
        return out
    }

    /**
     * Computes top-[topK] cosine-similarity document pairs across all indexed documents
     * (uncapped by default) using already-cached Int8 chunk embeddings (zero ONNX inference).
     * Partitions non-photo items before photos so the entire photo-to-photo triangle is
     * skipped in O(1), and parallelizes across CPU cores for large vaults.
     * Returns deduplicated undirected pairs `(uriA, uriB, similarity)`.
     */
    fun findTopSimilarDocumentPairs(
        modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID,
        onlyFilesAndNotes: Boolean = true,
        includeCrossModalPhotos: Boolean = true,
        topK: Int = 3,
        minSimilarity: Float = 0.60f,
        maxDocs: Int = Int.MAX_VALUE
    ): List<Triple<String, String, Float>> {
        if (topK <= 0 || maxDocs <= 1) return emptyList()
        val chunksByUri = vectorCache.loadAllChunkVectors(modelId)
        if (chunksByUri.size < 2) return emptyList()

        fun sampleChunks(chunks: List<CachedChunkVector>, maxRep: Int): Array<QuantizedVector> {
            val n = chunks.size
            if (n <= maxRep) return Array(n) { chunks[it].embedding }
            return when (maxRep) {
                2 -> arrayOf(chunks[0].embedding, chunks[n - 1].embedding)
                else -> arrayOf(chunks[0].embedding, chunks[n / 2].embedding, chunks[n - 1].embedding)
            }
        }

        val initialCap = minOf(chunksByUri.size, maxDocs)
        val uriList = ArrayList<String>(initialCap)
        val vecList = ArrayList<Array<QuantizedVector>>(initialCap)
        val photoUris = ArrayList<String>()
        val photoVecs = ArrayList<Array<QuantizedVector>>()

        // 1. Non-photo documents/notes first (always participate in all pairs)
        for ((uri, chunks) in chunksByUri) {
            if (chunks.isEmpty()) continue
            if (!isDocumentUri(uri)) continue
            uriList.add(uri)
            vecList.add(sampleChunks(chunks, 3))
            if (uriList.size >= maxDocs) break
        }
        // 2. Non-document items: non-photo media go into non-photo partition, photos go into photo partition
        if (!onlyFilesAndNotes && uriList.size < maxDocs) {
            for ((uri, chunks) in chunksByUri) {
                if (chunks.isEmpty() || isDocumentUri(uri)) continue
                if (isPhotoUri(uri)) {
                    photoUris.add(uri)
                    photoVecs.add(sampleChunks(chunks, 3))
                } else {
                    uriList.add(uri)
                    vecList.add(sampleChunks(chunks, 3))
                    if (uriList.size >= maxDocs) break
                }
            }
        } else if (includeCrossModalPhotos && uriList.size < maxDocs) {
            for ((uri, chunks) in chunksByUri) {
                if (chunks.isEmpty() || !isPhotoUri(uri)) continue
                photoUris.add(uri)
                photoVecs.add(sampleChunks(chunks, 2))
            }
        }

        val nonPhotoCount = uriList.size
        val remaining = (maxDocs - nonPhotoCount).coerceAtLeast(0)
        val photosToAdd = minOf(photoUris.size, remaining)
        for (p in 0 until photosToAdd) {
            uriList.add(photoUris[p])
            vecList.add(photoVecs[p])
        }

        val m = uriList.size
        if (m < 2 || nonPhotoCount == 0) return emptyList()

        val uris = uriList.toTypedArray()
        val vecs = vecList.toTypedArray()
        val nbrIdx = IntArray(m * topK) { -1 }
        val nbrSim = FloatArray(m * topK) { Float.NEGATIVE_INFINITY }
        val nbrCount = IntArray(m)

        fun offerNeighborInto(
            tIdx: IntArray,
            tSim: FloatArray,
            tCount: IntArray,
            owner: Int,
            other: Int,
            sim: Float
        ) {
            val baseOff = owner * topK
            val count = tCount[owner]
            if (count == topK && sim <= tSim[baseOff + topK - 1]) return
            var pos = count
            while (pos > 0 && tSim[baseOff + pos - 1] < sim) {
                if (pos < topK) {
                    tSim[baseOff + pos] = tSim[baseOff + pos - 1]
                    tIdx[baseOff + pos] = tIdx[baseOff + pos - 1]
                }
                pos--
            }
            if (pos < topK) {
                tSim[baseOff + pos] = sim
                tIdx[baseOff + pos] = other
                if (count < topK) tCount[owner] = count + 1
            }
        }

        fun hasNeighbor(owner: Int, target: Int): Boolean {
            val baseOff = owner * topK
            val count = nbrCount[owner]
            for (k in 0 until count) {
                if (nbrIdx[baseOff + k] == target) return true
            }
            return false
        }

        // Partitioned upper triangle: i iterates ONLY [0, nonPhotoCount), skipping the entire
        // photo-to-photo triangle with zero wasted iterations. Parallelized for large vaults.
        val workers = if (nonPhotoCount >= 64) {
            Runtime.getRuntime().availableProcessors().coerceIn(2, 6)
        } else {
            1
        }
        if (workers == 1) {
            for (i in 0 until nonPhotoCount) {
                val chunksA = vecs[i]
                for (j in i + 1 until m) {
                    val sim = maxPairwiseChunkSim(chunksA, vecs[j])
                    if (sim >= minSimilarity) {
                        offerNeighborInto(nbrIdx, nbrSim, nbrCount, i, j, sim)
                        offerNeighborInto(nbrIdx, nbrSim, nbrCount, j, i, sim)
                    }
                }
            }
        } else {
            val pool = Executors.newFixedThreadPool(workers)
            try {
                val futures = ArrayList<Future<Triple<IntArray, FloatArray, IntArray>>>(workers)
                for (w in 0 until workers) {
                    futures.add(pool.submit<Triple<IntArray, FloatArray, IntArray>> {
                        val localIdx = IntArray(m * topK) { -1 }
                        val localSim = FloatArray(m * topK) { Float.NEGATIVE_INFINITY }
                        val localCount = IntArray(m)
                        var i = w
                        while (i < nonPhotoCount) {
                            if (Thread.currentThread().isInterrupted) break
                            val chunksA = vecs[i]
                            for (j in i + 1 until m) {
                                val sim = maxPairwiseChunkSim(chunksA, vecs[j])
                                if (sim >= minSimilarity) {
                                    offerNeighborInto(localIdx, localSim, localCount, i, j, sim)
                                    offerNeighborInto(localIdx, localSim, localCount, j, i, sim)
                                }
                            }
                            i += workers
                        }
                        Triple(localIdx, localSim, localCount)
                    })
                }
                for (f in futures) {
                    val (lIdx, lSim, lCount) = f.get()
                    for (owner in 0 until m) {
                        val c = lCount[owner]
                        if (c == 0) continue
                        val baseOff = owner * topK
                        for (k in 0 until c) {
                            offerNeighborInto(nbrIdx, nbrSim, nbrCount, owner, lIdx[baseOff + k], lSim[baseOff + k])
                        }
                    }
                }
            } finally {
                pool.shutdownNow()
            }
        }

        // Mutual-kNN boost: mutual pairs pass at minSimilarity with 1.06x weight bonus;
        // one-way hub-gravity pairs require a stricter margin (+0.03)
        val oneWayFloor = (minSimilarity + 0.03f).coerceAtMost(0.98f)
        val seenPacked = HashSet<Long>(m * topK)
        val result = ArrayList<Triple<String, String, Float>>(m * topK)
        for (i in 0 until m) {
            val baseOff = i * topK
            val count = nbrCount[i]
            for (k in 0 until count) {
                val j = nbrIdx[baseOff + k]
                if (j < 0) continue
                val lo = if (i < j) i else j
                val hi = if (i < j) j else i
                val packed = (lo.toLong() shl 32) or (hi.toLong() and 0xFFFFFFFFL)
                if (!seenPacked.add(packed)) continue
                val rawSim = nbrSim[baseOff + k]
                val mutual = hasNeighbor(j, i)
                if (!mutual && rawSim < oneWayFloor) continue
                val effectiveSim = if (mutual) (rawSim * 1.06f).coerceAtMost(1.0f) else rawSim
                val uA = uris[i]
                val uB = uris[j]
                val (a, b) = if (uA < uB) uA to uB else uB to uA
                result.add(Triple(a, b, effectiveSim))
            }
        }
        result.sortByDescending { it.third }
        return result
    }
}
