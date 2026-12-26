package com.amresalehin.emregallery.people.engine

import java.security.SecureRandom
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Fast on-device face clustering engine shared by both YOLO and Buffalo pipelines.
 *
 * Uses cosine distance `1.0 - dot(a, b)` on L2-normalized embeddings with:
 * - Dynamic conservative threshold (`threshold - 0.08`) for blurry/low-score/sideways faces
 * - Negative feedback exclusion (`not_person_feedback`)
 * - Incremental linear pass for live indexing and large libraries (>= 500 faces)
 * - Two-stage complete-linkage + centroid-merging pass for reclustering < 500 faces
 */
object FaceClustering {

    const val STRATEGY_VERSION = "emre_clustering_v1"
    const val RECOMMENDED_DISTANCE_THRESHOLD = 0.24
    const val CONSERVATIVE_DISTANCE_THRESHOLD = 0.16
    const val CONSERVATIVE_DISTANCE_DELTA = RECOMMENDED_DISTANCE_THRESHOLD - CONSERVATIVE_DISTANCE_THRESHOLD
    const val COMPLETE_CLUSTERING_FACE_LIMIT = 5_000

    private const val CLUSTER_ID_PREFIX = "cluster_"
    private const val CLUSTER_ID_ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"
    private const val CLUSTER_ID_LENGTH = 22
    private val rng = SecureRandom()

    data class FaceNode(
        val faceId: String,
        val embedding: FloatArray,
        val creationTime: Long? = null,
        val clusterId: String? = null,
        val bad: Boolean = false,
        val rejectedClusterIds: Set<String> = emptySet()
    )

    data class ClusterMean(
        val mean: FloatArray,
        val count: Int
    )

    data class ClusteringResult(
        val assignments: Map<String, String>,
        val means: Map<String, ClusterMean>
    )

    fun conservativeThreshold(distanceThreshold: Double): Double =
        (distanceThreshold - CONSERVATIVE_DISTANCE_DELTA).coerceIn(0.0, distanceThreshold)

    fun newClusterId(): String {
        val sb = StringBuilder(CLUSTER_ID_PREFIX.length + CLUSTER_ID_LENGTH)
        sb.append(CLUSTER_ID_PREFIX)
        repeat(CLUSTER_ID_LENGTH) {
            sb.append(CLUSTER_ID_ALPHABET[rng.nextInt(CLUSTER_ID_ALPHABET.length)])
        }
        return sb.toString()
    }

    fun clusterIncrementally(
        faces: List<FaceNode>,
        distanceThreshold: Double = RECOMMENDED_DISTANCE_THRESHOLD,
        previousMeans: Map<String, ClusterMean> = emptyMap()
    ): ClusteringResult {
        return linearCluster(
            faces = faces,
            distanceThreshold = distanceThreshold,
            conservative = conservativeThreshold(distanceThreshold),
            dynamic = true,
            previousMeans = previousMeans
        )
    }

    fun recluster(
        faces: List<FaceNode>,
        distanceThreshold: Double = RECOMMENDED_DISTANCE_THRESHOLD
    ): ClusteringResult {
        if (faces.isEmpty()) return ClusteringResult(emptyMap(), emptyMap())
        if (faces.size < COMPLETE_CLUSTERING_FACE_LIMIT) {
            return completeCluster(
                faces = faces,
                conservativeThreshold = conservativeThreshold(distanceThreshold),
                mergeThreshold = distanceThreshold
            )
        }
        val cleared = faces.map { it.copy(clusterId = null, bad = false, rejectedClusterIds = emptySet()) }
        return linearCluster(
            faces = cleared,
            distanceThreshold = distanceThreshold,
            conservative = conservativeThreshold(distanceThreshold),
            dynamic = false,
            previousMeans = emptyMap()
        )
    }

    fun suggestSimilarClusters(
        personCentroid: FloatArray,
        candidateMeans: Map<String, ClusterMean>,
        excludedClusterIds: Set<String> = emptySet(),
        maxDistance: Double = 0.34,
        limit: Int = 200
    ): List<Pair<String, Double>> {
        val matches = ArrayList<Pair<String, Double>>()
        for ((clusterId, mean) in candidateMeans) {
            if (clusterId in excludedClusterIds) continue
            if (mean.mean.size != personCentroid.size) continue
            val d = cosineDistance(personCentroid, mean.mean)
            if (d <= maxDistance) {
                matches.add(clusterId to d)
            }
        }
        matches.sortBy { it.second }
        return if (matches.size > limit) matches.subList(0, limit) else matches
    }

