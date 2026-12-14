package com.amresalehin.emregallery.knowledge

import android.content.Context
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.semantic.KnowledgeFieldType
import com.amresalehin.emregallery.semantic.MediaKnowledgeStore
import com.amresalehin.emregallery.semantic.SemanticEmbeddingStore
import com.amresalehin.emregallery.semantic.SemanticIndexingSettings
import com.amresalehin.emregallery.semantic.SemanticVectorMath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Random
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

data class MediaSimilarityNode(
    val mediaUri: String,
    val x: Float,
    val y: Float,
    val clusterId: Int,
    val connectionCount: Int
)

data class MediaSimilarityEdge(
    val sourceUri: String,
    val targetUri: String,
    val similarity: Float,
    val modalityMask: Int
)

data class MediaSimilarityCluster(
    val id: Int,
    val centerX: Float,
    val centerY: Float,
    val mediaUris: List<String>
) {
    val size: Int get() = mediaUris.size
}

data class MediaSimilarityGraph(
    val nodes: List<MediaSimilarityNode>,
    val edges: List<MediaSimilarityEdge>,
    val clusters: List<MediaSimilarityCluster>,
    val indexedMediaCount: Int,
    val totalMediaCount: Int
) {
    val unindexedMediaCount: Int get() = (totalMediaCount - indexedMediaCount).coerceAtLeast(0)
}

object MediaSimilarityGraphEngine {
    @Volatile private var cachedGraphKey: Int? = null
    @Volatile private var cachedGraph: MediaSimilarityGraph? = null
    private const val HASH_BITS = 12
    private const val MAX_BUCKET_CANDIDATES = 56
    private const val MAX_CANDIDATES_PER_MEDIA = 112
    private const val MAX_CANDIDATE_PAIRS = 650_000
    private const val MAX_NEIGHBORS = 9
    private const val MIN_EDGE_SIMILARITY = 0.56f
    private const val MAX_RENDER_NODES = 2_400

    private const val MODALITY_VISUAL = 1
    private const val MODALITY_CAPTION = 2
    private const val MODALITY_OCR = 4
    private const val MODALITY_DOCUMENT = 8

    private data class VectorChannels(
        val visual: Map<String, FloatArray>,
        val caption: Map<String, FloatArray>,
        val ocr: Map<String, FloatArray>,
        val document: Map<String, FloatArray>
    )

    private data class ScoredPair(
        val a: Int,
        val b: Int,
        val score: Float,
        val modalityMask: Int
    )

