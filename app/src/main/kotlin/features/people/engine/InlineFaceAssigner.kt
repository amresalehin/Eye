package com.amresalehin.emre.people.engine

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Uncapped, ultra-low-RAM, zero-clustering-stage online face assigner shared across all
 * face operations (live photo/video indexing, incremental grouping, orphan refinement,
 * and streaming full re-clustering).
 *
 * Design principles:
 * - **Zero artificial caps**: Both the established tier and singleton tier grow dynamically
 *   on demand without silently evicting or dropping identities.
 * - **Flat Int8 storage**: Stores only per-cluster centroids (never raw face embeddings) in
 *   packed primitive `ByteArray` buffers with per-vector max-abs scaling (~0.001–0.002 cosine
 *   error, 512 B/cluster for 512-d embeddings — 4× smaller than Float32 with zero per-vector
 *   object overhead).
 * - **Two-tier growable layout with O(1) slot reuse**:
 *   1. *Established tier* (`count >= 2` or locked/named): dynamically growable with up to
 *      [MAX_SUB_PROTOTYPES] lazy diverse Int8 sub-prototypes per cluster for glasses/beard/
 *      age/angle resilience (Ente-style multi-prototype coverage).
 *   2. *Singleton tier* (`count == 1`): dynamically growable packed Int8 pool backed by an
 *      O(1) free-slot stack so promoted singletons immediately recycle their slots with zero
 *      eviction loss.
 * - **SimHash64 prefilter**: 64-bit deterministic hyperplane signature (`Long.bitCount(a xor b)`)
 *   skips >90% of dot products once active clusters exceed [SIMHASH_MIN_SLOTS].
 * - **Modern open-source edge-case guards** (Immich / Ente / PhotoPrism patterns):
 *   1. *Core-first gating*: Only sharp, frontal, sufficiently large faces (`quality >= CORE_MIN_QUALITY`)
 *      can seed a new cluster or update centroids. Unmatched blurry/sideways faces return `null`
 *      (deferred border faces) for a chunked end-of-scan rescue pass.
 *   2. *Ambiguity margin guard*: Ambiguous matches between two distinct people within
 *      [FaceClustering.AMBIGUITY_MARGIN] return `null` instead of polluting either cluster.
 *   3. *Same-photo mutual exclusion*: Reusable per-photo `usedSlots` arrays + optional SQL
 *      `excludedClusterIds` guarantee two faces in the same still photo never share a cluster.
 *   4. *Burst fast-path*: Reuses cluster assignment across consecutive burst frames (<= 2.5 s)
 *      with high bounding-box IoU and visual sanity verification.
 *   5. *Dirty-only micro-merge*: When a singleton promotes to established (`count == 2`), checks
 *      only that cluster against unlocked established clusters and queues a merge if tightly matching.
 */