    private fun linearCluster(
        faces: List<FaceNode>,
        distanceThreshold: Double,
        conservative: Double,
        dynamic: Boolean,
        previousMeans: Map<String, ClusterMean>
    ): ClusteringResult {
        val sorted = faces.filterNot { it.bad }.sortedWith(
            compareBy<FaceNode> { it.clusterId == null }
                .thenByDescending { it.creationTime != null }
                .thenByDescending { it.creationTime ?: Long.MIN_VALUE }
        )
        val clusters = ArrayList<String>(sorted.size)
        for (i in sorted.indices) {
            val face = sorted[i]
            val assigned = face.clusterId ?: nearestCluster(
                face = face,
                earlier = sorted,
                earlierCount = i,
                earlierClusters = clusters,
                distanceThreshold = distanceThreshold,
                conservative = conservative,
                dynamic = dynamic
            ) ?: newClusterId()
            clusters.add(assigned)
        }

        val firstNew = sorted.indexOfFirst { it.clusterId == null }
        if (firstNew < 0) return ClusteringResult(emptyMap(), emptyMap())

        val assignments = LinkedHashMap<String, String>(sorted.size - firstNew)
        val newPairs = ArrayList<Pair<String, FloatArray>>(sorted.size - firstNew)
        for (i in firstNew until sorted.size) {
            val cid = clusters[i]
            assignments[sorted[i].faceId] = cid
            newPairs.add(cid to sorted[i].embedding)
        }
        return ClusteringResult(assignments, summarize(newPairs, previousMeans))
    }

    private fun nearestCluster(
        face: FaceNode,
        earlier: List<FaceNode>,
        earlierCount: Int,
        earlierClusters: List<String>,
        distanceThreshold: Double,
        conservative: Double,
        dynamic: Boolean
    ): String? {
        var bestDist = Double.POSITIVE_INFINITY
        var bestIdx = -1
        for (i in earlierCount - 1 downTo 0) {
            val cand = earlier[i]
            if (cand.embedding.size != face.embedding.size) continue
            val d = cosineDistance(face.embedding, cand.embedding)
            if (d < bestDist) {
                val candCluster = earlierClusters[i]
                val excluded = (cand.bad && d > conservative) ||
                    (face.rejectedClusterIds.isNotEmpty() && candCluster in face.rejectedClusterIds)
                if (!excluded) {
                    bestDist = d
                    bestIdx = i
                }
            }
        }
        val limit = if (dynamic && face.bad) conservative else distanceThreshold
        return if (bestIdx >= 0 && bestDist < limit) earlierClusters[bestIdx] else null
    }

    private class MergeGroup(
        val clusterId: String,
        var mean: FloatArray,
        var count: Int
    )