    suspend fun buildGraph(
        context: Context,
        media: List<MediaItem>,
        forceRefresh: Boolean = false
    ): MediaSimilarityGraph = withContext(Dispatchers.IO) {
        val eligibleMedia = media.asSequence()
            .filterNot { it.isTrashed }
            .distinctBy { it.uri }
            .toList()
        if (eligibleMedia.isEmpty()) {
            return@withContext MediaSimilarityGraph(emptyList(), emptyList(), emptyList(), 0, 0)
        }

        val profile = SemanticIndexingSettings.getSelectedProfile(context)
        val channels = loadChannels(context, profile.visionModelId, profile.knowledgeModelId)
        val allIndexedUris = buildSet {
            addAll(channels.visual.keys)
            addAll(channels.caption.keys)
            addAll(channels.ocr.keys)
            addAll(channels.document.keys)
        }.intersect(eligibleMedia.mapTo(HashSet()) { it.uri })

        if (allIndexedUris.isEmpty()) {
            val empty = MediaSimilarityGraph(emptyList(), emptyList(), emptyList(), 0, eligibleMedia.size)
            cachedGraphKey = (profile.visionModelId.hashCode() * 31) + profile.knowledgeModelId.hashCode()
            cachedGraph = empty
            return@withContext empty
        }

        val cacheKey = (((profile.visionModelId.hashCode() * 31) + profile.knowledgeModelId.hashCode()) * 31 +
            eligibleMedia.map { it.uri }.hashCode()) * 31 + allIndexedUris.hashCode()
        if (!forceRefresh && cachedGraphKey == cacheKey) {
            cachedGraph?.let { return@withContext it.copy(totalMediaCount = eligibleMedia.size) }
        }

        val mediaUris = eligibleMedia.asSequence()
            .map { it.uri }
            .filter { it in allIndexedUris }
            .sorted()
            .toList()
        val uriToIndex = mediaUris.withIndex().associate { it.value to it.index }
        val candidatePairs = HashSet<Long>(min(MAX_CANDIDATE_PAIRS, mediaUris.size * 48))
        addLshCandidates(channels.visual, uriToIndex, candidatePairs, 0x13579B)
        addLshCandidates(channels.caption, uriToIndex, candidatePairs, 0x2468AD)
        addLshCandidates(channels.ocr, uriToIndex, candidatePairs, 0x5A17C3)
        addLshCandidates(channels.document, uriToIndex, candidatePairs, 0x71B29D)

        if (mediaUris.size <= 700) {
            for (i in mediaUris.indices) {
                for (j in i + 1 until mediaUris.size) candidatePairs.add(pairKey(i, j))
            }
        }

        val bestNeighbors = Array(mediaUris.size) { ArrayList<ScoredPair>(MAX_NEIGHBORS + 1) }
        for (packed in candidatePairs) {
            val a = (packed ushr 32).toInt()
            val b = packed.toInt()
            if (a !in mediaUris.indices || b !in mediaUris.indices || a == b) continue
            val scored = scorePair(mediaUris[a], mediaUris[b], channels) ?: continue
            if (scored.first < MIN_EDGE_SIMILARITY) continue
            val pair = ScoredPair(a, b, scored.first, scored.second)
            insertTop(bestNeighbors[a], pair, MAX_NEIGHBORS)
            insertTop(bestNeighbors[b], pair, MAX_NEIGHBORS)
        }

        val retainedPairs = LinkedHashMap<Long, ScoredPair>()
        bestNeighbors.forEach { list ->
            list.forEach { pair ->
                val key = pairKey(pair.a, pair.b)
                val old = retainedPairs[key]
                if (old == null || pair.score > old.score) retainedPairs[key] = pair
            }
        }
        val scoredEdges = retainedPairs.values.sortedByDescending { it.score }
        val clusters = labelPropagate(mediaUris.size, scoredEdges)
        val positions = projectClusters(mediaUris.size, clusters)
        val clusterByIndex = IntArray(mediaUris.size)
        clusters.forEachIndexed { clusterId, members ->
            members.forEach { clusterByIndex[it] = clusterId }
        }

        val selectedIndices = selectRenderableIndices(clusters, MAX_RENDER_NODES)
        val selectedSet = selectedIndices.toHashSet()
        val renderedNodes = selectedIndices.map { index ->
            MediaSimilarityNode(
                mediaUri = mediaUris[index],
                x = positions[index].first,
                y = positions[index].second,
                clusterId = clusterByIndex[index],
                connectionCount = bestNeighbors[index].size
            )
        }
        val renderedEdges = scoredEdges.asSequence()
            .filter { it.a in selectedSet && it.b in selectedSet }
            .take(12_000)
            .map {
                MediaSimilarityEdge(
                    sourceUri = mediaUris[it.a],
                    targetUri = mediaUris[it.b],
                    similarity = it.score,
                    modalityMask = it.modalityMask
                )
            }
            .toList()
        val clusterModels = clusters.mapIndexed { id, members ->
            val cx = members.map { positions[it].first }.average().toFloat()
            val cy = members.map { positions[it].second }.average().toFloat()
            MediaSimilarityCluster(id, cx, cy, members.map { mediaUris[it] })
        }
        val result = MediaSimilarityGraph(
            nodes = renderedNodes,
            edges = renderedEdges,
            clusters = clusterModels,
            indexedMediaCount = allIndexedUris.size,
            totalMediaCount = eligibleMedia.size
        )
        cachedGraphKey = cacheKey
        cachedGraph = result
        result
    }

    fun clearCache() {
        cachedGraphKey = null
        cachedGraph = null
    }

    suspend fun findSimilarMedia(
        context: Context,
        mediaUri: String,
        limit: Int = 16
    ): List<Pair<String, Float>> = withContext(Dispatchers.IO) {
        val profile = SemanticIndexingSettings.getSelectedProfile(context)
        val channels = loadChannels(context, profile.visionModelId, profile.knowledgeModelId)
        val candidates = buildSet {
            addAll(channels.visual.keys)
            addAll(channels.caption.keys)
            addAll(channels.ocr.keys)
            addAll(channels.document.keys)
        }.filterNot { it == mediaUri }
        val ranked = ArrayList<Pair<String, Float>>()
        for (candidate in candidates) {
            val score = scorePair(mediaUri, candidate, channels)?.first ?: continue
            if (score >= MIN_EDGE_SIMILARITY) ranked.add(candidate to score)
        }
        ranked.sortedByDescending { it.second }.take(limit)
    }

