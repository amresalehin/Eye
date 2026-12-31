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
import java.util.concurrent.ConcurrentHashMap

/**
 * Computes and caches cross-person Merge Suggestions using pairwise L2-normalized centroid
 * similarity while honoring persisted results and dismissed pairs.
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
        val v = FaceStoreEvents.currentVersion()
        val minFaces = FaceRecognitionSettings.minGroupFaces(appContext, engineId)
        val maxDistBits = defaultMergeMaxDistance(engineId).toBits()
        return if (entry.version == v && entry.minFaces == minFaces && entry.maxDistanceBits == maxDistBits) {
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
        val v = FaceStoreEvents.currentVersion()
        val minFaces = FaceRecognitionSettings.minGroupFaces(appContext, engineId)
        val maxDistBits = maxDistance.toBits()
        val isDefaultQuery = limit == Int.MAX_VALUE && maxDistBits == defaultMergeMaxDistance(engineId).toBits()
        if (isDefaultQuery) {
            val cached = cache.mergeSuggestionsCacheByEngine[engineId]
            if (cached != null &&
                cached.version == v &&
                cached.minFaces == minFaces &&
                cached.maxDistanceBits == maxDistBits
            ) {
                return cached.items
            }
        }
        val engineLock = computeLocks.computeIfAbsent(engineId) { Any() }
        return synchronized(engineLock) {
            val vLocked = FaceStoreEvents.currentVersion()
            if (isDefaultQuery) {
                val cachedAfterLock = cache.mergeSuggestionsCacheByEngine[engineId]
                if (cachedAfterLock != null &&
                    cachedAfterLock.version == vLocked &&
                    cachedAfterLock.minFaces == minFaces &&
                    cachedAfterLock.maxDistanceBits == maxDistBits
                ) {
                    return@synchronized cachedAfterLock.items
                }
            }
            computeMergeSuggestionsLocked(engineId, vLocked, minFaces, maxDistance, maxDistBits, limit, isDefaultQuery)
        }
    }

    private fun computeMergeSuggestionsLocked(
        engineId: String,
        v: Long,
        minFaces: Int,
        maxDistance: Double,
        maxDistBits: Long,
        limit: Int,
        isDefaultQuery: Boolean
    ): List<MergeSuggestion> {
        val visible = queryDao.loadVisiblePeopleCached(engineId).filter { it.entityType != "pet" }
        if (visible.size < 2) {
            if (isDefaultQuery && FaceStoreEvents.currentVersion() == v) {
                persistence.persistMergeSuggestions(engineId, minFaces, maxDistBits, emptyList())
                cache.mergeSuggestionsCacheByEngine[engineId] = MergeSuggestionsCacheEntry(v, minFaces, maxDistBits, emptyList())
            }
            return emptyList()
        }
        val byId = visible.associateBy { it.id }

        if (isDefaultQuery) {
            val persisted = persistence.readPersistedMergeSuggestions(engineId, minFaces, maxDistBits, byId)
            if (persisted != null) {
                if (FaceStoreEvents.currentVersion() == v) {
                    cache.mergeSuggestionsCacheByEngine[engineId] = MergeSuggestionsCacheEntry(v, minFaces, maxDistBits, persisted)
                }
                return persisted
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

        val personCentroids = centroidCalculator.computePersonCentroids(engineId, byId.keys)
        val n = personCentroids.size
        if (n < 2) {
            if (isDefaultQuery && FaceStoreEvents.currentVersion() == v) {
                persistence.persistMergeSuggestions(engineId, minFaces, maxDistBits, emptyList())
                cache.mergeSuggestionsCacheByEngine[engineId] = MergeSuggestionsCacheEntry(v, minFaces, maxDistBits, emptyList())
            }
            return emptyList()
        }

        val idArr = ArrayList<String>(n)
        val embArr = ArrayList<FloatArray>(n)
        val personArr = ArrayList<PersonSummary>(n)
        for ((pid, vec) in personCentroids) {
            val summary = byId[pid] ?: continue
            idArr.add(pid)
            embArr.add(vec)
            personArr.add(summary)
        }

        val count = idArr.size
        val minDot = (1.0 - maxDistance).toFloat()
        val hasDismissed = dismissed.isNotEmpty()
        val cap = if (limit in 1 until Int.MAX_VALUE) limit else FaceSuggestionsPersistence.MAX_PERSISTED_MERGE_SUGGESTIONS
        val suggestions = ArrayList<MergeSuggestion>()
        for (i in 0 until count) {
            val idA = idArr[i]
            val embA = embArr[i]
            val dim = embA.size
            val pA = personArr[i]
            for (j in i + 1 until count) {
                val embB = embArr[j]
                if (embB.size != dim) continue
                var dot = 0f
                var k = 0
                val limit4 = dim - 3
                while (k < limit4) {
                    dot += embA[k] * embB[k] +
                        embA[k + 1] * embB[k + 1] +
                        embA[k + 2] * embB[k + 2] +
                        embA[k + 3] * embB[k + 3]
                    k += 4
                }
                while (k < dim) {
                    dot += embA[k] * embB[k]
                    k++
                }
                if (dot >= minDot) {
                    val idB = idArr[j]
                    if (hasDismissed) {
                        val key = if (idA <= idB) "$idA\u0000$idB" else "$idB\u0000$idA"
                        if (key in dismissed) continue
                    }
                    val pB = personArr[j]
                    val dist = (1f - dot).coerceAtLeast(0f)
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
        val sorted = suggestions
            .sortedBy { it.distance }
            .filter { seenKeys.add("${it.target.id}\u0000${it.source.id}") }
            .take(cap)

        if (isDefaultQuery && FaceStoreEvents.currentVersion() == v) {
            persistence.persistMergeSuggestions(engineId, minFaces, maxDistBits, sorted)
            cache.mergeSuggestionsCacheByEngine[engineId] = MergeSuggestionsCacheEntry(v, minFaces, maxDistBits, sorted)
        }
        return sorted
    }
}
