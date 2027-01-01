package com.amresalehin.emre.people.data.suggestions

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.amresalehin.emre.people.data.FaceClusterCache
import com.amresalehin.emre.people.data.FacePeopleQueryDao
import com.amresalehin.emre.people.data.FaceRecognitionSettings
import com.amresalehin.emre.people.data.FaceStoreEvents
import com.amresalehin.emre.people.data.MergeSuggestion
import com.amresalehin.emre.people.data.MergeSuggestionsCacheEntry
import com.amresalehin.emre.people.data.PersonSummary
import com.amresalehin.emre.people.engine.InlineFaceAssigner
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max

/**
 * Computes and caches cross-person Merge Suggestions using pairwise L2-normalized centroid
 * and multi-prototype similarity while honoring persisted results and dismissed pairs, with
 * zero artificial result caps.
 */
internal class FaceMergeSuggestionsFinder(
    private val appContext: Context,
    private val readableDb: () -> SQLiteDatabase,
    private val cache: FaceClusterCache,
    private val queryDao: FacePeopleQueryDao,
    private val centroidCalculator: FaceCentroidCalculator,
    private val persistence: FaceSuggestionsPersistence,
    private val defaultMergeMaxDistance: (String) -> Double
) {
    private val computeLocks = ConcurrentHashMap<String, Any>()

    fun getCachedMergeSuggestions(engineId: String): List<MergeSuggestion>? {
        val entry = cache.mergeSuggestionsCacheByEngine[engineId] ?: return null
        val v = FaceStoreEvents.currentFaceMembershipVersion()
        val minFaces = FaceRecognitionSettings.minGroupFaces(appContext, engineId)
        val maxDistBits = defaultMergeMaxDistance(engineId).toBits()
        return if (
            entry.isComplete &&
            entry.version == v &&
            entry.minFaces == minFaces &&
            entry.maxDistanceBits == maxDistBits
        ) {
            entry.items
        } else {
            null
        }
    }

    fun findMergeSuggestions(
        engineId: String,
        maxDistance: Double,
        limit: Int
    ): List<MergeSuggestion> {
        val v = FaceStoreEvents.currentFaceMembershipVersion()
        val minFaces = FaceRecognitionSettings.minGroupFaces(appContext, engineId)
        val maxDistBits = maxDistance.toBits()
        val isDefaultDistance = maxDistBits == defaultMergeMaxDistance(engineId).toBits()
        if (isDefaultDistance) {
            val cached = cache.mergeSuggestionsCacheByEngine[engineId]
            if (cached != null &&
                cached.isComplete &&
                cached.version == v &&
                cached.minFaces == minFaces &&
                cached.maxDistanceBits == maxDistBits
            ) {
                return if (limit in 1 until cached.items.size) cached.items.take(limit) else cached.items
            }
        }
        val engineLock = computeLocks.computeIfAbsent(engineId) { Any() }
        return synchronized(engineLock) {
            val vLocked = FaceStoreEvents.currentFaceMembershipVersion()
            if (isDefaultDistance) {
                val cachedAfterLock = cache.mergeSuggestionsCacheByEngine[engineId]
                if (cachedAfterLock != null &&
                    cachedAfterLock.isComplete &&
                    cachedAfterLock.version == vLocked &&
                    cachedAfterLock.minFaces == minFaces &&
                    cachedAfterLock.maxDistanceBits == maxDistBits
                ) {
                    return@synchronized if (limit in 1 until cachedAfterLock.items.size) {
                        cachedAfterLock.items.take(limit)
                    } else {
                        cachedAfterLock.items
                    }
                }
            }
            computeMergeSuggestionsLocked(engineId, vLocked, minFaces, maxDistance, maxDistBits, limit, isDefaultDistance)
        }
    }

    private fun computeMergeSuggestionsLocked(
        engineId: String,
        v: Long,
        minFaces: Int,
        maxDistance: Double,
        maxDistBits: Long,
        limit: Int,
        isDefaultDistance: Boolean
    ): List<MergeSuggestion> {
        val visible = queryDao.loadVisiblePeopleCached(engineId).filter { it.entityType != "pet" }
        if (visible.size < 2) {
            if (isDefaultDistance && FaceStoreEvents.currentFaceMembershipVersion() == v) {
                persistence.persistMergeSuggestions(engineId, minFaces, maxDistBits, emptyList())
                cache.mergeSuggestionsCacheByEngine[engineId] = MergeSuggestionsCacheEntry(
                    version = v,
                    minFaces = minFaces,
                    maxDistanceBits = maxDistBits,
                    items = emptyList(),
                    isComplete = true
                )
            }
            return emptyList()
        }
        val byId = visible.associateBy { it.id }

        if (isDefaultDistance) {
            val persisted = persistence.readPersistedMergeSuggestions(engineId, minFaces, maxDistBits, byId)
            if (persisted != null) {
                if (FaceStoreEvents.currentFaceMembershipVersion() == v) {
                    cache.mergeSuggestionsCacheByEngine[engineId] = MergeSuggestionsCacheEntry(
                        version = v,
                        minFaces = minFaces,
                        maxDistanceBits = maxDistBits,
                        items = persisted,
                        isComplete = true
                    )
                }
                return if (limit in 1 until persisted.size) persisted.take(limit) else persisted
            }
        }

        val dismissed = HashSet<String>()
        readableDb().rawQuery(
            "SELECT person_a, person_b FROM dismissed_merge_pairs WHERE engine_id = ?",
            arrayOf(engineId)
        ).use { c ->
            while (c.moveToNext()) {
                dismissed.add("${c.getString(0)}\u0000${c.getString(1)}")
            }
        }

        val personProtos = centroidCalculator.computePersonPrototypes(engineId, byId.keys)
        val n = personProtos.size
        if (n < 2) {
            if (isDefaultDistance && FaceStoreEvents.currentFaceMembershipVersion() == v) {
                persistence.persistMergeSuggestions(engineId, minFaces, maxDistBits, emptyList())
                cache.mergeSuggestionsCacheByEngine[engineId] = MergeSuggestionsCacheEntry(
                    version = v,
                    minFaces = minFaces,
                    maxDistanceBits = maxDistBits,
                    items = emptyList(),
                    isComplete = true
                )
            }
            return emptyList()
        }

        val idArr = ArrayList<String>(n)
        val centroidArr = ArrayList<FloatArray>(n)
        val protosArr = ArrayList<List<FloatArray>>(n)
        val personArr = ArrayList<PersonSummary>(n)
        for ((pid, proto) in personProtos) {
            val summary = byId[pid] ?: continue
            idArr.add(pid)
            centroidArr.add(proto.centroid)
            protosArr.add(proto.prototypes)
            personArr.add(summary)
        }

        val count = idArr.size
        val minDot = (1.0 - maxDistance).toFloat()
        // Only inspect secondary prototypes when global centroids are at least plausibly close
        val protoGateDot = (minDot - PROTO_CENTROID_GATE_SLACK).coerceAtLeast(0.15f)
        val hasDismissed = dismissed.isNotEmpty()

        // Precompute packed Int8 centroids + 64-bit SimHash signatures for fast uncapped O(P^2) pruning
        val baseDim = centroidArr.firstOrNull { it.isNotEmpty() }?.size ?: 0
        val useFastPrefilter = baseDim > 0 && count > InlineFaceAssigner.SIMHASH_MIN_SLOTS
        val simHashes = if (useFastPrefilter) LongArray(count) else LongArray(0)
        val quantBytes = if (useFastPrefilter) ByteArray(count * baseDim) else ByteArray(0)
        val quantScales = if (useFastPrefilter) FloatArray(count) else FloatArray(0)
        if (useFastPrefilter) {
            val basis = InlineFaceAssigner.buildSimHashBasis(baseDim)
            for (i in 0 until count) {
                val cVec = centroidArr[i]
                if (cVec.size == baseDim) {
                    simHashes[i] = InlineFaceAssigner.computeSimHash64(cVec, basis)
                    quantScales[i] = InlineFaceAssigner.quantizeUnitVector(cVec, quantBytes, i * baseDim)
                }
            }
        }
        val int8GateDot = (protoGateDot - 0.02f).toDouble()

        val suggestions = ArrayList<MergeSuggestion>()
        for (i in 0 until count) {
            val idA = idArr[i]
            val centA = centroidArr[i]
            val dim = centA.size
            val pA = personArr[i]
            val protosA = protosArr[i]
            val hashA = if (useFastPrefilter && dim == baseDim) simHashes[i] else 0L
            val scaleA = if (useFastPrefilter && dim == baseDim) quantScales[i] else 0f
            val offA = i * baseDim
            for (j in i + 1 until count) {
                val centB = centroidArr[j]
                if (centB.size != dim) continue
                if (useFastPrefilter && dim == baseDim && scaleA > 0f && quantScales[j] > 0f) {
                    if (InlineFaceAssigner.hammingDistance(hashA, simHashes[j]) > InlineFaceAssigner.SIMHASH_MAX_HAMMING) {
                        continue
                    }
                    val approxDot = InlineFaceAssigner.quantizedDot(
                        quantBytes, offA, scaleA,
                        quantBytes, j * baseDim, quantScales[j],
                        baseDim
                    )
                    if (approxDot < int8GateDot) continue
                }
                val centroidDot = FaceCentroidCalculator.fastDot(centA, centB)
                var effectiveDot = centroidDot
                if (centroidDot < minDot && centroidDot >= protoGateDot) {
                    val protosB = protosArr[j]
                    if (protosA.size > 1 || protosB.size > 1) {
                        var bestProtoDot = centroidDot
                        for (pa in protosA) {
                            for (pb in protosB) {
                                val d = FaceCentroidCalculator.fastDot(pa, pb)
                                if (d > bestProtoDot) bestProtoDot = d
                            }
                        }
                        // Slight margin on prototype-only matches avoids false merges while catching pose/age splits
                        effectiveDot = max(centroidDot, bestProtoDot - PROTO_MATCH_MARGIN)
                    }
                }
                if (effectiveDot >= minDot) {
                    val idB = idArr[j]
                    if (hasDismissed) {
                        val key = if (idA <= idB) "$idA\u0000$idB" else "$idB\u0000$idA"
                        if (key in dismissed) continue
                    }
                    val pB = personArr[j]
                    val dist = (1f - effectiveDot).coerceAtLeast(0f)
                    val (source, target) = when {
                        pA.isNamed && !pB.isNamed -> pB to pA
                        !pA.isNamed && pB.isNamed -> pA to pB
                        pA.faceCount >= pB.faceCount -> pB to pA
                        else -> pA to pB
                    }
                    suggestions.add(MergeSuggestion(source = source, target = target, distance = dist))
                }
            }
        }
        val seenKeys = HashSet<String>(suggestions.size * 2)
        val sortedAll = suggestions
            .sortedBy { it.distance }
            .filter { seenKeys.add("${it.target.id}\u0000${it.source.id}") }
        // Always persist and cache the COMPLETE uncapped list (sortedAll), never a limited slice
        if (isDefaultDistance && FaceStoreEvents.currentFaceMembershipVersion() == v) {
            persistence.persistMergeSuggestions(engineId, minFaces, maxDistBits, sortedAll)
            cache.mergeSuggestionsCacheByEngine[engineId] = MergeSuggestionsCacheEntry(
                version = v,
                minFaces = minFaces,
                maxDistanceBits = maxDistBits,
                items = sortedAll,
                isComplete = true
            )
        }
        return if (limit in 1 until sortedAll.size) sortedAll.take(limit) else sortedAll
    }

    companion object {
        private const val PROTO_CENTROID_GATE_SLACK = 0.16f
        private const val PROTO_MATCH_MARGIN = 0.03f
    }
}