    private fun loadChannels(
        context: Context,
        visualModelId: String,
        textModelId: String
    ): VectorChannels {
        val visual = runCatching {
            SemanticEmbeddingStore.getInstance(context.applicationContext).getAllVectors(visualModelId)
        }.getOrDefault(emptyMap())
        val textStore = MediaKnowledgeStore.getInstance(context.applicationContext)
        val caption = runCatching {
            textStore.getChannelVectors(textModelId, KnowledgeFieldType.CAPTION)
        }.getOrDefault(emptyMap())
        val ocr = runCatching {
            textStore.getChannelVectors(textModelId, KnowledgeFieldType.OCR)
        }.getOrDefault(emptyMap())
        val document = runCatching {
            textStore.getChannelVectors(textModelId, KnowledgeFieldType.SEARCH_DOC)
        }.getOrDefault(emptyMap())
        return VectorChannels(visual, caption, ocr, document)
    }

    private fun addLshCandidates(
        vectors: Map<String, FloatArray>,
        uriToIndex: Map<String, Int>,
        output: MutableSet<Long>,
        seed: Int
    ) {
        if (vectors.size < 2 || output.size >= MAX_CANDIDATE_PAIRS) return
        val entries = vectors.entries.mapNotNull { entry ->
            val index = uriToIndex[entry.key] ?: return@mapNotNull null
            val vector = entry.value
            if (vector.isEmpty()) return@mapNotNull null
            index to vector
        }.sortedBy { it.first }
        if (entries.size < 2) return

        val dimension = entries.first().second.size
        if (dimension <= 0 || entries.any { it.second.size != dimension }) return
        val random = Random(seed.toLong() + dimension * 31L)
        val planes = Array(HASH_BITS) {
            FloatArray(dimension) { random.nextGaussian().toFloat() }
        }
        val buckets = HashMap<Int, MutableList<Int>>()
        val signatures = HashMap<Int, Int>(entries.size)
        for ((index, vector) in entries) {
            var signature = 0
            for (bit in 0 until HASH_BITS) {
                val plane = planes[bit]
                var projection = 0f
                for (d in 0 until dimension) projection += vector[d] * plane[d]
                if (projection >= 0f) signature = signature or (1 shl bit)
            }
            signatures[index] = signature
            buckets.getOrPut(signature) { ArrayList() }.add(index)
        }

        for ((index, _) in entries) {
            if (output.size >= MAX_CANDIDATE_PAIRS) return
            val signature = signatures[index] ?: continue
            val localCandidates = LinkedHashSet<Int>()
            fun collect(bucketId: Int) {
                val ids = buckets[bucketId] ?: return
                if (ids.isEmpty()) return
                val start = if (ids.size <= MAX_BUCKET_CANDIDATES) 0 else (index * 31 + bucketId).mod(ids.size)
                val take = min(ids.size, MAX_BUCKET_CANDIDATES)
                for (offset in 0 until take) {
                    val other = ids[(start + offset) % ids.size]
                    if (other != index) localCandidates.add(other)
                    if (localCandidates.size >= MAX_CANDIDATES_PER_MEDIA) break
                }
            }
            collect(signature)
            for (bit in 0 until HASH_BITS) {
                if (localCandidates.size >= MAX_CANDIDATES_PER_MEDIA) break
                collect(signature xor (1 shl bit))
            }
            for (other in localCandidates) {
                output.add(pairKey(min(index, other), max(index, other)))
                if (output.size >= MAX_CANDIDATE_PAIRS) return
            }
        }
    }

    private fun scorePair(
        aUri: String,
        bUri: String,
        channels: VectorChannels
    ): Pair<Float, Int>? {
        var weightedScore = 0f
        var availableWeight = 0f
        var mask = 0
        fun add(a: FloatArray?, b: FloatArray?, weight: Float, bit: Int) {
            if (a == null || b == null || a.isEmpty() || a.size != b.size) return
            val similarity = SemanticVectorMath.dotProduct(a, b).coerceIn(0f, 1f)
            weightedScore += similarity * weight
            availableWeight += weight
            mask = mask or bit
        }
        add(channels.visual[aUri], channels.visual[bUri], 0.55f, MODALITY_VISUAL)
        add(channels.caption[aUri], channels.caption[bUri], 0.20f, MODALITY_CAPTION)
        add(channels.ocr[aUri], channels.ocr[bUri], 0.10f, MODALITY_OCR)
        add(channels.document[aUri], channels.document[bUri], 0.15f, MODALITY_DOCUMENT)
        if (availableWeight <= 0f) return null
        return (weightedScore / availableWeight) to mask
    }

