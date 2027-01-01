package com.amresalehin.emre.people.engine

import java.security.SecureRandom
import java.util.PriorityQueue
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong
import kotlin.math.sqrt

/**
 * Quality-aware, context-assisted chronological face clustering engine shared by both
 * YOLO v5 (MobileFaceNet) and Buffalo L (ArcFace) pipelines.
 *
 * Uses cosine distance `1.0 - dot(a, b)` on L2-normalized embeddings with:
 * - Chronological ordering (oldest -> newest) for deterministic identity progression
 * - Running L2-normalized cluster centroid + diverse multi-prototype exemplar matching
 * - Continuous quality-scaled matching threshold (never silently dropping non-ideal faces)
 * - Same-photo mutual exclusion for still images
 * - Ambiguity margin guard between close candidate people
 * - Bounded temporal/GPS contextual assist via [RecognitionContextScorer] (hard visual gate)
 * - Negative feedback (`rejectedClusterIds`) and locked-person preservation across re-clustering
 * - Uncapped post-pass centroid merging for unlocked clusters
 */
object FaceClustering {

    const val STRATEGY_VERSION = "emre_clustering_v3"
    const val RECOMMENDED_DISTANCE_THRESHOLD = 0.55
    const val CONSERVATIVE_DISTANCE_THRESHOLD = 0.44
    const val CONSERVATIVE_DISTANCE_DELTA = RECOMMENDED_DISTANCE_THRESHOLD - CONSERVATIVE_DISTANCE_THRESHOLD
    const val AMBIGUITY_MARGIN = 0.055

    private const val MAX_CLUSTER_PROTOTYPES = 4
    private const val PROTOTYPE_DIVERSITY_THRESHOLD = 0.22
    private const val PROTOTYPE_MIN_QUALITY = 0.50f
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

