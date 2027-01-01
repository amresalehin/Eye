package com.amresalehin.emre.people.engine

import java.security.SecureRandom
import java.util.PriorityQueue
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong
import kotlin.math.sqrt

/**
 * Quality-aware, context-assisted face clustering engine shared by both
 * YOLO v5 (MobileFaceNet) and Buffalo L (ArcFace) pipelines.
 *
 * Incorporates patterns from modern open-source photo libraries:
 * - **Core-point gating (Immich DBSCAN-style)**: Two-pass core-first clustering processes sharp,
 *   frontal, high-quality faces before blurry/borderline faces. Border faces may attach to an
 *   existing cluster within threshold, but **never** update cluster centroids, representatives,
 *   or prototypes—preventing centroid drift and transitive chaining.
 * - **Quality-weighted centroids (Ente-style)**: Embedding contributions are weighted by face
 *   quality (`quality²`, penalized when `bad`) so crisp frontal captures anchor each identity.
 * - **Non-destructive cluster preservation**: Same-photo mutual exclusion for still images,
 *   ambiguity margin guard, bounded temporal/GPS assist via [RecognitionContextScorer] (hard
 *   visual gate), negative feedback (`rejectedClusterIds`), and locked-person preservation.
 * - **Uncapped post-pass centroid merging** for unlocked clusters, requiring stricter
 *   conservative thresholds before border-only clusters may merge.
 */
object FaceClustering {

    const val STRATEGY_VERSION = "emre_clustering_v4"
    const val RECOMMENDED_DISTANCE_THRESHOLD = 0.55
    const val CONSERVATIVE_DISTANCE_THRESHOLD = 0.44
    const val CONSERVATIVE_DISTANCE_DELTA = RECOMMENDED_DISTANCE_THRESHOLD - CONSERVATIVE_DISTANCE_THRESHOLD
    const val AMBIGUITY_MARGIN = 0.055

    /**
     * Minimum quality required for a face to act as a core point (allowed to seed clusters,
     * update centroids, and contribute prototypes). Matches Immich's core-point principle:
     * non-core faces can join a cluster but cannot extend or drift it.
     */
    const val CORE_MIN_QUALITY = 0.55f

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
        val locations: List<Pair<Double, Double>> = emptyList(),
        val isCore: Boolean = count >= 2 || !lockedPersonId.isNullOrBlank()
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
        var coreCount: Int = 0,
        var centroidWeight: Double = 0.0,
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

    /**
     * Returns whether a face qualifies as a core point (sharp, frontal, non-`bad`, quality >= [CORE_MIN_QUALITY]).
     * Core faces seed clusters and contribute to quality-weighted centroids and prototypes.
     */
    fun isCoreQualityFace(face: FaceNode): Boolean =
        !face.bad && normalizedQuality(face) >= CORE_MIN_QUALITY

    /**
     * Smooth quality weight for centroid accumulation (Ente-style): squares quality so sharp,
     * well-aligned faces dominate while softer faces have proportionally smaller pull.
     */
    fun centroidWeightForQuality(quality: Float, bad: Boolean): Float {
        val q = if (quality.isFinite()) quality.coerceIn(0.05f, 1.0f) else if (bad) 0.35f else 0.85f
        val squared = q * q
        val penalized = if (bad) squared * 0.5f else squared
        return penalized.coerceIn(0.05f, 1.0f)
    }

    fun newClusterId(): String {
        val sb = StringBuilder(CLUSTER_ID_PREFIX.length + CLUSTER_ID_LENGTH)
        sb.append(CLUSTER_ID_PREFIX)
        repeat(CLUSTER_ID_LENGTH) {
            sb.append(CLUSTER_ID_ALPHABET[rng.nextInt(CLUSTER_ID_ALPHABET.length)])
        }
        return sb.toString()
    }