    private fun insertTop(target: MutableList<ScoredPair>, item: ScoredPair, limit: Int) {
        val existing = target.indexOfFirst {
            (it.a == item.a && it.b == item.b) || (it.a == item.b && it.b == item.a)
        }
        if (existing >= 0) {
            if (target[existing].score >= item.score) return
            target.removeAt(existing)
        }
        target.add(item)
        target.sortByDescending { it.score }
        if (target.size > limit) target.removeAt(target.lastIndex)
    }

    private fun labelPropagate(count: Int, edges: List<ScoredPair>): List<List<Int>> {
        if (count == 0) return emptyList()
        val adjacency = Array(count) { ArrayList<Pair<Int, Float>>() }
        for (edge in edges) {
            adjacency[edge.a].add(edge.b to edge.score)
            adjacency[edge.b].add(edge.a to edge.score)
        }
        val labels = IntArray(count) { it }
        repeat(9) {
            var changed = false
            for (node in 0 until count) {
                if (adjacency[node].isEmpty()) continue
                val votes = HashMap<Int, Float>()
                for ((neighbor, weight) in adjacency[node]) {
                    val label = labels[neighbor]
                    votes[label] = (votes[label] ?: 0f) + weight
                }
                val best = votes.entries.maxWithOrNull(
                    compareBy<Map.Entry<Int, Float>> { it.value }.thenBy { -it.key }
                )?.key ?: continue
                if (best != labels[node]) {
                    labels[node] = best
                    changed = true
                }
            }
            if (!changed) return@repeat
        }
        val groups = HashMap<Int, MutableList<Int>>()
        for (i in labels.indices) groups.getOrPut(labels[i]) { ArrayList() }.add(i)
        return groups.values.sortedWith(
            compareByDescending<List<Int>> { it.size }.thenBy { it.firstOrNull() ?: Int.MAX_VALUE }
        )
    }

    private fun projectClusters(nodeCount: Int, clusters: List<List<Int>>): List<Pair<Float, Float>> {
        val positions = Array(nodeCount) { 0f to 0f }
        if (nodeCount == 0) return positions.toList()
        val goldenAngle = Math.PI.toFloat() * (3f - sqrt(5f))
        clusters.forEachIndexed { clusterIndex, members ->
            val angle = clusterIndex * goldenAngle
            val radius = 1.15f * sqrt(clusterIndex.toFloat())
            val sizeScale = 0.9f + min(1.4f, sqrt(members.size.toFloat()) * 0.055f)
            val centerX = cos(angle) * radius
            val centerY = sin(angle) * radius
            members.forEachIndexed { localIndex, nodeIndex ->
                val localAngle = localIndex * goldenAngle
                val localRadius = 0.045f + 0.055f * sqrt(localIndex.toFloat())
                positions[nodeIndex] = (
                    centerX + cos(localAngle) * localRadius * sizeScale
                ) to (
                    centerY + sin(localAngle) * localRadius * sizeScale
                )
            }
        }
        val maxAbs = positions.maxOf { max(kotlin.math.abs(it.first), kotlin.math.abs(it.second)) }.coerceAtLeast(1f)
        return positions.map { (x, y) -> (x / maxAbs) to (y / maxAbs) }
    }

    private fun selectRenderableIndices(clusters: List<List<Int>>, limit: Int): List<Int> {
        if (clusters.sumOf { it.size } <= limit) return clusters.flatten()
        val result = ArrayList<Int>(limit)
        var round = 0
        while (result.size < limit) {
            var added = false
            for (members in clusters) {
                if (round < members.size) {
                    result.add(members[round])
                    added = true
                    if (result.size >= limit) break
                }
            }
            if (!added) break
            round++
        }
        return result
    }

    private fun pairKey(a: Int, b: Int): Long =
        (a.toLong() shl 32) or (b.toLong() and 0xffffffffL)
}