    /**
     * Lightweight seed representing an already-clustered group for O(U * K) low-RAM incremental
     * clustering without decoding embeddings for previously clustered faces.
     */
    data class ExistingClusterSeed(
        val clusterId: String,
        val mean: FloatArray,
        val count: Int,
        val lockedPersonId: String? = null,
        val mediaUris: Set<String> = emptySet(),
        val captureTimesMillis: List<Long> = emptyList(),
        val locations: List<Pair<Double, Double>> = emptyList()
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
        val prototypes: ArrayList<FloatArray> = ArrayList(MAX_CLUSTER_PROTOTYPES),
        val mediaUris: HashSet<String> = HashSet(),
        val captureTimesMillis: MutableList<Long> = ArrayList(),
        val locations: MutableList<Pair<Double, Double>> = ArrayList(),
        val locationKeys: HashSet<Long> = HashSet(),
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

    /**
     * Low-RAM incremental clustering that seeds existing clusters directly from precomputed
     * [ExistingClusterSeed] summaries and metadata, decoding embeddings ONLY for [unassignedFaces].
     */
    fun clusterIncrementallyFromSeeds(
        unassignedFaces: List<FaceNode>,
        existingSeeds: List<ExistingClusterSeed>,
        distanceThreshold: Double = RECOMMENDED_DISTANCE_THRESHOLD
    ): ClusteringResult {
        val sortedUnassigned = unassignedFaces
            .filter { it.embedding.isNotEmpty() }
            .sortedWith(
                compareBy<FaceNode> { it.creationTime == null }
                    .thenBy { it.creationTime ?: Long.MAX_VALUE }
                    .thenBy { it.faceId }
            )
        if (sortedUnassigned.isEmpty()) return ClusteringResult(emptyMap(), emptyMap())

        val workingList = ArrayList<WorkingCluster>(existingSeeds.size + sortedUnassigned.size)
        for (seed in existingSeeds) {
            if (seed.mean.isEmpty()) continue
            val norm = normalize(seed.mean.copyOf())
            val count = max(1, seed.count)
            val wc = WorkingCluster(
                clusterId = seed.clusterId,
                lockedPersonId = seed.lockedPersonId,
                centroidSum = scale(norm.copyOf(), count.toDouble()),
                centroid = norm,
                representative = norm,
                maxQuality = 0.75f,
                count = count
            )
            wc.prototypes.add(norm)
            if (seed.mediaUris.isNotEmpty()) wc.mediaUris.addAll(seed.mediaUris)
            if (seed.captureTimesMillis.isNotEmpty()) wc.captureTimesMillis.addAll(seed.captureTimesMillis)
            for (loc in seed.locations) {
                val key = quantizeLocationKey(loc.first, loc.second)
                if (wc.locationKeys.add(key)) wc.locations.add(loc)
            }
            workingList.add(wc)
        }

        val assignments = LinkedHashMap<String, String>(sortedUnassigned.size)
        val touchedClusterIds = LinkedHashSet<String>()

        for (face in sortedUnassigned) {
            val assigned = assignFaceToWorkingClusters(face, workingList, distanceThreshold)
            assignments[face.faceId] = assigned.clusterId
            touchedClusterIds.add(assigned.clusterId)
        }

        val byId = HashMap<String, WorkingCluster>(workingList.size * 2)
        for (wc in workingList) byId[wc.clusterId] = wc
        val updatedMeans = LinkedHashMap<String, ClusterMean>(touchedClusterIds.size)
        for (cid in touchedClusterIds) {
            val wc = byId[cid] ?: continue
            updatedMeans[cid] = ClusterMean(wc.centroid.copyOf(), wc.count)
        }
        return ClusteringResult(assignments, updatedMeans)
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

        // Seed working clusters from all already-assigned faces without per-face centroid re-allocation.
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
                    representative = norm,
                    maxQuality = q,
                    count = 1
                )
                wc.prototypes.add(norm)
                addFaceMetadata(wc, face)
                clustersById[cid] = wc
            } else {
                if (existing.centroidSum.size == norm.size) {
                    addInPlace(existing.centroidSum, norm)
                    existing.count++
                    if (q > existing.maxQuality) {
                        existing.representative = norm
                        existing.maxQuality = q
                    }
                    maybeAddPrototype(existing, norm, q)
                }
                if (existing.lockedPersonId == null && face.lockedPersonId != null) {
                    existing.lockedPersonId = face.lockedPersonId
                }
                addFaceMetadata(existing, face)
            }
        }
        // Normalize each seeded cluster centroid ONCE after accumulating all existing faces.
        for (wc in clustersById.values) {
            if (wc.count > 1) {
                normalizeInto(wc.centroidSum, wc.centroid)
            }
        }

        // Also seed any previousMeans whose faces were not present in the snapshot (defensive).
        for ((cid, prev) in previousMeans) {
            if (cid !in clustersById && prev.mean.isNotEmpty()) {
                val norm = normalize(prev.mean.copyOf())
                val count = max(1, prev.count)
                val wc = WorkingCluster(
                    clusterId = cid,
                    centroidSum = scale(norm.copyOf(), count.toDouble()),
                    centroid = norm,
                    representative = norm,
                    maxQuality = 0.75f,
                    count = count
                )
                wc.prototypes.add(norm)
                clustersById[cid] = wc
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

        val byId = HashMap<String, WorkingCluster>(workingList.size * 2)
        for (wc in workingList) byId[wc.clusterId] = wc
        val updatedMeans = LinkedHashMap<String, ClusterMean>(touchedClusterIds.size)
        for (cid in touchedClusterIds) {
            val wc = byId[cid] ?: continue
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
            val wc = WorkingCluster(
                clusterId = preferredCid,
                lockedPersonId = personId,
                centroidSum = sum,
                centroid = FloatArray(dim),
                representative = bestRep,
                maxQuality = 0f,
                count = 0
            )
            for (f in group) {
                if (f.embedding.size != dim) continue
                val norm = normalize(f.embedding.copyOf())
                addInPlace(sum, norm)
                count++
                val q = normalizedQuality(f)
                if (q > bestQual) {
                    bestQual = q
                    bestRep = norm
                }
                maybeAddPrototype(wc, norm, q)
                addFaceMetadata(wc, f)
                wc.faceIds.add(f.faceId)
            }
            normalizeInto(sum, wc.centroid)
            wc.representative = bestRep
            wc.maxQuality = max(0f, bestQual)
            wc.count = max(1, count)
            if (wc.prototypes.isEmpty()) wc.prototypes.add(bestRep)
            workingList.add(wc)
        }

        // 2. Assign all fluid faces chronologically against cluster centroids + diverse prototypes
        //    with quality scaling, same-photo mutual exclusion, ambiguity guard, and context scoring.
        for (face in fluidFaces) {
            assignFaceToWorkingClusters(face, workingList, distanceThreshold)
        }

        // 3. Uncapped safe post-pass centroid merge for unlocked clusters (reunites fragmented groups
        //    without violating same-photo exclusion, negative feedback, or locked identities).
        val mergeLimit = distanceThreshold * 0.92
        mergeCompatibleUnlockedClusters(workingList, mergeLimit)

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

    private fun maybeAddPrototype(wc: WorkingCluster, norm: FloatArray, quality: Float) {
        if (wc.prototypes.size >= MAX_CLUSTER_PROTOTYPES) return
        if (wc.prototypes.isEmpty()) {
            wc.prototypes.add(norm)
            return
        }
        if (quality < PROTOTYPE_MIN_QUALITY) return
        for (p in wc.prototypes) {
            if (cosineDistance(norm, p) < PROTOTYPE_DIVERSITY_THRESHOLD) return
        }
        wc.prototypes.add(norm)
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

        val hasRejected = face.rejectedClusterIds.isNotEmpty()
        val checkStillMedia = !face.isVideo && !face.mediaUri.isNullOrBlank()
        val faceMediaUri = face.mediaUri
        for (i in 0 until workingList.size) {
            val wc = workingList[i]
            if (wc.centroid.size != norm.size) continue
            if (hasRejected && wc.clusterId in face.rejectedClusterIds) continue
            if (checkStillMedia && faceMediaUri in wc.mediaUris) continue

            var visualDist = cosineDistance(norm, wc.centroid)
            if (wc.count > 1) {
                if (wc.representative !== wc.centroid) {
                    val repDist = cosineDistance(norm, wc.representative)
                    if (repDist < visualDist) visualDist = repDist
                }
                val protos = wc.prototypes
                for (pi in 0 until protos.size) {
                    val p = protos[pi]
                    if (p === wc.centroid || p === wc.representative) continue
                    val pDist = cosineDistance(norm, p)
                    if (pDist < visualDist) visualDist = pDist
                }
            }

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
            if (bestCluster.representative === bestCluster.centroid) {
                bestCluster.representative = bestCluster.centroid.copyOf()
            }
            addInPlace(bestCluster.centroidSum, norm)
            bestCluster.count++
            normalizeInto(bestCluster.centroidSum, bestCluster.centroid)
            if (quality > bestCluster.maxQuality) {
                bestCluster.representative = norm
                bestCluster.maxQuality = quality
            }
            maybeAddPrototype(bestCluster, norm, quality)
            addFaceMetadata(bestCluster, face)
            bestCluster.faceIds.add(face.faceId)
            bestCluster
        } else {
            val centroidCopy = norm.copyOf()
            val newCluster = WorkingCluster(
                clusterId = newClusterId(),
                lockedPersonId = face.lockedPersonId,
                centroidSum = norm,
                centroid = centroidCopy,
                representative = centroidCopy,
                maxQuality = quality,
                count = 1
            )
            newCluster.prototypes.add(centroidCopy)
            addFaceMetadata(newCluster, face)
            newCluster.faceIds.add(face.faceId)
            workingList.add(newCluster)
            newCluster
        }
    }

    private class MergeCandidate(
        val a: Int,
        val b: Int,
        val dist: Double,
        val verA: Int,
        val verB: Int
    ) : Comparable<MergeCandidate> {
        override fun compareTo(other: MergeCandidate): Int = dist.compareTo(other.dist)
    }

    private fun mergeCompatibleUnlockedClusters(
        groups: MutableList<WorkingCluster>,
        mergeThreshold: Double
    ) {
        val n = groups.size
        if (n < 2) return
        val unlockedIndices = IntArray(n)
        var unlockedCount = 0
        for (i in 0 until n) {
            if (groups[i].lockedPersonId == null) {
                unlockedIndices[unlockedCount++] = i
            }
        }
        if (unlockedCount < 2) return

        val alive = BooleanArray(n) { true }
        val versions = IntArray(n)
        val heap = PriorityQueue<MergeCandidate>(min(unlockedCount * 4, 4096).coerceAtLeast(16))

        // Single initial pairwise scan: check fast 4x unrolled float dot-product distance BEFORE hash-set checks.
        for (ui in 0 until unlockedCount) {
            val a = unlockedIndices[ui]
            val ga = groups[a]
            val ca = ga.centroid
            val dim = ca.size
            for (uj in ui + 1 until unlockedCount) {
                val b = unlockedIndices[uj]
                val gb = groups[b]
                if (gb.centroid.size != dim) continue
                val d = cosineDistance(ca, gb.centroid)
                if (d >= mergeThreshold) continue
                if (ga.clusterId in gb.rejectedTargets || gb.clusterId in ga.rejectedTargets) continue
                if (hasOverlappingStillMedia(ga.mediaUris, gb.mediaUris)) continue
                heap.add(MergeCandidate(a, b, d, 0, 0))
            }
        }

        while (heap.isNotEmpty()) {
            val cand = heap.poll() ?: break
            val a = cand.a
            val b = cand.b
            if (!alive[a] || !alive[b]) continue
            if (versions[a] != cand.verA || versions[b] != cand.verB) continue
            val kept = groups[a]
            val absorbed = groups[b]
            if (kept.clusterId in absorbed.rejectedTargets || absorbed.clusterId in kept.rejectedTargets) continue
            if (hasOverlappingStillMedia(kept.mediaUris, absorbed.mediaUris)) continue

            alive[b] = false
            versions[a]++
            if (kept.representative === kept.centroid) {
                kept.representative = kept.centroid.copyOf()
            }
            addInPlace(kept.centroidSum, absorbed.centroidSum)
            kept.count += absorbed.count
            normalizeInto(kept.centroidSum, kept.centroid)
            if (absorbed.maxQuality > kept.maxQuality) {
                kept.representative = absorbed.representative
                kept.maxQuality = absorbed.maxQuality
            }
            for (p in absorbed.prototypes) {
                maybeAddPrototype(kept, p, absorbed.maxQuality)
            }
            kept.mediaUris.addAll(absorbed.mediaUris)
            kept.captureTimesMillis.addAll(absorbed.captureTimesMillis)
            for (loc in absorbed.locations) {
                val key = quantizeLocationKey(loc.first, loc.second)
                if (kept.locationKeys.add(key)) {
                    kept.locations.add(loc)
                }
            }
            kept.faceIds.addAll(absorbed.faceIds)
            kept.rejectedTargets.addAll(absorbed.rejectedTargets)
            for ((pid, votes) in absorbed.priorPersonVotes) {
                kept.priorPersonVotes[pid] = (kept.priorPersonVotes[pid] ?: 0) + votes
            }

            // Recompute distances ONLY between the merged cluster `a` and remaining active unlocked clusters: O(K).
            val ca = kept.centroid
            val dim = ca.size
            val verA = versions[a]
            for (ui in 0 until unlockedCount) {
                val other = unlockedIndices[ui]
                if (other == a || !alive[other]) continue
                val go = groups[other]
                if (go.centroid.size != dim) continue
                val d = cosineDistance(ca, go.centroid)
                if (d >= mergeThreshold) continue
                if (kept.clusterId in go.rejectedTargets || go.clusterId in kept.rejectedTargets) continue
                if (hasOverlappingStillMedia(kept.mediaUris, go.mediaUris)) continue
                heap.add(MergeCandidate(a, other, d, verA, versions[other]))
            }
        }

        // Compact surviving clusters in place.
        var writeIdx = 0
        for (i in 0 until n) {
            if (alive[i]) {
                if (writeIdx != i) groups[writeIdx] = groups[i]
                writeIdx++
            }
        }
        while (groups.size > writeIdx) {
            groups.removeAt(groups.size - 1)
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
            val key = quantizeLocationKey(lat, lon)
            if (wc.locationKeys.add(key)) {
                wc.locations.add(lat to lon)
            }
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

    private fun quantizeLocationKey(lat: Double, lon: Double): Long {
        // ~110 m grid resolution (0.001 deg) avoids storing hundreds of identical GPS coords per person.
        val qLat = (lat * 1000.0).roundToLong()
        val qLon = (lon * 1000.0).roundToLong()
        return (qLat shl 32) xor (qLon and 0xffffffffL)
    }

    fun cosineDistance(a: FloatArray, b: FloatArray): Double {
        val len = min(a.size, b.size)
        var s0 = 0f
        var s1 = 0f
        var s2 = 0f
        var s3 = 0f
        var i = 0
        val limit = len - 3
        while (i < limit) {
            s0 += a[i] * b[i]
            s1 += a[i + 1] * b[i + 1]
            s2 += a[i + 2] * b[i + 2]
            s3 += a[i + 3] * b[i + 3]
            i += 4
        }
        var dot = (s0 + s1 + s2 + s3).toDouble()
        while (i < len) {
            dot += a[i].toDouble() * b[i].toDouble()
            i++
        }
        return max(0.0, 1.0 - dot)
    }

    private fun addInPlace(target: FloatArray, vec: FloatArray) {
        val len = min(target.size, vec.size)
        for (i in 0 until len) target[i] += vec[i]
    }

    private fun normalizeInto(src: FloatArray, dst: FloatArray) {
        var normSq = 0.0
        for (i in src.indices) {
            val v = src[i].toDouble()
            normSq += v * v
        }
        val norm = sqrt(normSq).toFloat()
        if (norm <= 1e-12f) {
            System.arraycopy(src, 0, dst, 0, min(src.size, dst.size))
            return
        }
        val inv = 1f / norm
        for (i in dst.indices) dst[i] = src[i] * inv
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