    private fun completeCluster(
        faces: List<FaceNode>,
        conservativeThreshold: Double,
        mergeThreshold: Double
    ): ClusteringResult {
        val sorted = faces.filterNot { it.bad }.sortedWith(
            compareByDescending<FaceNode> { it.creationTime != null }
                .thenByDescending { it.creationTime ?: Long.MIN_VALUE }
        )
        val initial = arrayOfNulls<String>(sorted.size)
        for (i in sorted.indices) {
            if (initial[i] != null) continue
            var bestOther = -1
            var bestDist = Double.POSITIVE_INFINITY
            val emb = sorted[i].embedding
            for (j in sorted.indices) {
                if (i == j) continue
                val otherEmb = sorted[j].embedding
                if (otherEmb.size != emb.size) continue
                val d = cosineDistance(emb, otherEmb)
                if (d < bestDist) {
                    bestDist = d
                    bestOther = j
                }
            }
            val cid = if (bestOther >= 0 && bestDist < conservativeThreshold) {
                initial[bestOther] ?: newClusterId().also { initial[bestOther] = it }
            } else {
                newClusterId()
            }
            initial[i] = cid
        }

        val groups = ArrayList<MergeGroup>()
        val posByCluster = HashMap<String, Int>()
        for (i in sorted.indices) {
            val cid = initial[i]!!
            val emb = sorted[i].embedding
            val pos = posByCluster.getOrPut(cid) {
                groups.add(MergeGroup(cid, FloatArray(emb.size), 0))
                groups.lastIndex
            }
            addScaled(groups[pos].mean, emb, 1.0)
            groups[pos].count++
        }
        for (g in groups) {
            g.mean = normalize(scale(g.mean, 1.0 / g.count))
        }

        val mergedInto = HashMap<String, String>()
        while (true) {
            var bestA = -1
            var bestB = -1
            var bestDist = Double.POSITIVE_INFINITY
            for (a in 0 until groups.size) {
                for (b in a + 1 until groups.size) {
                    if (groups[a].mean.size != groups[b].mean.size) continue
                    val d = cosineDistance(groups[a].mean, groups[b].mean)
                    if (d < bestDist) {
                        bestDist = d
                        bestA = a
                        bestB = b
                    }
                }
            }
            if (bestA < 0 || bestDist >= mergeThreshold) break
            val absorbed = groups.removeAt(bestB)
            val kept = groups[bestA]
            val total = (kept.count + absorbed.count).toDouble()
            val combined = FloatArray(kept.mean.size)
            addScaled(combined, kept.mean, kept.count / total)
            addScaled(combined, absorbed.mean, absorbed.count / total)
            kept.mean = normalize(combined)
            kept.count += absorbed.count
            mergedInto[absorbed.clusterId] = kept.clusterId
        }

        fun resolve(cid: String): String {
            var cur = cid
            while (true) {
                cur = mergedInto[cur] ?: return cur
            }
        }

        val assignments = LinkedHashMap<String, String>(sorted.size)
        val pairs = ArrayList<Pair<String, FloatArray>>(sorted.size)
        for (i in sorted.indices) {
            val finalCid = resolve(initial[i]!!)
            assignments[sorted[i].faceId] = finalCid
            pairs.add(finalCid to sorted[i].embedding)
        }
        return ClusteringResult(assignments, summarize(pairs, emptyMap()))
    }

    private fun summarize(
        newPairs: List<Pair<String, FloatArray>>,
        previousMeans: Map<String, ClusterMean>
    ): Map<String, ClusterMean> {
        val sums = HashMap<String, FloatArray>()
        val counts = HashMap<String, Int>()
        for ((cid, emb) in newPairs) {
            val sum = sums.getOrPut(cid) {
                val prev = previousMeans[cid]
                if (prev != null && prev.mean.size == emb.size) {
                    counts[cid] = prev.count
                    scale(prev.mean.copyOf(), prev.count.toDouble())
                } else {
                    counts[cid] = 0
                    FloatArray(emb.size)
                }
            }
            addScaled(sum, emb, 1.0)
            counts[cid] = (counts[cid] ?: 0) + 1
        }
        val out = LinkedHashMap<String, ClusterMean>(sums.size)
        for ((cid, sum) in sums) {
            val count = counts[cid] ?: 1
            out[cid] = ClusterMean(normalize(scale(sum, 1.0 / count)), count)
        }
        return out
    }

    fun cosineDistance(a: FloatArray, b: FloatArray): Double {
        val len = min(a.size, b.size)
        var dot = 0.0
        for (i in 0 until len) dot += a[i].toDouble() * b[i].toDouble()
        return max(0.0, 1.0 - dot)
    }

    private fun addScaled(target: FloatArray, vec: FloatArray, scale: Double) {
        val s = scale.toFloat()
        for (i in target.indices) target[i] += vec[i] * s
    }

    private fun scale(vec: FloatArray, factor: Double): FloatArray {
        val s = factor.toFloat()
        for (i in vec.indices) vec[i] *= s
        return vec
    }

    private fun normalize(vec: FloatArray): FloatArray {
        var normSq = 0.0
        for (v in vec) normSq += v.toDouble() * v.toDouble()
        val norm = sqrt(normSq).toFloat()
        if (norm <= 1e-12f) return vec
        for (i in vec.indices) vec[i] /= norm
        return vec
    }
}
