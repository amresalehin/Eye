package com.amresalehin.emregallery.ai.embeddings

import android.database.sqlite.SQLiteDatabase
import java.util.concurrent.ConcurrentHashMap
import com.amresalehin.emregallery.ai.constellation.*

/** In-memory quantized chunk vector cache and lazy IVF index for [MediaKnowledgeStore]. */
internal class MediaKnowledgeVectorCache(
    private val readableDb: () -> SQLiteDatabase
) {
    @Volatile
    var chunkCache: ChunkCache? = null

    fun loadAllChunkVectors(modelId: String = SemanticSearchConstants.KNOWLEDGE_MODEL_ID): Map<String, List<CachedChunkVector>> {
        val existing = chunkCache
        if (existing != null && existing.modelId == modelId) {
            return existing.chunksByUri
        }
        synchronized(this) {
            val current = chunkCache
            if (current != null && current.modelId == modelId) {
                return current.chunksByUri
            }
            val grouped = HashMap<String, MutableList<CachedChunkVector>>()
            readableDb().rawQuery(
                "SELECT media_uri, chunk_index, dim, embedding FROM ${MediaKnowledgeSchema.TABLE_CHUNKS} WHERE model_id = ? AND field_type = ?",
                arrayOf(modelId, MediaKnowledgeSchema.FIELD_TYPE_SEARCH_DOC)
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val uri = cursor.getString(0)
                    val chunkIdx = cursor.getInt(1)
                    val dim = cursor.getInt(2)
                    val blob = cursor.getBlob(3)
                    val vec = SemanticVectorMath.fromByteArray(blob, dim)
                    if (vec != null) {
                        grouped.getOrPut(uri) { ArrayList(2) }
                            .add(CachedChunkVector(chunkIdx, SemanticVectorMath.quantizeInt8(vec)))
                    }
                }
            }
            val map = ConcurrentHashMap<String, List<CachedChunkVector>>(grouped.size)
            for ((uri, list) in grouped) {
                map[uri] = list
            }
            val cache = ChunkCache(modelId = modelId, chunksByUri = map)
            cache.ivfIndex = buildIvfIndexIfLarge(map)
            chunkCache = cache
            return map
        }
    }

    fun ensureIvfIndex(cache: ChunkCache): IvfIndex? {
        if (!cache.ivfDirty && cache.ivfIndex != null) return cache.ivfIndex
        var total = 0
        for (chunks in cache.chunksByUri.values) total += chunks.size
        if (total < MediaKnowledgeSchema.IVF_MIN_CHUNKS) {
            cache.ivfIndex = null
            cache.ivfDirty = false
            return null
        }
        synchronized(this) {
            if (!cache.ivfDirty && cache.ivfIndex != null) return cache.ivfIndex
            val built = buildIvfIndexIfLarge(cache.chunksByUri)
            cache.ivfIndex = built
            cache.ivfDirty = false
            return built
        }
    }

    /**
     * Builds a lightweight multi-probe IVF (centroid-partitioned) index in RAM when the vault
     * exceeds [MediaKnowledgeSchema.IVF_MIN_CHUNKS], avoiding full linear O(N) scans at 10k–100k+ chunks.
     */
    private fun buildIvfIndexIfLarge(chunksByUri: Map<String, List<CachedChunkVector>>): IvfIndex? {
        val allPostings = ArrayList<IvfPosting>()
        for ((uri, chunks) in chunksByUri) {
            for (c in chunks) {
                allPostings.add(IvfPosting(uri = uri, chunkIndex = c.chunkIndex, embedding = c.embedding))
            }
        }
        val n = allPostings.size
        if (n < MediaKnowledgeSchema.IVF_MIN_CHUNKS) return null
        val dim = allPostings[0].embedding.dim
        val k = kotlin.math.sqrt(n.toDouble()).toInt().coerceIn(32, 256)
        val stride = (n / k).coerceAtLeast(1)

        // Stratified deterministic seeding + 1 fast K-means refinement pass
        val centroids = Array(k) { idx ->
            allPostings[(idx * stride) % n].embedding
        }
        val buckets = Array<MutableList<IvfPosting>>(k) { ArrayList(n / k + 4) }
        for (p in allPostings) {
            if (p.embedding.dim != dim) continue
            var bestC = 0
            var bestSim = Float.NEGATIVE_INFINITY
            for (cIdx in 0 until k) {
                val sim = SemanticVectorMath.dotProductQuantized(p.embedding, centroids[cIdx])
                if (sim > bestSim) {
                    bestSim = sim
                    bestC = cIdx
                }
            }
            buckets[bestC].add(p)
        }
        return IvfIndex(centroids = centroids, buckets = buckets, totalChunks = n)
    }

    fun selectProbeBuckets(ivf: IvfIndex, qQuant: QuantizedVector): List<MutableList<IvfPosting>> {
        val k = ivf.centroids.size
        val nProbe = (k / 6).coerceIn(6, 24)
        val scored = ArrayList<Pair<Int, Float>>(k)
        for (i in 0 until k) {
            val c = ivf.centroids[i]
            if (c.dim != qQuant.dim) continue
            scored.add(i to SemanticVectorMath.dotProductQuantized(qQuant, c))
        }
        scored.sortByDescending { it.second }
        val limit = minOf(nProbe, scored.size)
        val selected = ArrayList<MutableList<IvfPosting>>(limit)
        for (i in 0 until limit) {
            selected.add(ivf.buckets[scored[i].first])
        }
        return selected
    }

    @Synchronized
    fun trimCache() {
        chunkCache = null
    }
}
