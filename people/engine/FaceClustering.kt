package com.amresalehin.emregallery.people.engine

import java.security.SecureRandom
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Quality-aware, context-assisted chronological face clustering engine shared by both
 * YOLO v5 (MobileFaceNet) and Buffalo L (ArcFace) pipelines.
 *
 * Uses cosine distance `1.0 - dot(a, b)` on L2-normalized embeddings with:
 * - Chronological ordering (oldest -> newest) for deterministic identity progression
 * - Running L2-normalized cluster centroid + highest-quality representative matching
 * - Continuous quality-scaled matching threshold (never silently dropping non-ideal faces)
 * - Same-photo mutual exclusion for still images
 * - Ambiguity margin guard between close candidate people
 * - Bounded temporal/GPS contextual assist via [RecognitionContextScorer] (hard visual gate)
 * - Negative feedback (`rejectedClusterIds`) and locked-person preservation across re-clustering
 */
object FaceClustering {

    const val STRATEGY_VERSION = "emre_clustering_v2"
    const val RECOMMENDED_DISTANCE_THRESHOLD = 0.55
    const val CONSERVATIVE_DISTANCE_THRESHOLD = 0.44
    const val CONSERVATIVE_DISTANCE_DELTA = RECOMMENDED_DISTANCE_THRESHOLD - CONSERVATIVE_DISTANCE_THRESHOLD
    const val AMBIGUITY_MARGIN = 0.055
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
        val rejectedClusterIds: Set<String> = emptySet(),
        val mediaUri: String? = null,
        val quality: Float = if (bad) 0.35f else 0.85f,
        val lockedPersonId: String? = null,
        val priorPersonId: String? = null,
        val isVideo: Boolean = false,
        val latitude: Double? = null,
        val longitude: Double? = null
    )

    data class ClusterMean(
        val mean: FloatArray,
        val count: Int
    )

    data class ClusteringResult(
        val assignments: Map<String, String>,
        val means: Map<String, ClusterMean>,
        val clusterToPersonId: Map<String, String> = emptyMap()
    )

    private class WorkingCluster(
        val clusterId: String,
        var lockedPersonId: String? = null,
        var centroidSum: FloatArray,
        var centroid: FloatArray,
        var representative: FloatArray,
        var maxQuality: Float,
        var count: Int,
        val mediaUris: HashSet<String> = HashSet(),
        val captureTimesMillis: MutableList<Long> = ArrayList(),
        val locations: MutableList<Pair<Double, Double>> = ArrayList(),
        val faceIds: MutableList<String> = ArrayList(),
        val priorPersonVotes: MutableMap<String, Int> = HashMap(),
        val rejectedTargets: HashSet<String> = HashSet()
    )

    fun conservativeThreshold(distanceThreshold: Double): Double =
        (distanceThreshold - CONSERVATIVE_DISTANCE_DELTA).coerceIn(0.0, distanceThreshold)

    fun effectiveThresholdForQuality(distanceThreshold: Double, quality: Float, bad: Boolean): Double {
        val safeQuality = if (quality.isFinite()) quality.coerceIn(0f, 1f) else if (bad) 0.35f else 0.85f
        val qualityScale = 0.75 + 0.25 * safeQuality.toDouble()
        val scaled = distanceThreshold * qualityScale
        return if (bad) min(scaled, max(distanceThreshold * 0.80, conservativeThreshold(distanceThreshold))) else scaled
    }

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
        if (faces.isEmpty()) return ClusteringResult(emptyMap(), emptyMap())

        val clustersById = LinkedHashMap<String, WorkingCluster>()
        val existingFaces = faces.filter { !it.clusterId.isNullOrBlank() && it.embedding.isNotEmpty() }
        val unassignedFaces = faces.filter { it.clusterId.isNullOrBlank() && it.embedding.isNotEmpty() }
            .sortedWith(
                compareBy<FaceNode> { it.creationTime == null }
                    .thenBy { it.creationTime ?: Long.MAX_VALUE }
                    .thenBy { it.faceId }
            )

        if (unassignedFaces.isEmpty()) return ClusteringResult(emptyMap(), emptyMap())

        // Seed working clusters from all already-assigned faces so we have accurate centroids,
        // highest-quality representatives, same-photo sets, and temporal/GPS context.
        for (face in existingFaces) {
            val cid = face.clusterId!!
            val norm = normalize(face.embedding.copyOf())
            val q = normalizedQuality(face)
            val existing = clustersById[cid]
            if (existing == null) {
                val wc = WorkingCluster(
                    clusterId = cid,
                    lockedPersonId = face.lockedPersonId,
                    centroidSum = norm.copyOf(),
                    centroid = norm.copyOf(),
                    representative = norm.copyOf(),
                    maxQuality = q,
                    count = 1
                )
                addFaceMetadata(wc, face)
                clustersById[cid] = wc
            } else {
                if (existing.centroidSum.size == norm.size) {
                    addScaled(existing.centroidSum, norm, 1.0)
                    existing.count++
                    existing.centroid = normalize(existing.centroidSum.copyOf())
                    if (q > existing.maxQuality) {
                        existing.representative = norm.copyOf()
                        existing.maxQuality = q
                    }
                }
                if (existing.lockedPersonId == null && face.lockedPersonId != null) {
                    existing.lockedPersonId = face.lockedPersonId
                }
                addFaceMetadata(existing, face)
            }
        }

        // Also seed any previousMeans whose faces were not present in the snapshot (defensive).
        for ((cid, prev) in previousMeans) {
            if (cid !in clustersById && prev.mean.isNotEmpty()) {
                val norm = normalize(prev.mean.copyOf())
                val count = max(1, prev.count)
                clustersById[cid] = WorkingCluster(
                    clusterId = cid,
                    centroidSum = scale(norm.copyOf(), count.toDouble()),
                    centroid = norm.copyOf(),
                    representative = norm.copyOf(),
                    maxQuality = 0.75f,
                    count = count
                )
            }
        }

        val workingList = ArrayList(clustersById.values)
        val assignments = LinkedHashMap<String, String>(unassignedFaces.size)
        val touchedClusterIds = LinkedHashSet<String>()

        for (face in unassignedFaces) {
            val assigned = assignFaceToWorkingClusters(face, workingList, distanceThreshold)
            assignments[face.faceId] = assigned.clusterId
            touchedClusterIds.add(assigned.clusterId)
        }

        val updatedMeans = LinkedHashMap<String, ClusterMean>(touchedClusterIds.size)
        for (cid in touchedClusterIds) {
            val wc = workingList.firstOrNull { it.clusterId == cid } ?: continue
            updatedMeans[cid] = ClusterMean(wc.centroid.copyOf(), wc.count)
        }
        return ClusteringResult(assignments, updatedMeans)
    }

    fun recluster(
        faces: List<FaceNode>,
        distanceThreshold: Double = RECOMMENDED_DISTANCE_THRESHOLD
    ): ClusteringResult {
        val validFaces = faces.filter { it.embedding.isNotEmpty() }
        if (validFaces.isEmpty()) return ClusteringResult(emptyMap(), emptyMap())

        // Partition into locked (named / hidden / pinned / Me) anchors and fluid faces.
        val (lockedFaces, fluidFacesRaw) = validFaces.partition { !it.lockedPersonId.isNullOrBlank() }
        val fluidFaces = fluidFacesRaw.sortedWith(
            compareBy<FaceNode> { it.creationTime == null }
                .thenBy { it.creationTime ?: Long.MAX_VALUE }
                .thenBy { it.faceId }
        )

        val workingList = ArrayList<WorkingCluster>()
        val usedClusterIds = HashSet<String>()

        // 1. Seed locked people first so user names, pins, hides, and manual edits are never dismantled.
        val lockedByPerson = lockedFaces.groupBy { it.lockedPersonId!! }
        for ((personId, group) in lockedByPerson) {
            val preferredCid = group.mapNotNull { it.clusterId }
                .groupingBy { it }.eachCount().entries
                .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
                .firstOrNull { it.key !in usedClusterIds }?.key
                ?: newClusterId()
            usedClusterIds.add(preferredCid)

            val dim = group.first().embedding.size
            val sum = FloatArray(dim)
            var bestRep = normalize(group.first().embedding.copyOf())
            var bestQual = -1f
            var count = 0
            for (f in group) {
                if (f.embedding.size != dim) continue
                val norm = normalize(f.embedding.copyOf())
                addScaled(sum, norm, 1.0)
                count++
                val q = normalizedQuality(f)
                if (q > bestQual) {
                    bestQual = q
                    bestRep = norm.copyOf()
                }
            }
            val wc = WorkingCluster(
                clusterId = preferredCid,
                lockedPersonId = personId,
                centroidSum = sum,
                centroid = normalize(sum.copyOf()),
                representative = bestRep,
                maxQuality = max(0f, bestQual),
                count = max(1, count)
            )
            for (f in group) {
                addFaceMetadata(wc, f)
                wc.faceIds.add(f.faceId)
            }
            workingList.add(wc)
        }

        // 2. Assign all fluid faces chronologically against cluster centroids + representatives
        //    with quality scaling, same-photo mutual exclusion, ambiguity guard, and context scoring.
        for (face in fluidFaces) {
            assignFaceToWorkingClusters(face, workingList, distanceThreshold)
        }

        // 3. Safe post-pass centroid merge for unlocked clusters (reunites fragmented groups
        //    without violating same-photo exclusion, negative feedback, or locked identities).
        if (workingList.size <= COMPLETE_CLUSTERING_FACE_LIMIT) {
            val mergeLimit = distanceThreshold * 0.92
            mergeCompatibleUnlockedClusters(workingList, mergeLimit)
        }

        // 4. Preserve prior clusterId & personId for unlocked clusters by majority overlap.
        val usedPersonIds = HashSet<String>()
        for (wc in workingList) {
            wc.lockedPersonId?.let { usedPersonIds.add(it) }
        }

        val assignments = LinkedHashMap<String, String>(validFaces.size)
        val means = LinkedHashMap<String, ClusterMean>(workingList.size)
        val clusterToPersonId = LinkedHashMap<String, String>(workingList.size)

        for (wc in workingList) {
            val personId = wc.lockedPersonId ?: wc.priorPersonVotes.entries
                .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
                .firstOrNull { it.key !in usedPersonIds }?.key
            if (personId != null) {
                usedPersonIds.add(personId)
                clusterToPersonId[wc.clusterId] = personId
            }
            for (fid in wc.faceIds) {
                assignments[fid] = wc.clusterId
            }
            means[wc.clusterId] = ClusterMean(wc.centroid.copyOf(), wc.count)
        }

        return ClusteringResult(assignments, means, clusterToPersonId)
    }

    private fun assignFaceToWorkingClusters(
        face: FaceNode,
        workingList: MutableList<WorkingCluster>,
        distanceThreshold: Double
    ): WorkingCluster {
        val norm = normalize(face.embedding.copyOf())
        val quality = normalizedQuality(face)
        val effectiveThresh = effectiveThresholdForQuality(distanceThreshold, quality, face.bad)
        val visualCeiling = effectiveThresh + RecognitionContextScorer.MAX_VISUAL_SLACK.toDouble()
        val obsCtx = buildObservationContext(face)

        var bestCluster: WorkingCluster? = null
        var bestDist = Double.POSITIVE_INFINITY
        var secondBestDist = Double.POSITIVE_INFINITY

        for (wc in workingList) {
            if (wc.centroid.size != norm.size) continue
            if (face.rejectedClusterIds.isNotEmpty() && wc.clusterId in face.rejectedClusterIds) continue
            if (!face.isVideo && !face.mediaUri.isNullOrBlank() && face.mediaUri in wc.mediaUris) continue

            val distCentroid = cosineDistance(norm, wc.centroid)
            val distRep = cosineDistance(norm, wc.representative)
            val visualDist = min(distCentroid, distRep)

            val candidateDist = if (obsCtx != null && visualDist <= visualCeiling) {
                val candCtx = CandidateClusterContext(
                    personId = wc.clusterId,
                    captureTimesMillis = wc.captureTimesMillis,
                    locations = wc.locations,
                    mediaUris = wc.mediaUris
                )
                val eval = RecognitionContextScorer.evaluate(
                    rawEmbeddingDistance = visualDist.toFloat(),
                    maxDistance = effectiveThresh.toFloat(),
                    observationContext = obsCtx,
                    candidateContext = candCtx
                )
                if (eval.sameMediaConflict) continue
                eval.adjustedDistance.toDouble()
            } else {
                visualDist
            }

            if (candidateDist < bestDist) {
                secondBestDist = bestDist
                bestDist = candidateDist
                bestCluster = wc
            } else if (candidateDist < secondBestDist) {
                secondBestDist = candidateDist
            }
        }

        val isMatch = bestCluster != null && bestDist <= effectiveThresh
        val isAmbiguous = isMatch &&
            (secondBestDist - bestDist < AMBIGUITY_MARGIN) &&
            bestDist > (effectiveThresh * 0.80)

        return if (bestCluster != null && isMatch && !isAmbiguous) {
            addScaled(bestCluster.centroidSum, norm, 1.0)
            bestCluster.count++
            bestCluster.centroid = normalize(bestCluster.centroidSum.copyOf())
            if (quality > bestCluster.maxQuality) {
                bestCluster.representative = norm.copyOf()
                bestCluster.maxQuality = quality
            }
            addFaceMetadata(bestCluster, face)
            bestCluster.faceIds.add(face.faceId)
            bestCluster
        } else {
            val newCluster = WorkingCluster(
                clusterId = newClusterId(),
                lockedPersonId = face.lockedPersonId,
                centroidSum = norm.copyOf(),
                centroid = norm.copyOf(),
                representative = norm.copyOf(),
                maxQuality = quality,
                count = 1
            )
            addFaceMetadata(newCluster, face)
            newCluster.faceIds.add(face.faceId)
            workingList.add(newCluster)
            newCluster
        }
    }

    private fun mergeCompatibleUnlockedClusters(
        groups: MutableList<WorkingCluster>,
        mergeThreshold: Double
    ) {
        while (true) {
            var bestA = -1
            var bestB = -1
            var bestDist = Double.POSITIVE_INFINITY
            for (a in 0 until groups.size) {
                val ga = groups[a]
                if (ga.lockedPersonId != null) continue
                for (b in a + 1 until groups.size) {
                    val gb = groups[b]
                    if (gb.lockedPersonId != null) continue
                    if (ga.centroid.size != gb.centroid.size) continue
                    if (ga.clusterId in gb.rejectedTargets || gb.clusterId in ga.rejectedTargets) continue
                    if (hasOverlappingStillMedia(ga.mediaUris, gb.mediaUris)) continue
                    val d = cosineDistance(ga.centroid, gb.centroid)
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
            addScaled(kept.centroidSum, absorbed.centroidSum, 1.0)
            kept.count += absorbed.count
            kept.centroid = normalize(kept.centroidSum.copyOf())
            if (absorbed.maxQuality > kept.maxQuality) {
                kept.representative = absorbed.representative.copyOf()
                kept.maxQuality = absorbed.maxQuality
            }
            kept.mediaUris.addAll(absorbed.mediaUris)
            kept.captureTimesMillis.addAll(absorbed.captureTimesMillis)
            kept.locations.addAll(absorbed.locations)
            kept.faceIds.addAll(absorbed.faceIds)
            kept.rejectedTargets.addAll(absorbed.rejectedTargets)
            for ((pid, votes) in absorbed.priorPersonVotes) {
                kept.priorPersonVotes[pid] = (kept.priorPersonVotes[pid] ?: 0) + votes
            }
        }
    }

    private fun hasOverlappingStillMedia(a: Set<String>, b: Set<String>): Boolean {
        if (a.isEmpty() || b.isEmpty()) return false
        val (small, large) = if (a.size <= b.size) a to b else b to a
        for (uri in small) {
            if (uri in large) return true
        }
        return false
    }

    private fun buildObservationContext(face: FaceNode): MediaRecognitionContext? {
        val uri = face.mediaUri
        val time = face.creationTime ?: 0L
        val hasLoc = face.latitude != null && face.longitude != null
        if (uri.isNullOrBlank() && time <= 0L && !hasLoc) return null
        return MediaRecognitionContext(
            mediaUri = uri.orEmpty(),
            captureTimeMillis = time,
            latitude = face.latitude,
            longitude = face.longitude,
            isVideo = face.isVideo
        )
    }

    private fun addFaceMetadata(wc: WorkingCluster, face: FaceNode) {
        if (!face.isVideo && !face.mediaUri.isNullOrBlank()) {
            wc.mediaUris.add(face.mediaUri)
        }
        val ts = face.creationTime ?: 0L
        if (ts > 0L) wc.captureTimesMillis.add(ts)
        val lat = face.latitude
        val lon = face.longitude
        if (lat != null && lon != null && RecognitionContextScorer.isValidCoordinate(lat, lon)) {
            wc.locations.add(lat to lon)
        }
        if (!face.priorPersonId.isNullOrBlank()) {
            wc.priorPersonVotes[face.priorPersonId] = (wc.priorPersonVotes[face.priorPersonId] ?: 0) + 1
        }
        if (face.rejectedClusterIds.isNotEmpty()) {
            wc.rejectedTargets.addAll(face.rejectedClusterIds)
        }
    }

    private fun normalizedQuality(face: FaceNode): Float =
        if (face.quality.isFinite()) face.quality.coerceIn(0.05f, 1.0f) else if (face.bad) 0.35f else 0.85f

    fun suggestSimilarClusters(
        personCentroid: FloatArray,
        candidateMeans: Map<String, ClusterMean>,
        excludedClusterIds: Set<String> = emptySet(),
        maxDistance: Double = 0.62,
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