class InlineFaceAssigner(
    private val distanceThreshold: Double = FaceClustering.RECOMMENDED_DISTANCE_THRESHOLD,
    seeds: List<ClusterSeed> = emptyList(),
    private val rejectedClustersByFaceId: Map<String, Set<String>> = emptyMap()
) {
    data class ClusterSeed(
        val clusterId: String,
        val mean: FloatArray,
        val count: Int,
        val personId: String? = null,
        val isLocked: Boolean = false
    )

    data class DirtyClusterSummary(
        val clusterId: String,
        val mean: FloatArray,
        val count: Int
    )

    data class ClusterMerge(
        val fromClusterId: String,
        val intoClusterId: String
    )

    private data class BurstFrameEntry(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
        val clusterId: String,
        val isEstablished: Boolean,
        val slot: Int
    )

    private var dim: Int = 0
    private var scratchNorm: FloatArray = FloatArray(0)
    private var scratchQuant: ByteArray = ByteArray(0)
    private var scratchMerge: FloatArray = FloatArray(0)
    private var simHashBasis: IntArray = IntArray(0)

    // ---- Established tier (count >= 2 or locked/named; uncapped, dynamically growable) ----
    private var estCapacity: Int = 0
    private var estSize: Int = 0
    private var estCentroids: ByteArray = ByteArray(0)
    private var estScales: FloatArray = FloatArray(0)
    private var estSimHashes: LongArray = LongArray(0)
    private var estClusterIds: Array<String?> = emptyArray()
    private var estPersonIds: Array<String?> = emptyArray()
    private var estCounts: IntArray = IntArray(0)
    private var estWeights: FloatArray = FloatArray(0)
    private var estLocked: BooleanArray = BooleanArray(0)
    private var estDirty: BooleanArray = BooleanArray(0)
    private var estSubPrototypes: Array<ArrayList<QuantizedVec>?> = emptyArray()

    // ---- Singleton tier (count == 1; uncapped, dynamically growable with O(1) free-slot reuse) ----
    private var singCapacity: Int = 0
    private var singHighWater: Int = 0
    private var singCentroids: ByteArray = ByteArray(0)
    private var singScales: FloatArray = FloatArray(0)
    private var singSimHashes: LongArray = LongArray(0)
    private var singClusterIds: Array<String?> = emptyArray()
    private var singPersonIds: Array<String?> = emptyArray()
    private var singCounts: IntArray = IntArray(0)
    private var singWeights: FloatArray = FloatArray(0)
    private var singDirty: BooleanArray = BooleanArray(0)
    private var singActive: BooleanArray = BooleanArray(0)
    private var singFreeSlots: IntArray = IntArray(0)
    private var singFreeTop: Int = 0
    private var singActiveCount: Int = 0

    // ---- Per-photo reusable exclusion buffer (zero mediaUris sets in RAM) ----
    private var usedEstSlots: IntArray = IntArray(16)
    private var usedEstCount: Int = 0
    private var usedSingSlots: IntArray = IntArray(16)
    private var usedSingCount: Int = 0

    // ---- 1-entry burst cache ----
    private var lastBurstTimeMs: Long = Long.MIN_VALUE
    private var lastBurstEntries: ArrayList<BurstFrameEntry> = ArrayList(8)

    // ---- Pending micro-merges queued for the next DB batch commit ----
    private val pendingMerges = ArrayList<ClusterMerge>()

    private class QuantizedVec(
        val bytes: ByteArray,
        val scale: Float,
        val simHash: Long
    )

    init {
        val firstDim = seeds.firstOrNull { it.mean.isNotEmpty() }?.mean?.size ?: 0
        if (firstDim > 0) {
            var estHint = 0
            var singHint = 0
            for (s in seeds) {
                if (s.mean.size != firstDim) continue
                if (s.count >= 2 || s.isLocked) estHint++ else singHint++
            }
            ensureInitialized(firstDim, initialEstHint = estHint, initialSingHint = singHint)
            loadSeeds(seeds)
        }
    }

    val establishedCount: Int get() = estSize
    val activeSingletonCount: Int get() = singActiveCount
    val embeddingDim: Int get() = dim

    /**
     * Estimates current primitive-array heap footprint in bytes (for telemetry & unit tests).
     */
    fun estimatedHeapBytes(): Long {
        if (dim <= 0) return 0L
        var bytes = 0L
        bytes += estCentroids.size.toLong()
        bytes += estScales.size.toLong() * 4L
        bytes += estSimHashes.size.toLong() * 8L
        bytes += estCounts.size.toLong() * 4L
        bytes += estWeights.size.toLong() * 4L
        bytes += estLocked.size.toLong()
        bytes += estDirty.size.toLong()
        bytes += singCentroids.size.toLong()
        bytes += singScales.size.toLong() * 4L
        bytes += singSimHashes.size.toLong() * 8L
        bytes += singCounts.size.toLong() * 4L
        bytes += singWeights.size.toLong() * 4L
        bytes += singDirty.size.toLong()
        bytes += singActive.size.toLong()
        bytes += singFreeSlots.size.toLong() * 4L
        for (i in 0 until estSize) {
            val protos = estSubPrototypes[i] ?: continue
            bytes += protos.size.toLong() * (dim.toLong() + 16L)
        }
        return bytes
    }

    /**
     * Assigns all detected faces from a single photo or video inline.
     *
     * Returns a list of the exact same length as [detections], where each entry is either
     * the assigned `cluster_id` or `null` if the face was deferred (e.g., unmatched blurry
     * border face or ambiguous lookalike).
     */
    fun assignPhoto(
        detections: List<RawFaceDetection>,
        isVideo: Boolean = false,
        creationTimeMs: Long = 0L,
        faceIds: List<String>? = null,
        excludedClusterIds: Set<String> = emptySet()
    ): List<String?> {
        if (detections.isEmpty()) return emptyList()

        val result = MutableList<String?>(detections.size) { null }
        usedEstCount = 0
        usedSingCount = 0

        // Sort face indices by quality descending so sharp, frontal faces claim slots first.
        val qualities = FloatArray(detections.size)
        val badFlags = BooleanArray(detections.size)
        val order = IntArray(detections.size) { it }
        for (i in detections.indices) {
            val det = detections[i]
            val boxW = (det.right - det.left).coerceAtLeast(0f)
            val boxH = (det.bottom - det.top).coerceAtLeast(0f)
            badFlags[i] = isBadDetection(det)
            qualities[i] = YoloFacePipeline.computeContinuousQuality(
                score = det.score,
                blurValue = det.blurValue,
                isSideways = det.isSideways,
                boxWidthNorm = boxW,
                boxHeightNorm = boxH
            )
        }
        // Simple insertion sort (photos rarely have >20 faces; zero boxing)
        for (i in 1 until order.size) {
            val key = order[i]
            val keyQ = qualities[key]
            val keyBad = badFlags[key]
            var j = i - 1
            while (j >= 0) {
                val prev = order[j]
                val prevWorse = (badFlags[prev] && !keyBad) ||
                    (badFlags[prev] == keyBad && qualities[prev] < keyQ)
                if (!prevWorse) break
                order[j + 1] = prev
                j--
            }
            order[j + 1] = key
        }

        val canUseBurst = !isVideo &&
            creationTimeMs > 0L &&
            lastBurstTimeMs > 0L &&
            abs(creationTimeMs - lastBurstTimeMs) <= BURST_WINDOW_MS &&
            lastBurstEntries.isNotEmpty()
        val nextBurstEntries = if (!isVideo && creationTimeMs > 0L) ArrayList<BurstFrameEntry>(detections.size) else null

        for (idx in order) {
            val det = detections[idx]
            val emb = det.embedding
            if (emb.isEmpty()) continue
            if (dim == 0) {
                ensureInitialized(emb.size, initialEstHint = 0, initialSingHint = 0)
            }
            if (emb.size != dim) continue

            val normOk = normalizeIntoScratch(emb)
            if (!normOk) continue
            val qScale = quantizeUnitVector(scratchNorm, scratchQuant, 0)
            if (qScale <= 0f) continue
            val qHash = computeSimHash64(scratchNorm, simHashBasis)

            val quality = qualities[idx]
            val bad = badFlags[idx]
            val boxArea = (det.right - det.left).coerceAtLeast(0f) * (det.bottom - det.top).coerceAtLeast(0f)
            val isCore = !bad && quality >= FaceClustering.CORE_MIN_QUALITY && boxArea >= MIN_SEED_BOX_AREA
            val faceId = faceIds?.getOrNull(idx)
            val rejected = if (faceId != null) rejectedClustersByFaceId[faceId] else null

            // 1. Burst fast-path: same camera burst within 2.5s + high bbox IoU + visual sanity gate
            if (canUseBurst) {
                val burstHit = tryMatchBurstFrame(det, qScale, isVideo, rejected, excludedClusterIds)
                if (burstHit != null) {
                    val assignedCid = applyMatch(
                        isEstablished = burstHit.isEstablished,
                        slot = burstHit.slot,
                        qScale = qScale,
                        qHash = qHash,
                        quality = quality,
                        bad = bad,
                        isCore = isCore,
                        isVideo = isVideo,
                        excludedClusterIds = excludedClusterIds
                    )
                    result[idx] = assignedCid
                    if (nextBurstEntries != null) {
                        val estSlot = findEstSlotByClusterId(assignedCid)
                        if (estSlot >= 0) {
                            nextBurstEntries.add(BurstFrameEntry(det.left, det.top, det.right, det.bottom, assignedCid, true, estSlot))
                        } else if (!burstHit.isEstablished) {
                            nextBurstEntries.add(BurstFrameEntry(det.left, det.top, det.right, det.bottom, assignedCid, false, burstHit.slot))
                        }
                    }
                    continue
                }
            }

            // 2. Full inline lookup across Established + Singleton tiers
            val effectiveThreshold = FaceClustering.effectiveThresholdForQuality(distanceThreshold, quality, bad)
            val nonCoreBorderThreshold = min(effectiveThreshold, FaceClustering.conservativeThreshold(distanceThreshold))

            val match = findBestMatch(
                qScale = qScale,
                qHash = qHash,
                isCore = isCore,
                effectiveThreshold = effectiveThreshold,
                nonCoreBorderThreshold = nonCoreBorderThreshold,
                isVideo = isVideo,
                rejected = rejected,
                excludedClusterIds = excludedClusterIds
            )

            when (match.status) {
                MatchStatus.MATCHED -> {
                    val assignedCid = applyMatch(
                        isEstablished = match.isEstablished,
                        slot = match.slot,
                        qScale = qScale,
                        qHash = qHash,
                        quality = quality,
                        bad = bad,
                        isCore = isCore,
                        isVideo = isVideo,
                        excludedClusterIds = excludedClusterIds
                    )
                    result[idx] = assignedCid
                    if (nextBurstEntries != null) {
                        val finalEstSlot = if (match.isEstablished) match.slot else findEstSlotByClusterId(assignedCid)
                        if (finalEstSlot >= 0) {
                            nextBurstEntries.add(
                                BurstFrameEntry(det.left, det.top, det.right, det.bottom, assignedCid, true, finalEstSlot)
                            )
                        }
                    }
                }
                MatchStatus.AMBIGUOUS -> {
                    // Ambiguity guard (twins / lookalike siblings): do not pollute either cluster.
                    result[idx] = null
                }
                MatchStatus.NONE -> {
                    if (isCore) {
                        val newSlot = allocateSingletonSlot(qScale, qHash, quality)
                        val newCid = singClusterIds[newSlot]!!
                        if (!isVideo) recordUsedSingSlot(newSlot)
                        result[idx] = newCid
                        nextBurstEntries?.add(
                            BurstFrameEntry(det.left, det.top, det.right, det.bottom, newCid, false, newSlot)
                        )
                    } else {
                        // Immich/PhotoPrism core-first guard: unmatched blurry/sideways face is
                        // deferred (`null`) so it never seeds a junk cluster; end-of-scan rescue
                        // will attach it once sharp photos of that person have been seen.
                        result[idx] = null
                    }
                }
            }
        }

        if (nextBurstEntries != null && nextBurstEntries.isNotEmpty()) {
            lastBurstTimeMs = creationTimeMs
            lastBurstEntries = nextBurstEntries
        }

        return result
    }

    /**
     * Attempts to attach a single deferred border/unassigned or orphan face to an
     * already-established cluster without ever creating new junk clusters or mutating
     * established centroids.
     */
    fun assignDeferredBorderFace(
        embedding: FloatArray,
        quality: Float,
        bad: Boolean,
        rejectedClusterIds: Set<String> = emptySet(),
        excludedClusterIds: Set<String> = emptySet()
    ): String? {
        if (dim <= 0 || embedding.size != dim || estSize == 0) return null
        if (!normalizeIntoScratch(embedding)) return null
        val qScale = quantizeUnitVector(scratchNorm, scratchQuant, 0)
        if (qScale <= 0f) return null
        val qHash = computeSimHash64(scratchNorm, simHashBasis)

        val effectiveThreshold = FaceClustering.effectiveThresholdForQuality(distanceThreshold, quality, bad)
        val useSimHash = estSize > SIMHASH_MIN_SLOTS

        var bestSlot = -1
        var bestDist = Double.MAX_VALUE
        var secondDist = Double.MAX_VALUE
        var bestPersonId: String? = null

        for (s in 0 until estSize) {
            val cid = estClusterIds[s] ?: continue
            if (cid in rejectedClusterIds || cid in excludedClusterIds) continue
            if (useSimHash && hammingDistance(qHash, estSimHashes[s]) > SIMHASH_MAX_HAMMING && estSubPrototypes[s] == null) {
                continue
            }
            val dist = minDistanceToEstablishedSlot(s, qScale, qHash, useSimHash)
            if (dist < bestDist) {
                if (bestSlot >= 0 && !samePerson(bestPersonId, estPersonIds[s])) {
                    secondDist = bestDist
                }
                bestDist = dist
                bestSlot = s
                bestPersonId = estPersonIds[s]
            } else if (dist < secondDist && !samePerson(bestPersonId, estPersonIds[s])) {
                secondDist = dist
            }
        }

        if (bestSlot < 0 || bestDist > effectiveThreshold) return null
        if (secondDist < Double.MAX_VALUE && (secondDist - bestDist) < FaceClustering.AMBIGUITY_MARGIN) {
            return null
        }

        // Attach border face to established cluster without mutating its centroid.
        estCounts[bestSlot]++
        estDirty[bestSlot] = true
        return estClusterIds[bestSlot]
    }

    /**
     * Drains all cluster summaries modified since the previous drain, dequantizing their
     * unit centroids for SQLite `cluster_summary` persistence.
     */
    fun drainDirtySummaries(): List<DirtyClusterSummary> {
        if (dim <= 0) return emptyList()
        val out = ArrayList<DirtyClusterSummary>()
        for (s in 0 until estSize) {
            if (!estDirty[s]) continue
            val cid = estClusterIds[s] ?: continue
            out.add(
                DirtyClusterSummary(
                    clusterId = cid,
                    mean = dequantizeVector(estCentroids, s * dim, estScales[s]),
                    count = estCounts[s]
                )
            )
            estDirty[s] = false
        }
        for (s in 0 until singHighWater) {
            if (!singActive[s] || !singDirty[s]) continue
            val cid = singClusterIds[s] ?: continue
            out.add(
                DirtyClusterSummary(
                    clusterId = cid,
                    mean = dequantizeVector(singCentroids, s * dim, singScales[s]),
                    count = singCounts[s].coerceAtLeast(1)
                )
            )
            singDirty[s] = false
        }
        return out
    }

    /**
     * Drains any dirty-only micro-merges detected when singletons promoted to established clusters.
     */
    fun drainPendingMerges(): List<ClusterMerge> {
        if (pendingMerges.isEmpty()) return emptyList()
        val copy = pendingMerges.toList()
        pendingMerges.clear()
        return copy
    }

    // ---- Internal Storage & Matching ----

    private enum class MatchStatus { MATCHED, AMBIGUOUS, NONE }

    private data class MatchCandidate(
        val status: MatchStatus,
        val isEstablished: Boolean = false,
        val slot: Int = -1,
        val dist: Double = Double.MAX_VALUE
    )

    private fun ensureInitialized(embeddingDim: Int, initialEstHint: Int, initialSingHint: Int) {
        dim = embeddingDim
        scratchNorm = FloatArray(dim)
        scratchQuant = ByteArray(dim)
        scratchMerge = FloatArray(dim)
        simHashBasis = buildSimHashBasis(dim)

        val initEstCap = max(64, initialEstHint + 64)
        estCapacity = initEstCap
        estSize = 0
        estCentroids = ByteArray(initEstCap * dim)
        estScales = FloatArray(initEstCap)
        estSimHashes = LongArray(initEstCap)
        estClusterIds = arrayOfNulls(initEstCap)
        estPersonIds = arrayOfNulls(initEstCap)
        estCounts = IntArray(initEstCap)
        estWeights = FloatArray(initEstCap)
        estLocked = BooleanArray(initEstCap)
        estDirty = BooleanArray(initEstCap)
        estSubPrototypes = arrayOfNulls(initEstCap)

        val initSingCap = max(64, initialSingHint + 64)
        singCapacity = initSingCap
        singHighWater = 0
        singCentroids = ByteArray(initSingCap * dim)
        singScales = FloatArray(initSingCap)
        singSimHashes = LongArray(initSingCap)
        singClusterIds = arrayOfNulls(initSingCap)
        singPersonIds = arrayOfNulls(initSingCap)
        singCounts = IntArray(initSingCap)
        singWeights = FloatArray(initSingCap)
        singDirty = BooleanArray(initSingCap)
        singActive = BooleanArray(initSingCap)
        singFreeSlots = IntArray(64)
        singFreeTop = 0
        singActiveCount = 0
    }

    private fun loadSeeds(seeds: List<ClusterSeed>) {
        for (seed in seeds) {
            if (seed.mean.size != dim) continue
            if (!normalizeIntoScratch(seed.mean)) continue
            val scale = quantizeUnitVector(scratchNorm, scratchQuant, 0)
            if (scale <= 0f) continue
            val hash = computeSimHash64(scratchNorm, simHashBasis)
            val isEst = seed.count >= 2 || seed.isLocked
            if (isEst) {
                ensureEstCapacity(estSize + 1)
                val slot = estSize++
                System.arraycopy(scratchQuant, 0, estCentroids, slot * dim, dim)
                estScales[slot] = scale
                estSimHashes[slot] = hash
                estClusterIds[slot] = seed.clusterId
                estPersonIds[slot] = seed.personId
                estCounts[slot] = seed.count.coerceAtLeast(1)
                estWeights[slot] = seed.count.coerceAtLeast(1).toFloat()
                estLocked[slot] = seed.isLocked
                estDirty[slot] = false
                estSubPrototypes[slot] = null
            } else {
                val slot = nextSingletonSlot()
                System.arraycopy(scratchQuant, 0, singCentroids, slot * dim, dim)
                singScales[slot] = scale
                singSimHashes[slot] = hash
                singClusterIds[slot] = seed.clusterId
                singPersonIds[slot] = seed.personId
                singCounts[slot] = seed.count.coerceAtLeast(1)
                singWeights[slot] = seed.count.coerceAtLeast(1).toFloat()
                singDirty[slot] = false
                singActive[slot] = true
                singActiveCount++
            }
        }
    }

    private fun ensureEstCapacity(needed: Int) {
        if (needed <= estCapacity) return
        val newCap = max(needed, estCapacity * 2)
        estCentroids = estCentroids.copyOf(newCap * dim)
        estScales = estScales.copyOf(newCap)
        estSimHashes = estSimHashes.copyOf(newCap)
        estClusterIds = estClusterIds.copyOf(newCap)
        estPersonIds = estPersonIds.copyOf(newCap)
        estCounts = estCounts.copyOf(newCap)
        estWeights = estWeights.copyOf(newCap)
        estLocked = estLocked.copyOf(newCap)
        estDirty = estDirty.copyOf(newCap)
        estSubPrototypes = estSubPrototypes.copyOf(newCap)
        estCapacity = newCap
    }

    private fun ensureSingCapacity(needed: Int) {
        if (needed <= singCapacity) return
        val newCap = max(needed, singCapacity * 2)
        singCentroids = singCentroids.copyOf(newCap * dim)
        singScales = singScales.copyOf(newCap)
        singSimHashes = singSimHashes.copyOf(newCap)
        singClusterIds = singClusterIds.copyOf(newCap)
        singPersonIds = singPersonIds.copyOf(newCap)
        singCounts = singCounts.copyOf(newCap)
        singWeights = singWeights.copyOf(newCap)
        singDirty = singDirty.copyOf(newCap)
        singActive = singActive.copyOf(newCap)
        singCapacity = newCap
    }

    private fun nextSingletonSlot(): Int {
        if (singFreeTop > 0) {
            return singFreeSlots[--singFreeTop]
        }
        val slot = singHighWater++
        ensureSingCapacity(singHighWater)
        return slot
    }

    private fun freeSingletonSlot(slot: Int) {
        singActive[slot] = false
        singDirty[slot] = false
        singCounts[slot] = 0
        singClusterIds[slot] = null
        singPersonIds[slot] = null
        singActiveCount = (singActiveCount - 1).coerceAtLeast(0)
        if (singFreeTop >= singFreeSlots.size) {
            singFreeSlots = singFreeSlots.copyOf(max(64, singFreeSlots.size * 2))
        }
        singFreeSlots[singFreeTop++] = slot
    }

    private fun findBestMatch(
        qScale: Float,
        qHash: Long,
        isCore: Boolean,
        effectiveThreshold: Double,
        nonCoreBorderThreshold: Double,
        isVideo: Boolean,
        rejected: Set<String>?,
        excludedClusterIds: Set<String>
    ): MatchCandidate {
        val totalActive = estSize + singActiveCount
        val useSimHash = totalActive > SIMHASH_MIN_SLOTS

        var bestIsEst = false
        var bestSlot = -1
        var bestDist = Double.MAX_VALUE
        var bestPersonId: String? = null
        var secondDist = Double.MAX_VALUE

        // 1. Scan Established tier
        for (s in 0 until estSize) {
            val cid = estClusterIds[s] ?: continue
            if (!isVideo && isEstSlotUsed(s)) continue
            if (cid in excludedClusterIds) continue
            if (rejected != null && cid in rejected) continue
            if (useSimHash && hammingDistance(qHash, estSimHashes[s]) > SIMHASH_MAX_HAMMING && estSubPrototypes[s] == null) {
                continue
            }
            val dist = minDistanceToEstablishedSlot(s, qScale, qHash, useSimHash)
            if (dist <= effectiveThreshold) {
                if (dist < bestDist) {
                    if (bestSlot >= 0 && !samePerson(bestPersonId, estPersonIds[s])) {
                        secondDist = bestDist
                    }
                    bestDist = dist
                    bestIsEst = true
                    bestSlot = s
                    bestPersonId = estPersonIds[s]
                } else if (dist < secondDist && !samePerson(bestPersonId, estPersonIds[s])) {
                    secondDist = dist
                }
            }
        }

        // 2. Scan Singleton tier
        // Non-core/blurry faces require tighter conservative threshold against singletons to prevent chaining.
        val singThreshold = if (isCore) effectiveThreshold else nonCoreBorderThreshold
        for (s in 0 until singHighWater) {
            if (!singActive[s]) continue
            val cid = singClusterIds[s] ?: continue
            if (!isVideo && isSingSlotUsed(s)) continue
            if (cid in excludedClusterIds) continue
            if (rejected != null && cid in rejected) continue
            if (useSimHash && hammingDistance(qHash, singSimHashes[s]) > SIMHASH_MAX_HAMMING) {
                continue
            }
            val dist = quantizedCosineDistance(scratchQuant, 0, qScale, singCentroids, s * dim, singScales[s])
            if (dist <= singThreshold) {
                if (dist < bestDist) {
                    if (bestSlot >= 0 && !samePerson(bestPersonId, singPersonIds[s])) {
                        secondDist = bestDist
                    }
                    bestDist = dist
                    bestIsEst = false
                    bestSlot = s
                    bestPersonId = singPersonIds[s]
                } else if (dist < secondDist && !samePerson(bestPersonId, singPersonIds[s])) {
                    secondDist = dist
                }
            }
        }

        if (bestSlot < 0) return MatchCandidate(MatchStatus.NONE)
        if (secondDist < Double.MAX_VALUE && (secondDist - bestDist) < FaceClustering.AMBIGUITY_MARGIN) {
            return MatchCandidate(MatchStatus.AMBIGUOUS)
        }
        return MatchCandidate(MatchStatus.MATCHED, isEstablished = bestIsEst, slot = bestSlot, dist = bestDist)
    }

    private fun applyMatch(
        isEstablished: Boolean,
        slot: Int,
        qScale: Float,
        qHash: Long,
        quality: Float,
        bad: Boolean,
        isCore: Boolean,
        isVideo: Boolean,
        excludedClusterIds: Set<String>
    ): String {
        if (isEstablished) {
            val cid = estClusterIds[slot]!!
            if (!isVideo) recordUsedEstSlot(slot)
            estCounts[slot]++
            if (isCore) {
                val distBeforeUpdate = quantizedCosineDistance(
                    scratchQuant, 0, qScale,
                    estCentroids, slot * dim, estScales[slot]
                )
                val wNew = FaceClustering.centroidWeightForQuality(quality, bad)
                updateCentroidInPlace(
                    centroids = estCentroids,
                    scales = estScales,
                    simHashes = estSimHashes,
                    weights = estWeights,
                    slot = slot,
                    wNew = wNew
                )
                if (distBeforeUpdate >= PROTOTYPE_DIVERSITY_THRESHOLD) {
                    maybeAddSubPrototype(slot, qScale, qHash)
                }
            }
            estDirty[slot] = true
            return cid
        } else {
            // Singleton matched a second face!
            if (isCore) {
                // Promote singleton -> established tier (uncapped)
                val cid = singClusterIds[slot]!!
                val pid = singPersonIds[slot]
                ensureEstCapacity(estSize + 1)
                val newEstSlot = estSize++

                val wOld = singWeights[slot]
                val wNew = FaceClustering.centroidWeightForQuality(quality, bad)
                mergeIntoSlot(
                    srcBytes = singCentroids,
                    srcOffset = slot * dim,
                    srcScale = singScales[slot],
                    wOld = wOld,
                    wNew = wNew,
                    dstBytes = estCentroids,
                    dstScales = estScales,
                    dstSimHashes = estSimHashes,
                    dstWeights = estWeights,
                    dstSlot = newEstSlot
                )
                estClusterIds[newEstSlot] = cid
                estPersonIds[newEstSlot] = pid
                estCounts[newEstSlot] = singCounts[slot].coerceAtLeast(1) + 1
                estLocked[newEstSlot] = false
                estDirty[newEstSlot] = true
                estSubPrototypes[newEstSlot] = null

                // Recycle singleton slot immediately via O(1) free-slot stack
                freeSingletonSlot(slot)

                // Dirty-only micro-merge check against existing unlocked established clusters
                val mergedIntoSlot = tryMicroMergePromotedCluster(newEstSlot, excludedClusterIds)
                val finalSlot = if (mergedIntoSlot >= 0) mergedIntoSlot else newEstSlot
                if (!isVideo) recordUsedEstSlot(finalSlot)
                return estClusterIds[finalSlot]!!
            } else {
                // Border face matched a singleton: keep singleton centroid intact
                val cid = singClusterIds[slot]!!
                if (!isVideo) recordUsedSingSlot(slot)
                singCounts[slot] = singCounts[slot].coerceAtLeast(1) + 1
                singDirty[slot] = true
                return cid
            }
        }
    }

    /**
     * When a singleton promotes to an established cluster (`count == 2`), check *only* this
     * newly promoted cluster against existing unlocked established clusters. If it falls within
     * `conservativeThreshold(distanceThreshold)` (and isn't already used in the current photo),
     * fold it into the existing cluster and queue a [ClusterMerge] for the DB batch commit.
     */
    private fun tryMicroMergePromotedCluster(
        promotedSlot: Int,
        excludedClusterIds: Set<String>
    ): Int {
        val promotedCid = estClusterIds[promotedSlot] ?: return -1
        val promotedScale = estScales[promotedSlot]
        val promotedHash = estSimHashes[promotedSlot]
        val mergeThreshold = FaceClustering.conservativeThreshold(distanceThreshold)
        val useSimHash = estSize > SIMHASH_MIN_SLOTS

        var bestTarget = -1
        var bestDist = Double.MAX_VALUE
        for (s in 0 until estSize) {
            if (s == promotedSlot) continue
            if (estLocked[s]) continue
            val targetCidCandidate = estClusterIds[s] ?: continue
            if (targetCidCandidate in excludedClusterIds) continue
            if (isEstSlotUsed(s)) continue
            if (useSimHash && hammingDistance(promotedHash, estSimHashes[s]) > SIMHASH_MAX_HAMMING) continue
            val d = quantizedCosineDistance(
                estCentroids, promotedSlot * dim, promotedScale,
                estCentroids, s * dim, estScales[s]
            )
            if (d <= mergeThreshold && d < bestDist) {
                bestDist = d
                bestTarget = s
            }
        }
        if (bestTarget < 0) return -1

        val targetCid = estClusterIds[bestTarget]!!
        // Fold promoted centroid into target
        val wTarget = estWeights[bestTarget]
        val wPromoted = estWeights[promotedSlot]
        val targetOff = bestTarget * dim
        val promOff = promotedSlot * dim
        val targetScale = estScales[bestTarget]
        var normSq = 0.0
        for (i in 0 until dim) {
            val v = estCentroids[targetOff + i].toFloat() * targetScale * wTarget +
                estCentroids[promOff + i].toFloat() * promotedScale * wPromoted
            scratchMerge[i] = v
            normSq += v.toDouble() * v.toDouble()
        }
        val norm = sqrt(normSq).toFloat()
        if (norm > 1e-12f) {
            for (i in 0 until dim) {
                scratchMerge[i] = scratchMerge[i] / norm
            }
            val scale = quantizeUnitVector(scratchMerge, estCentroids, targetOff)
            if (scale > 0f) {
                estScales[bestTarget] = scale
                estSimHashes[bestTarget] = computeSimHash64(scratchMerge, simHashBasis)
            }
        }
        estCounts[bestTarget] += estCounts[promotedSlot]
        estWeights[bestTarget] = wTarget + wPromoted
        estDirty[bestTarget] = true

        // Pop the promoted slot (it is always the last slot estSize - 1)
        estClusterIds[promotedSlot] = null
        estPersonIds[promotedSlot] = null
        estDirty[promotedSlot] = false
        estSubPrototypes[promotedSlot] = null
        if (promotedSlot == estSize - 1) {
            estSize--
        }

        pendingMerges.add(ClusterMerge(fromClusterId = promotedCid, intoClusterId = targetCid))
        return bestTarget
    }

    private fun allocateSingletonSlot(qScale: Float, qHash: Long, quality: Float): Int {
        val slot = nextSingletonSlot()
        System.arraycopy(scratchQuant, 0, singCentroids, slot * dim, dim)
        singScales[slot] = qScale
        singSimHashes[slot] = qHash
        singClusterIds[slot] = FaceClustering.newClusterId()
        singPersonIds[slot] = null
        singCounts[slot] = 1
        singWeights[slot] = FaceClustering.centroidWeightForQuality(quality, bad = false)
        singDirty[slot] = true
        singActive[slot] = true
        singActiveCount++
        return slot
    }

    private fun tryMatchBurstFrame(
        det: RawFaceDetection,
        qScale: Float,
        isVideo: Boolean,
        rejected: Set<String>?,
        excludedClusterIds: Set<String>
    ): BurstFrameEntry? {
        val burstVisualLimit = distanceThreshold * 1.05
        var bestEntry: BurstFrameEntry? = null
        var bestIou = BURST_MIN_IOU
        for (entry in lastBurstEntries) {
            if (entry.clusterId in excludedClusterIds) continue
            if (rejected != null && entry.clusterId in rejected) continue
            val iou = boxIoU(det.left, det.top, det.right, det.bottom, entry.left, entry.top, entry.right, entry.bottom)
            if (iou < bestIou) continue
            if (entry.isEstablished) {
                val s = entry.slot
                if (s < 0 || s >= estSize || estClusterIds[s] != entry.clusterId) continue
                if (!isVideo && isEstSlotUsed(s)) continue
                val dist = minDistanceToEstablishedSlot(s, qScale, 0L, useSimHash = false)
                if (dist <= burstVisualLimit) {
                    bestIou = iou
                    bestEntry = entry
                }
            } else {
                val s = entry.slot
                if (s < 0 || s >= singHighWater || !singActive[s] || singClusterIds[s] != entry.clusterId) continue
                if (!isVideo && isSingSlotUsed(s)) continue
                val dist = quantizedCosineDistance(scratchQuant, 0, qScale, singCentroids, s * dim, singScales[s])
                if (dist <= burstVisualLimit) {
                    bestIou = iou
                    bestEntry = entry
                }
            }
        }
        return bestEntry
    }

    private fun minDistanceToEstablishedSlot(
        slot: Int,
        qScale: Float,
        qHash: Long,
        useSimHash: Boolean
    ): Double {
        var best = quantizedCosineDistance(scratchQuant, 0, qScale, estCentroids, slot * dim, estScales[slot])
        val protos = estSubPrototypes[slot] ?: return best
        for (i in protos.indices) {
            val p = protos[i]
            if (useSimHash && hammingDistance(qHash, p.simHash) > SIMHASH_MAX_HAMMING) continue
            val d = quantizedCosineDistance(scratchQuant, 0, qScale, p.bytes, 0, p.scale)
            if (d < best) best = d
        }
        return best
    }

    private fun maybeAddSubPrototype(slot: Int, qScale: Float, qHash: Long) {
        val list = estSubPrototypes[slot] ?: ArrayList<QuantizedVec>(MAX_SUB_PROTOTYPES).also {
            estSubPrototypes[slot] = it
        }
        if (list.size >= MAX_SUB_PROTOTYPES) return
        for (existing in list) {
            val d = quantizedCosineDistance(scratchQuant, 0, qScale, existing.bytes, 0, existing.scale)
            if (d < PROTOTYPE_DIVERSITY_THRESHOLD) return
        }
        list.add(QuantizedVec(scratchQuant.copyOf(), qScale, qHash))
    }

    private fun updateCentroidInPlace(
        centroids: ByteArray,
        scales: FloatArray,
        simHashes: LongArray,
        weights: FloatArray,
        slot: Int,
        wNew: Float
    ) {
        mergeIntoSlot(
            srcBytes = centroids,
            srcOffset = slot * dim,
            srcScale = scales[slot],
            wOld = weights[slot],
            wNew = wNew,
            dstBytes = centroids,
            dstScales = scales,
            dstSimHashes = simHashes,
            dstWeights = weights,
            dstSlot = slot
        )
    }

    private fun mergeIntoSlot(
        srcBytes: ByteArray,
        srcOffset: Int,
        srcScale: Float,
        wOld: Float,
        wNew: Float,
        dstBytes: ByteArray,
        dstScales: FloatArray,
        dstSimHashes: LongArray,
        dstWeights: FloatArray,
        dstSlot: Int
    ) {
        var normSq = 0.0
        for (i in 0 until dim) {
            val oldVal = srcBytes[srcOffset + i].toFloat() * srcScale
            val merged = oldVal * wOld + scratchNorm[i] * wNew
            scratchMerge[i] = merged
            normSq += merged.toDouble() * merged.toDouble()
        }
        val norm = sqrt(normSq).toFloat()
        if (norm <= 1e-12f) return
        for (i in 0 until dim) {
            scratchMerge[i] = scratchMerge[i] / norm
        }
        val scale = quantizeUnitVector(scratchMerge, dstBytes, dstSlot * dim)
        if (scale <= 0f) return
        dstScales[dstSlot] = scale
        dstSimHashes[dstSlot] = computeSimHash64(scratchMerge, simHashBasis)
        dstWeights[dstSlot] = wOld + wNew
    }

    // ---- Low-level Vector / Quantization / SimHash Helpers ----

    private fun normalizeIntoScratch(vec: FloatArray): Boolean {
        var normSq = 0.0
        for (i in 0 until dim) {
            val v = vec[i]
            if (!v.isFinite()) return false
            normSq += v.toDouble() * v.toDouble()
        }
        val norm = sqrt(normSq).toFloat()
        if (norm <= 1e-12f) return false
        for (i in 0 until dim) {
            scratchNorm[i] = vec[i] / norm
        }
        return true
    }

    private fun dequantizeVector(bytes: ByteArray, offset: Int, scale: Float): FloatArray {
        val out = FloatArray(dim)
        var normSq = 0.0
        for (i in 0 until dim) {
            val v = bytes[offset + i].toFloat() * scale
            out[i] = v
            normSq += v.toDouble() * v.toDouble()
        }
        val norm = sqrt(normSq).toFloat()
        if (norm > 1e-12f) {
            for (i in 0 until dim) out[i] /= norm
        }
        return out
    }

    private fun quantizedCosineDistance(
        a: ByteArray,
        offA: Int,
        scaleA: Float,
        b: ByteArray,
        offB: Int,
        scaleB: Float
    ): Double = 1.0 - quantizedDot(a, offA, scaleA, b, offB, scaleB, dim)

    private fun findEstSlotByClusterId(clusterId: String): Int {
        for (s in 0 until estSize) {
            if (estClusterIds[s] == clusterId) return s
        }
        return -1
    }

    private fun isEstSlotUsed(slot: Int): Boolean {
        for (i in 0 until usedEstCount) {
            if (usedEstSlots[i] == slot) return true
        }
        return false
    }

    private fun recordUsedEstSlot(slot: Int) {
        if (usedEstCount >= usedEstSlots.size) {
            usedEstSlots = usedEstSlots.copyOf(usedEstSlots.size * 2)
        }
        usedEstSlots[usedEstCount++] = slot
    }

    private fun isSingSlotUsed(slot: Int): Boolean {
        for (i in 0 until usedSingCount) {
            if (usedSingSlots[i] == slot) return true
        }
        return false
    }

    private fun recordUsedSingSlot(slot: Int) {
        if (usedSingCount >= usedSingSlots.size) {
            usedSingSlots = usedSingSlots.copyOf(usedSingSlots.size * 2)
        }
        usedSingSlots[usedSingCount++] = slot
    }

    private fun samePerson(a: String?, b: String?): Boolean =
        !a.isNullOrBlank() && a == b

    private fun isBadDetection(det: RawFaceDetection): Boolean =
        det.blurValue < YoloFaceConstants.LAPLACIAN_HARD_THRESHOLD ||
            det.score < YoloFaceConstants.MIN_QUALITY_FACE_SCORE ||
            det.isSideways

    private fun boxIoU(
        l1: Float, t1: Float, r1: Float, b1: Float,
        l2: Float, t2: Float, r2: Float, b2: Float
    ): Float {
        val ix1 = max(l1, l2)
        val iy1 = max(t1, t2)
        val ix2 = min(r1, r2)
        val iy2 = min(b1, b2)
        val iw = (ix2 - ix1).coerceAtLeast(0f)
        val ih = (iy2 - iy1).coerceAtLeast(0f)
        val inter = iw * ih
        if (inter <= 0f) return 0f
        val area1 = (r1 - l1).coerceAtLeast(0f) * (b1 - t1).coerceAtLeast(0f)
        val area2 = (r2 - l2).coerceAtLeast(0f) * (b2 - t2).coerceAtLeast(0f)
        val union = area1 + area2 - inter
        return if (union <= 1e-6f) 0f else inter / union
    }

    companion object {
        const val SIMHASH_MIN_SLOTS = 256
        const val SIMHASH_MAX_HAMMING = 34
        private const val MAX_SUB_PROTOTYPES = 3
        private const val PROTOTYPE_DIVERSITY_THRESHOLD = 0.22
        private const val MIN_SEED_BOX_AREA = 0.0004f
        private const val BURST_WINDOW_MS = 2_500L
        private const val BURST_MIN_IOU = 0.55f
        private const val SIMHASH_PROBES_PER_BIT = 8

        /**
         * Quantizes a unit-length [unitVec] into [dst] starting at [dstOffset] using symmetric
         * per-vector max-abs Int8 scaling (`[-127, 127]`). Returns the scale factor (`maxAbs / 127f`),
         * or `0f` if the vector is degenerate.
         */
        fun quantizeUnitVector(unitVec: FloatArray, dst: ByteArray, dstOffset: Int): Float {
            var maxAbs = 0f
            for (i in unitVec.indices) {
                val v = unitVec[i]
                if (!v.isFinite()) return 0f
                val a = abs(v)
                if (a > maxAbs) maxAbs = a
            }
            if (maxAbs <= 1e-12f) return 0f
            val scale = maxAbs / 127f
            val invScale = 127f / maxAbs
            for (i in unitVec.indices) {
                dst[dstOffset + i] = (unitVec[i] * invScale).roundToInt().coerceIn(-127, 127).toByte()
            }
            return scale
        }

        /**
         * Fast Int8 dot product clamped to `[-1.0, 1.0]` for unit-length quantized vectors.
         */
        fun quantizedDot(
            a: ByteArray,
            offA: Int,
            scaleA: Float,
            b: ByteArray,
            offB: Int,
            scaleB: Float,
            dim: Int
        ): Double {
            var dot = 0
            var i = 0
            val limit4 = dim - 3
            while (i < limit4) {
                dot += a[offA + i].toInt() * b[offB + i].toInt() +
                    a[offA + i + 1].toInt() * b[offB + i + 1].toInt() +
                    a[offA + i + 2].toInt() * b[offB + i + 2].toInt() +
                    a[offA + i + 3].toInt() * b[offB + i + 3].toInt()
                i += 4
            }
            while (i < dim) {
                dot += a[offA + i].toInt() * b[offB + i].toInt()
                i++
            }
            return (dot.toDouble() * scaleA.toDouble() * scaleB.toDouble()).coerceIn(-1.0, 1.0)
        }

        /**
         * Builds a deterministic sparse random-projection basis (64 bits × 8 signed indices)
         * using SplitMix64 so hashes are reproducible across runs and zero-allocation to query.
         */
        fun buildSimHashBasis(dim: Int): IntArray {
            val out = IntArray(64 * SIMHASH_PROBES_PER_BIT)
            var state = 0x9E3779B97F4A7C15UL.toLong()
            for (i in out.indices) {
                state += 0x9E3779B97F4A7C15UL.toLong()
                var z = state
                z = (z xor (z ushr 30)) * -0x40A7B892E31B1A47L
                z = (z xor (z ushr 27)) * -0x6B2FB644ECACEA89L
                z = z xor (z ushr 31)
                val idx = ((z ushr 1) % dim.toLong()).toInt().let { if (it < 0) it + dim else it }
                val signBit = if ((z and 1L) != 0L) Int.MIN_VALUE else 0
                out[i] = idx or signBit
            }
            return out
        }

        /**
         * Computes a 64-bit locality-sensitive SimHash signature for a unit vector.
         */
        fun computeSimHash64(unitVec: FloatArray, basis: IntArray): Long {
            var bits = 0L
            val probesPerBit = SIMHASH_PROBES_PER_BIT
            for (b in 0 until 64) {
                val base = b * probesPerBit
                var acc = 0f
                for (p in 0 until probesPerBit) {
                    val packed = basis[base + p]
                    val idx = packed and 0x7FFF_FFFF
                    acc += if (packed < 0) -unitVec[idx] else unitVec[idx]
                }
                if (acc >= 0f) {
                    bits = bits or (1L shl b)
                }
            }
            return bits
        }

        fun hammingDistance(a: Long, b: Long): Int = java.lang.Long.bitCount(a xor b)
    }
}