    private fun partitionAndSortCoreFirst(faces: List<FaceNode>): Pair<List<FaceNode>, List<FaceNode>> {
        val timeComparator = compareBy<FaceNode> { it.creationTime == null }
            .thenBy { it.creationTime ?: Long.MAX_VALUE }
            .thenBy { it.faceId }
        val core = ArrayList<FaceNode>(faces.size)
        val border = ArrayList<FaceNode>()
        for (face in faces) {
            if (face.embedding.isEmpty()) continue
            if (isCoreQualityFace(face)) core.add(face) else border.add(face)
        }
        core.sortWith(timeComparator)
        border.sortWith(timeComparator)
        return core to border
    }

    /**
     * Low-RAM incremental clustering that seeds existing clusters directly from precomputed
     * [ExistingClusterSeed] summaries and metadata, decoding embeddings ONLY for [unassignedFaces].
     * Uses two-pass core-first ordering so blurry/border faces cannot drift existing centroids.
     */
    fun clusterIncrementallyFromSeeds(
        unassignedFaces: List<FaceNode>,
        existingSeeds: List<ExistingClusterSeed>,
        distanceThreshold: Double = RECOMMENDED_DISTANCE_THRESHOLD
    ): ClusteringResult {
        val (coreUnassigned, borderUnassigned) = partitionAndSortCoreFirst(unassignedFaces)
        if (coreUnassigned.isEmpty() && borderUnassigned.isEmpty()) {
            return ClusteringResult(emptyMap(), emptyMap())
        }

        val workingList = ArrayList<WorkingCluster>(
            existingSeeds.size + coreUnassigned.size + borderUnassigned.size
        )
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
                count = count,
                coreCount = if (seed.isCore) count else 0,
                centroidWeight = if (seed.isCore) count.toDouble() else 0.0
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

        val assignments = LinkedHashMap<String, String>(coreUnassigned.size + borderUnassigned.size)
        val touchedClusterIds = LinkedHashSet<String>()

        // Pass 1: Core-quality faces can join and update quality-weighted centroids or seed new clusters.
        for (face in coreUnassigned) {
            val assigned = assignFaceToWorkingClusters(
                face = face,
                workingList = workingList,
                distanceThreshold = distanceThreshold,
                allowCentroidUpdate = true
            )
            assignments[face.faceId] = assigned.clusterId
            touchedClusterIds.add(assigned.clusterId)
        }

        // Pass 2: Border/non-core faces attach to matching clusters WITHOUT mutating centroids/prototypes.
        for (face in borderUnassigned) {
            val assigned = assignFaceToWorkingClusters(
                face = face,
                workingList = workingList,
                distanceThreshold = distanceThreshold,
                allowCentroidUpdate = false
            )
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

    /**
     * Immich-style MISSING / orphan refinement pass: attempts to match isolated or small-cluster
     * [orphanFaces] against already-established [establishedSeeds] without decoding embeddings for
     * established people and without spawning new clusters for faces that still do not match.
     *
     * Only faces that cleanly match an established seed are returned in [ClusteringResult.assignments].
     * Core-point gating still applies: blurry/border orphans can join an established cluster without
     * drifting its centroid, representative, or prototypes.
     */
    fun matchOrphansToEstablishedSeeds(
        orphanFaces: List<FaceNode>,
        establishedSeeds: List<ExistingClusterSeed>,
        distanceThreshold: Double = RECOMMENDED_DISTANCE_THRESHOLD
    ): ClusteringResult {
        if (orphanFaces.isEmpty() || establishedSeeds.isEmpty()) {
            return ClusteringResult(emptyMap(), emptyMap())
        }
        val (coreOrphans, borderOrphans) = partitionAndSortCoreFirst(orphanFaces)
        if (coreOrphans.isEmpty() && borderOrphans.isEmpty()) {
            return ClusteringResult(emptyMap(), emptyMap())
        }

        val workingList = ArrayList<WorkingCluster>(establishedSeeds.size)
        for (seed in establishedSeeds) {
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
                count = count,
                coreCount = if (seed.isCore) count else 0,
                centroidWeight = if (seed.isCore) count.toDouble() else 0.0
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
        if (workingList.isEmpty()) return ClusteringResult(emptyMap(), emptyMap())

        val assignments = LinkedHashMap<String, String>()
        val touchedClusterIds = LinkedHashSet<String>()

        fun tryAttach(face: FaceNode, allowCentroidUpdate: Boolean) {
            val match = findBestMatchingWorkingCluster(face, workingList, distanceThreshold) ?: return
            val norm = normalize(face.embedding.copyOf())
            val quality = normalizedQuality(face)
            val weight = centroidWeightForQuality(quality, face.bad)
            val isCore = isCoreQualityFace(face)
            match.count++
            if (allowCentroidUpdate && isCore) {
                if (match.representative === match.centroid) {
                    match.representative = match.centroid.copyOf()
                }
                if (match.coreCount == 0) {
                    val scaled = scale(norm.copyOf(), weight.toDouble())
                    System.arraycopy(scaled, 0, match.centroidSum, 0, min(scaled.size, match.centroidSum.size))
                    match.centroidWeight = weight.toDouble()
                    match.coreCount = 1
                    normalizeInto(match.centroidSum, match.centroid)
                    match.representative = norm
                    match.maxQuality = quality
                    match.prototypes.clear()
                    match.prototypes.add(norm)
                } else {
                    addScaledInPlace(match.centroidSum, norm, weight)
                    match.centroidWeight += weight.toDouble()
                    match.coreCount++
                    normalizeInto(match.centroidSum, match.centroid)
                    if (quality > match.maxQuality) {
                        match.representative = norm
                        match.maxQuality = quality
                    }
                    maybeAddPrototype(match, norm, quality)
                }
            }
            addFaceMetadata(match, face)
            match.faceIds.add(face.faceId)
            assignments[face.faceId] = match.clusterId
            touchedClusterIds.add(match.clusterId)
        }

        for (face in coreOrphans) tryAttach(face, allowCentroidUpdate = true)
        for (face in borderOrphans) tryAttach(face, allowCentroidUpdate = false)

        if (assignments.isEmpty()) return ClusteringResult(emptyMap(), emptyMap())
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
        val (coreUnassigned, borderUnassigned) = partitionAndSortCoreFirst(
            faces.filter { it.clusterId.isNullOrBlank() }
        )

        if (coreUnassigned.isEmpty() && borderUnassigned.isEmpty()) {
            return ClusteringResult(emptyMap(), emptyMap())
        }

        // Seed working clusters from all already-assigned faces using quality-weighted sums.
        // Track fallback border-only sums separately so core faces dominate whenever present.
        val borderOnlySums = HashMap<String, FloatArray>()
        for (face in existingFaces) {
            val cid = face.clusterId!!
            val norm = normalize(face.embedding.copyOf())
            val q = normalizedQuality(face)
            val isCore = isCoreQualityFace(face)
            val w = centroidWeightForQuality(q, face.bad)
            val existing = clustersById[cid]
            if (existing == null) {
                val weighted = scale(norm.copyOf(), w.toDouble())
                val wc = WorkingCluster(
                    clusterId = cid,
                    lockedPersonId = face.lockedPersonId,
                    centroidSum = if (isCore) weighted else FloatArray(norm.size),
                    centroid = norm.copyOf(),
                    representative = norm,
                    maxQuality = q,
                    count = 1,
                    coreCount = if (isCore) 1 else 0,
                    centroidWeight = if (isCore) w.toDouble() else 0.0
                )
                if (!isCore) {
                    borderOnlySums[cid] = weighted
                }
                wc.prototypes.add(norm)
                addFaceMetadata(wc, face)
                clustersById[cid] = wc
            } else {
                if (existing.centroid.size == norm.size) {
                    existing.count++
                    if (isCore) {
                        addScaledInPlace(existing.centroidSum, norm, w)
                        existing.coreCount++
                        existing.centroidWeight += w.toDouble()
                        if (q > existing.maxQuality) {
                            existing.representative = norm
                            existing.maxQuality = q
                        }
                        maybeAddPrototype(existing, norm, q)
                    } else if (existing.coreCount == 0) {
                        val bSum = borderOnlySums.getOrPut(cid) { FloatArray(norm.size) }
                        addScaledInPlace(bSum, norm, w)
                        if (q > existing.maxQuality) {
                            existing.representative = norm
                            existing.maxQuality = q
                        }
                    }
                }
                if (existing.lockedPersonId == null && face.lockedPersonId != null) {
                    existing.lockedPersonId = face.lockedPersonId
                }
                addFaceMetadata(existing, face)
            }
        }
        // Normalize each seeded cluster centroid ONCE after accumulating all existing faces.
        for ((cid, wc) in clustersById) {
            if (wc.coreCount > 0) {
                normalizeInto(wc.centroidSum, wc.centroid)
            } else {
                val bSum = borderOnlySums[cid]
                if (bSum != null) {
                    System.arraycopy(bSum, 0, wc.centroidSum, 0, min(bSum.size, wc.centroidSum.size))
                    normalizeInto(wc.centroidSum, wc.centroid)
                }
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
                    count = count,
                    coreCount = count,
                    centroidWeight = count.toDouble()
                )
                wc.prototypes.add(norm)
                clustersById[cid] = wc
            }
        }

        val workingList = ArrayList(clustersById.values)
        val assignments = LinkedHashMap<String, String>(coreUnassigned.size + borderUnassigned.size)
        val touchedClusterIds = LinkedHashSet<String>()

        // Pass 1: Core-quality faces.
        for (face in coreUnassigned) {
            val assigned = assignFaceToWorkingClusters(
                face = face,
                workingList = workingList,
                distanceThreshold = distanceThreshold,
                allowCentroidUpdate = true
            )
            assignments[face.faceId] = assigned.clusterId
            touchedClusterIds.add(assigned.clusterId)
        }

        // Pass 2: Border/non-core faces (attach without drifting centroids or prototypes).
        for (face in borderUnassigned) {
            val assigned = assignFaceToWorkingClusters(
                face = face,
                workingList = workingList,
                distanceThreshold = distanceThreshold,
                allowCentroidUpdate = false
            )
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
        val (coreFluidFaces, borderFluidFaces) = partitionAndSortCoreFirst(fluidFacesRaw)

        val workingList = ArrayList<WorkingCluster>()
        val usedClusterIds = HashSet<String>()

        // 1. Seed locked people first with quality-weighted centroids so user names, pins, hides,
        //    and manual edits are never dismantled or drifted by blurry faces.
        val lockedByPerson = lockedFaces.groupBy { it.lockedPersonId!! }
        for ((personId, group) in lockedByPerson) {
            val preferredCid = group.mapNotNull { it.clusterId }
                .groupingBy { it }.eachCount().entries
                .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
                .firstOrNull { it.key !in usedClusterIds }?.key
                ?: newClusterId()
            usedClusterIds.add(preferredCid)

            val dim = group.first().embedding.size
            val coreSum = FloatArray(dim)
            val fallbackSum = FloatArray(dim)
            var bestRep = normalize(group.first().embedding.copyOf())
            var bestQual = -1f
            var count = 0
            var coreCount = 0
            var totalCoreWeight = 0.0
            val wc = WorkingCluster(
                clusterId = preferredCid,
                lockedPersonId = personId,
                centroidSum = coreSum,
                centroid = FloatArray(dim),
                representative = bestRep,
                maxQuality = 0f,
                count = 0
            )
            for (f in group) {
                if (f.embedding.size != dim) continue
                val norm = normalize(f.embedding.copyOf())
                val q = normalizedQuality(f)
                val w = centroidWeightForQuality(q, f.bad)
                val isCore = isCoreQualityFace(f)
                count++
                if (isCore) {
                    addScaledInPlace(coreSum, norm, w)
                    coreCount++
                    totalCoreWeight += w.toDouble()
                    maybeAddPrototype(wc, norm, q)
                } else {
                    addScaledInPlace(fallbackSum, norm, w)
                }
                if (q > bestQual) {
                    bestQual = q
                    bestRep = norm
                }
                addFaceMetadata(wc, f)
                wc.faceIds.add(f.faceId)
            }
            if (coreCount > 0) {
                normalizeInto(coreSum, wc.centroid)
                wc.centroidWeight = totalCoreWeight
            } else {
                System.arraycopy(fallbackSum, 0, coreSum, 0, dim)
                normalizeInto(coreSum, wc.centroid)
            }
            wc.representative = bestRep
            wc.maxQuality = max(0f, bestQual)
            wc.count = max(1, count)
            wc.coreCount = coreCount
            if (wc.prototypes.isEmpty()) wc.prototypes.add(bestRep)
            workingList.add(wc)
        }

        // 2a. Pass 1: Assign all core-quality fluid faces chronologically; they seed clusters
        //     and update quality-weighted centroids + diverse prototypes.
        for (face in coreFluidFaces) {
            assignFaceToWorkingClusters(
                face = face,
                workingList = workingList,
                distanceThreshold = distanceThreshold,
                allowCentroidUpdate = true
            )
        }

        // 2b. Pass 2: Attach border/non-core fluid faces to existing clusters without mutating
        //     cluster centroids, representatives, or prototypes (prevents chaining/drift).
        for (face in borderFluidFaces) {
            assignFaceToWorkingClusters(
                face = face,
                workingList = workingList,
                distanceThreshold = distanceThreshold,
                allowCentroidUpdate = false
            )
        }

        // 3. Uncapped safe post-pass centroid merge for unlocked clusters (reunites fragmented groups
        //    without violating same-photo exclusion, negative feedback, or locked identities).
        //    Border-only clusters require the stricter conservative threshold to prevent chaining.
        val mergeLimit = distanceThreshold * 0.92
        val borderMergeLimit = min(mergeLimit, conservativeThreshold(distanceThreshold))
        mergeCompatibleUnlockedClusters(workingList, mergeLimit, borderMergeLimit)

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

    private fun findBestMatchingWorkingCluster(
        face: FaceNode,
        workingList: List<WorkingCluster>,
        distanceThreshold: Double
    ): WorkingCluster? {
        val norm = normalize(face.embedding.copyOf())
        val quality = normalizedQuality(face)
        val isCore = isCoreQualityFace(face)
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

            // Border faces cannot chain off border-only singleton clusters unless very close.
            if (!isCore && wc.coreCount == 0 && wc.lockedPersonId == null) {
                val rawDist = cosineDistance(norm, wc.centroid)
                if (rawDist > conservativeThreshold(effectiveThresh)) continue
            }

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
        return if (bestCluster != null && isMatch && !isAmbiguous) bestCluster else null
    }

    private fun assignFaceToWorkingClusters(
        face: FaceNode,
        workingList: MutableList<WorkingCluster>,
        distanceThreshold: Double,
        allowCentroidUpdate: Boolean
    ): WorkingCluster {
        val norm = normalize(face.embedding.copyOf())
        val quality = normalizedQuality(face)
        val weight = centroidWeightForQuality(quality, face.bad)
        val isCore = isCoreQualityFace(face)
        val bestCluster = findBestMatchingWorkingCluster(face, workingList, distanceThreshold)

        return if (bestCluster != null) {
            bestCluster.count++
            if (allowCentroidUpdate && isCore) {
                if (bestCluster.representative === bestCluster.centroid) {
                    bestCluster.representative = bestCluster.centroid.copyOf()
                }
                if (bestCluster.coreCount == 0) {
                    // First core face arriving at a previously border-only cluster anchors its centroid.
                    val scaled = scale(norm.copyOf(), weight.toDouble())
                    System.arraycopy(scaled, 0, bestCluster.centroidSum, 0, min(scaled.size, bestCluster.centroidSum.size))
                    bestCluster.centroidWeight = weight.toDouble()
                    bestCluster.coreCount = 1
                    normalizeInto(bestCluster.centroidSum, bestCluster.centroid)
                    bestCluster.representative = norm
                    bestCluster.maxQuality = quality
                    bestCluster.prototypes.clear()
                    bestCluster.prototypes.add(norm)
                } else {
                    addScaledInPlace(bestCluster.centroidSum, norm, weight)
                    bestCluster.centroidWeight += weight.toDouble()
                    bestCluster.coreCount++
                    normalizeInto(bestCluster.centroidSum, bestCluster.centroid)
                    if (quality > bestCluster.maxQuality) {
                        bestCluster.representative = norm
                        bestCluster.maxQuality = quality
                    }
                    maybeAddPrototype(bestCluster, norm, quality)
                }
            }
            addFaceMetadata(bestCluster, face)
            bestCluster.faceIds.add(face.faceId)
            bestCluster
        } else {
            val centroidCopy = norm.copyOf()
            val weightedSum = scale(norm.copyOf(), weight.toDouble())
            val newCluster = WorkingCluster(
                clusterId = newClusterId(),
                lockedPersonId = face.lockedPersonId,
                centroidSum = weightedSum,
                centroid = centroidCopy,
                representative = centroidCopy,
                maxQuality = quality,
                count = 1,
                coreCount = if (isCore) 1 else 0,
                centroidWeight = if (isCore) weight.toDouble() else 0.0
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
        mergeThreshold: Double,
        borderMergeThreshold: Double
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
                val limit = if (ga.coreCount == 0 || gb.coreCount == 0) borderMergeThreshold else mergeThreshold
                if (d >= limit) continue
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

            // Preserve clean core centroid when absorbing a border-only cluster.
            when {
                kept.coreCount > 0 && absorbed.coreCount > 0 -> {
                    addInPlace(kept.centroidSum, absorbed.centroidSum)
                    kept.centroidWeight += absorbed.centroidWeight
                    kept.coreCount += absorbed.coreCount
                    normalizeInto(kept.centroidSum, kept.centroid)
                    if (absorbed.maxQuality > kept.maxQuality) {
                        kept.representative = absorbed.representative
                        kept.maxQuality = absorbed.maxQuality
                    }
                    for (p in absorbed.prototypes) {
                        maybeAddPrototype(kept, p, absorbed.maxQuality)
                    }
                }
                kept.coreCount == 0 && absorbed.coreCount > 0 -> {
                    System.arraycopy(
                        absorbed.centroidSum, 0, kept.centroidSum, 0,
                        min(absorbed.centroidSum.size, kept.centroidSum.size)
                    )
                    kept.centroidWeight = absorbed.centroidWeight
                    kept.coreCount = absorbed.coreCount
                    normalizeInto(kept.centroidSum, kept.centroid)
                    kept.representative = absorbed.representative
                    kept.maxQuality = absorbed.maxQuality
                    kept.prototypes.clear()
                    kept.prototypes.addAll(absorbed.prototypes)
                }
                kept.coreCount == 0 && absorbed.coreCount == 0 -> {
                    addInPlace(kept.centroidSum, absorbed.centroidSum)
                    normalizeInto(kept.centroidSum, kept.centroid)
                    if (absorbed.maxQuality > kept.maxQuality) {
                        kept.representative = absorbed.representative
                        kept.maxQuality = absorbed.maxQuality
                    }
                }
                else -> {
                    // kept is core, absorbed is border-only: keep core centroid/prototypes untouched.
                }
            }

            kept.count += absorbed.count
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
                val limit = if (kept.coreCount == 0 || go.coreCount == 0) borderMergeThreshold else mergeThreshold
                if (d >= limit) continue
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

    private fun addScaledInPlace(target: FloatArray, vec: FloatArray, weight: Float) {
        val len = min(target.size, vec.size)
        for (i in 0 until len) target[i] += vec[i] * weight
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
