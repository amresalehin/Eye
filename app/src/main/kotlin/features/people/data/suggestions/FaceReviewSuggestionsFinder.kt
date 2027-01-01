package com.amresalehin.emre.people.data.suggestions

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import com.amresalehin.emre.people.data.FaceClusterCache
import com.amresalehin.emre.people.data.FaceClusterStore
import com.amresalehin.emre.people.data.FacePeopleQueryDao
import com.amresalehin.emre.people.data.FaceStoreEvents
import com.amresalehin.emre.people.data.PersonReviewSuggestion
import com.amresalehin.emre.people.data.ReviewSuggestionsCacheEntry
import com.amresalehin.emre.people.data.StoredFace
import com.amresalehin.emre.people.engine.InlineFaceAssigner
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max

/**
 * Computes and single-pass batch-precomputes per-person Review Suggestions using cluster-summary
 * pruning, multi-prototype matching, and uncapped keyset-streamed unsummarized scans.
 */
internal class FaceReviewSuggestionsFinder(
    private val readableDb: () -> SQLiteDatabase,
    private val cache: FaceClusterCache,
    private val queryDao: FacePeopleQueryDao,
    private val centroidCalculator: FaceCentroidCalculator,
    private val persistence: FaceSuggestionsPersistence,
    private val defaultReviewMaxDistance: (String) -> Double
) {
    private val computeLocks = ConcurrentHashMap<String, Any>()

    fun getCachedReviewSuggestionsForPerson(
        personId: String,
        engineId: String
    ): List<PersonReviewSuggestion>? {
        val entry = cache.reviewSuggestionsCacheByPerson["$engineId|$personId"] ?: return null
        val v = FaceStoreEvents.currentFaceMembershipVersion()
        val maxDistBits = defaultReviewMaxDistance(engineId).toBits()
        return if (entry.version == v && entry.engineId == engineId && entry.maxDistanceBits == maxDistBits) {
            entry.items
        } else {
            null
        }
    }

    /**
     * Single-pass batch precomputation for ALL uncomputed visible human people in [engineId].
     * Scans `cluster_summary`, candidate faces, and unsummarized faces ONCE instead of repeating
     * O(P * F) SQL queries and BLOB decodes per person. Serialized per engine so warm-up and
     * foreground review queries never overlap redundantly.
     */
    fun precomputeReviewSuggestionsForEngine(
        engineId: String,
        maxPeople: Int = Int.MAX_VALUE
    ) {
        val engineLock = computeLocks.computeIfAbsent(engineId) { Any() }
        synchronized(engineLock) {
            precomputeReviewSuggestionsForEngineLocked(engineId, maxPeople)
        }
    }

    private fun precomputeReviewSuggestionsForEngineLocked(
        engineId: String,
        maxPeople: Int
    ) {
        val allVisible = queryDao.loadVisiblePeopleCached(engineId)
            .filter { it.entityType != "pet" }
        val visible = if (maxPeople in 1 until Int.MAX_VALUE) allVisible.take(maxPeople) else allVisible
        if (visible.isEmpty()) return

        val startVersion = FaceStoreEvents.currentFaceMembershipVersion()
        val maxDistance = defaultReviewMaxDistance(engineId)
        val maxDistBits = maxDistance.toBits()
        val db = readableDb()

        val alreadyReady = HashSet<String>()
        db.rawQuery(
            "SELECT person_id FROM precomputed_review_meta WHERE engine_id = ? AND max_distance_bits = ?",
            arrayOf(engineId, maxDistBits.toString())
        ).use { c ->
            while (c.moveToNext()) {
                c.getString(0)?.let { alreadyReady.add(it) }
            }
        }
        val toCompute = visible.filter { it.id !in alreadyReady }
        if (toCompute.isEmpty()) return

        val targetIds = toCompute.mapTo(HashSet(toCompute.size * 2)) { it.id }
        val protosByPerson = centroidCalculator.computePersonPrototypes(engineId, targetIds)

        val emptyToPersist = LinkedHashMap<String, List<PersonReviewSuggestion>>()
        val activeIds = ArrayList<String>(toCompute.size)
        val activeProtos = ArrayList<PersonPrototypes>(toCompute.size)
        for (p in toCompute) {
            val proto = protosByPerson[p.id]
            if (proto == null || proto.centroid.isEmpty()) {
                emptyToPersist[p.id] = emptyList()
            } else {
                activeIds.add(p.id)
                activeProtos.add(proto)
            }
        }
        if (emptyToPersist.isNotEmpty()) {
            persistence.persistReviewSuggestionsBatch(engineId, maxDistBits, emptyToPersist)
        }
        if (activeIds.isEmpty()) return

        val personIdxById = HashMap<String, Int>(activeIds.size * 2)
        for (i in activeIds.indices) {
            personIdxById[activeIds[i]] = i
        }
        val pCount = activeIds.size

        // 1. Load per-person own clusters & cluster->person map once
        val ownClustersByIdx = Array(pCount) { HashSet<String>() }
        val clusterToTargetIdx = HashMap<String, Int>()
        db.rawQuery(
            "SELECT cluster_id, person_id FROM cluster_person WHERE engine_id = ?",
            arrayOf(engineId)
        ).use { c ->
            while (c.moveToNext()) {
                val cid = c.getString(0) ?: continue
                val pid = c.getString(1) ?: continue
                val idx = personIdxById[pid] ?: continue
                ownClustersByIdx[idx].add(cid)
                clusterToTargetIdx[cid] = idx
            }
        }

        // 2. Load still-photo mutual-exclusion URIs for target people once
        val ownStillMediaByIdx = Array(pCount) { HashSet<String>() }
        db.rawQuery(
            """
            SELECT DISTINCT cp.person_id, f.media_uri
            FROM faces f
            JOIN face_clusters fc ON f.face_id = fc.face_id AND fc.engine_id = f.engine_id
            JOIN cluster_person cp ON fc.cluster_id = cp.cluster_id AND cp.engine_id = f.engine_id
            WHERE f.engine_id = ?
            """.trimIndent(),
            arrayOf(engineId)
        ).use { c ->
            while (c.moveToNext()) {
                val pid = c.getString(0) ?: continue
                val idx = personIdxById[pid] ?: continue
                val uri = c.getString(1) ?: continue
                if (!queryDao.looksLikeVideoUriString(uri)) {
                    ownStillMediaByIdx[idx].add(uri)
                }
            }
        }

        // 3. Load dismissed review faces + not_person_feedback + dismissed merge pairs once
        val dismissedFaceIdsByIdx = Array(pCount) { HashSet<String>() }
        db.rawQuery(
            "SELECT person_id, face_id FROM dismissed_person_review_faces WHERE engine_id = ?",
            arrayOf(engineId)
        ).use { c ->
            while (c.moveToNext()) {
                val idx = personIdxById[c.getString(0) ?: continue] ?: continue
                c.getString(1)?.let { dismissedFaceIdsByIdx[idx].add(it) }
            }
        }
        db.rawQuery(
            "SELECT cluster_id, face_id FROM not_person_feedback",
            null
        ).use { c ->
            while (c.moveToNext()) {
                val idx = clusterToTargetIdx[c.getString(0) ?: continue] ?: continue
                c.getString(1)?.let { dismissedFaceIdsByIdx[idx].add(it) }
            }
        }

        val dismissedOtherByIdx = Array(pCount) { HashSet<String>() }
        db.rawQuery(
            "SELECT person_a, person_b FROM dismissed_merge_pairs WHERE engine_id = ?",
            arrayOf(engineId)
        ).use { c ->
            while (c.moveToNext()) {
                val a = c.getString(0) ?: continue
                val b = c.getString(1) ?: continue
                personIdxById[a]?.let { dismissedOtherByIdx[it].add(b) }
                personIdxById[b]?.let { dismissedOtherByIdx[it].add(a) }
            }
        }

        // 4. Load face counts by person once
        val faceCountsByPerson = loadFaceCountsByPerson(db, engineId)

        // 5. Scan cluster_summary ONCE and build inverted map: candidateClusterId -> matching target person indices
        val minDot = (1.0 - maxDistance).toFloat()
        val pruneMinDot = (1.0 - (maxDistance + CLUSTER_PRUNE_MARGIN).coerceAtMost(0.95)).toFloat()
        val baseDim = activeProtos.firstOrNull { it.centroid.isNotEmpty() }?.centroid?.size ?: 0
        val useSimHash = baseDim > 0 && pCount > InlineFaceAssigner.SIMHASH_MIN_SLOTS
        val simHashBasis = if (useSimHash) InlineFaceAssigner.buildSimHashBasis(baseDim) else IntArray(0)
        val personProtoHashes = if (useSimHash) {
            Array(pCount) { i ->
                val p = activeProtos[i]
                if (p.centroid.size == baseDim) {
                    LongArray(p.prototypes.size) { k -> InlineFaceAssigner.computeSimHash64(p.prototypes[k], simHashBasis) }
                } else {
                    LongArray(0)
                }
            }
        } else {
            emptyArray()
        }

        val candidateClusterToTargets = LinkedHashMap<String, IntArray>()
        db.rawQuery(
            """
            SELECT cs.cluster_id, cs.avg, cp.person_id, COALESCE(p.entity_type, 'human')
            FROM cluster_summary cs
            LEFT JOIN cluster_person cp ON cs.cluster_id = cp.cluster_id AND cp.engine_id = cs.engine_id
            LEFT JOIN people p ON cp.person_id = p.person_id AND p.engine_id = cs.engine_id
            WHERE cs.engine_id = ?
            """.trimIndent(),
            arrayOf(engineId)
        ).use { c ->
            val matchedBuf = IntArray(pCount)
            while (c.moveToNext()) {
                if (c.getString(3) == "pet") continue
                val cid = c.getString(0) ?: continue
                val clusterOwnerPid = if (c.isNull(2)) null else c.getString(2)
                val rawAvg = runCatching { FaceClusterStore.decodeFloatArray(c.getBlob(1)) }.getOrNull() ?: continue
                if (rawAvg.isEmpty()) continue
                val normAvg = FaceClusterStore.normalize(rawAvg)
                val dim = normAvg.size
                val avgHash = if (useSimHash && dim == baseDim) InlineFaceAssigner.computeSimHash64(normAvg, simHashBasis) else 0L

                var matchCount = 0
                for (i in 0 until pCount) {
                    if (cid in ownClustersByIdx[i]) continue
                    if (clusterOwnerPid != null && (clusterOwnerPid == activeIds[i] || clusterOwnerPid in dismissedOtherByIdx[i])) continue
                    val proto = activeProtos[i]
                    if (proto.centroid.size != dim) continue
                    if (useSimHash && dim == baseDim) {
                        val hashes = personProtoHashes[i]
                        if (hashes.isNotEmpty()) {
                            var anyHashClose = false
                            for (h in hashes) {
                                if (InlineFaceAssigner.hammingDistance(avgHash, h) <= InlineFaceAssigner.SIMHASH_MAX_HAMMING) {
                                    anyHashClose = true
                                    break
                                }
                            }
                            if (!anyHashClose) continue
                        }
                    }
                    val bestDot = bestPrototypeDot(proto, normAvg)
                    if (bestDot >= pruneMinDot) {
                        matchedBuf[matchCount++] = i
                    }
                }
                if (matchCount > 0) {
                    candidateClusterToTargets[cid] = matchedBuf.copyOf(matchCount)
                }
            }
        }

        val bestByMediaPerIdx = Array(pCount) { LinkedHashMap<String, PersonReviewSuggestion>() }
        val allPersonIndices = IntArray(pCount) { it }

        fun evaluateFaceRowForTargets(c: Cursor, targetIndices: IntArray) {
            val faceId = c.getString(0) ?: return
            val sourcePid = if (c.isNull(13)) null else c.getString(13)
            val mediaUri = c.getString(1) ?: return
            val rawEmb = runCatching { FaceClusterStore.decodeFloatArray(c.getBlob(7)) }.getOrNull() ?: return
            if (rawEmb.isEmpty()) return
            val normEmb = FaceClusterStore.normalize(rawEmb)
            val dim = normEmb.size

            var sharedFace: StoredFace? = null
            var sourceName: String? = null
            var sourceFaceCount = 1

            for (idx in targetIndices) {
                val targetPid = activeIds[idx]
                if (sourcePid == targetPid) continue
                if (sourcePid != null && sourcePid in dismissedOtherByIdx[idx]) continue
                if (faceId in dismissedFaceIdsByIdx[idx]) continue
                if (mediaUri in ownStillMediaByIdx[idx]) continue

                val proto = activeProtos[idx]
                if (proto.centroid.size != dim) continue
                val dot = bestPrototypeDot(proto, normEmb)
                if (dot < minDot) continue

                val dist = (1f - dot).coerceAtLeast(0f)
                val bestMap = bestByMediaPerIdx[idx]
                val existing = bestMap[mediaUri]
                if (existing != null && existing.distance <= dist) continue

                if (sharedFace == null) {
                    sharedFace = StoredFace(
                        mediaUri = mediaUri,
                        faceIndex = c.getInt(2),
                        clusterId = c.getString(12).orEmpty(),
                        embedding = FaceSuggestionsPersistence.EMPTY_EMBEDDING,
                        personId = sourcePid,
                        boxLeft = c.getFloat(3),
                        boxTop = c.getFloat(4),
                        boxRight = c.getFloat(5),
                        boxBottom = c.getFloat(6),
                        confidence = c.getFloat(8),
                        blurValue = c.getFloat(9),
                        isSideways = c.getInt(10) != 0,
                        engineId = engineId,
                        modelVersion = c.getString(11).orEmpty()
                    )
                    sourceName = c.getString(14).orEmpty()
                    sourceFaceCount = if (sourcePid != null) (faceCountsByPerson[sourcePid] ?: 1) else 1
                }

                bestMap[mediaUri] = PersonReviewSuggestion(
                    personId = targetPid,
                    face = sharedFace,
                    sourcePersonId = sourcePid,
                    sourcePersonName = sourceName.orEmpty(),
                    sourcePersonFaceCount = sourceFaceCount,
                    distance = dist
                )
            }
        }

        // 6. Stream candidate clusters ONCE in chunks
        if (candidateClusterToTargets.isNotEmpty()) {
            val clusterIds = candidateClusterToTargets.keys.toList()
            for (chunk in clusterIds.chunked(FaceCentroidCalculator.SQL_CHUNK_SIZE)) {
                val placeholders = chunk.joinToString(",") { "?" }
                val sql = """
                    $BASE_FACE_SELECT
                    WHERE f.engine_id = ?
                      AND fc.cluster_id IN ($placeholders)
                      AND COALESCE(p.entity_type, 'human') != 'pet'
                """.trimIndent()
                val args = Array(chunk.size + 1) { idx ->
                    if (idx == 0) engineId else chunk[idx - 1]
                }
                db.rawQuery(sql, args).use { c ->
                    while (c.moveToNext()) {
                        val cid = c.getString(12).orEmpty()
                        val targets = candidateClusterToTargets[cid] ?: continue
                        evaluateFaceRowForTargets(c, targets)
                    }
                }
            }
        }

        // 7. Stream ALL unsummarized faces ONCE via keyset pagination (zero cap, no OFFSET O(N^2))
        var lastRowId = 0L
        while (true) {
            var rowsRead = 0
            db.rawQuery(
                """
                $BASE_FACE_SELECT_WITH_ROWID
                LEFT JOIN cluster_summary cs ON fc.cluster_id = cs.cluster_id AND cs.engine_id = f.engine_id
                WHERE f.engine_id = ?
                  AND cs.cluster_id IS NULL
                  AND COALESCE(p.entity_type, 'human') != 'pet'
                  AND f.rowid > ?
                ORDER BY f.rowid ASC
                LIMIT $UNSUMMARIZED_PAGE_SIZE
                """.trimIndent(),
                arrayOf(engineId, lastRowId.toString())
            ).use { c ->
                while (c.moveToNext()) {
                    rowsRead++
                    lastRowId = c.getLong(16)
                    evaluateFaceRowForTargets(c, allPersonIndices)
                }
            }
            if (rowsRead < UNSUMMARIZED_PAGE_SIZE) break
        }

        // 8. Sort and batch-persist all computed people's suggestions to SQLite (keeping RAM clean)
        val resultsToPersist = LinkedHashMap<String, List<PersonReviewSuggestion>>(pCount)
        for (i in 0 until pCount) {
            val pid = activeIds[i]
            val bestMap = bestByMediaPerIdx[i]
            val seenFaceKeys = HashSet<String>(bestMap.size * 2)
            val sorted = bestMap.values
                .sortedBy { it.distance }
                .filter { seenFaceKeys.add("${it.face.mediaUri}#${it.face.faceIndex}") }
            resultsToPersist[pid] = sorted
        }
        persistence.persistReviewSuggestionsBatch(engineId, maxDistBits, resultsToPersist)
        if (FaceStoreEvents.currentFaceMembershipVersion() == startVersion) {
            // Warm the heap-aware LRU in reverse prominence order so the most prominent people
            // stay hottest in RAM without exceeding the LRU memory budget.
            for (i in activeIds.indices.reversed()) {
                val pid = activeIds[i]
                val sorted = resultsToPersist[pid] ?: continue
                cache.reviewSuggestionsCacheByPerson["$engineId|$pid"] =
                    ReviewSuggestionsCacheEntry(startVersion, engineId, maxDistBits, sorted)
            }
        }
    }

    fun findReviewSuggestionsForPerson(
        personId: String,
        engineId: String,
        maxDistance: Double,
        limit: Int
    ): List<PersonReviewSuggestion> {
        val v = FaceStoreEvents.currentFaceMembershipVersion()
        val maxDistBits = maxDistance.toBits()
        val cacheKey = "$engineId|$personId"
        val isDefaultDistance = maxDistBits == defaultReviewMaxDistance(engineId).toBits()
        if (isDefaultDistance) {
            val cached = cache.reviewSuggestionsCacheByPerson[cacheKey]
            if (cached != null &&
                cached.version == v &&
                cached.engineId == engineId &&
                cached.maxDistanceBits == maxDistBits
            ) {
                return if (limit in 1 until cached.items.size) cached.items.take(limit) else cached.items
            }
            val persisted = persistence.readPersistedReviewSuggestions(engineId, personId, maxDistBits)
            if (persisted != null) {
                if (FaceStoreEvents.currentFaceMembershipVersion() == v) {
                    cache.reviewSuggestionsCacheByPerson[cacheKey] = ReviewSuggestionsCacheEntry(v, engineId, maxDistBits, persisted)
                }
                return if (limit in 1 until persisted.size) persisted.take(limit) else persisted
            }
        }

        val engineLock = computeLocks.computeIfAbsent(engineId) { Any() }
        return synchronized(engineLock) {
            val vLocked = FaceStoreEvents.currentFaceMembershipVersion()
            if (isDefaultDistance) {
                val cachedAfterLock = cache.reviewSuggestionsCacheByPerson[cacheKey]
                if (cachedAfterLock != null &&
                    cachedAfterLock.version == vLocked &&
                    cachedAfterLock.engineId == engineId &&
                    cachedAfterLock.maxDistanceBits == maxDistBits
                ) {
                    return@synchronized if (limit in 1 until cachedAfterLock.items.size) {
                        cachedAfterLock.items.take(limit)
                    } else {
                        cachedAfterLock.items
                    }
                }
                val persistedAfterLock = persistence.readPersistedReviewSuggestions(engineId, personId, maxDistBits)
                if (persistedAfterLock != null) {
                    if (FaceStoreEvents.currentFaceMembershipVersion() == vLocked) {
                        cache.reviewSuggestionsCacheByPerson[cacheKey] =
                            ReviewSuggestionsCacheEntry(vLocked, engineId, maxDistBits, persistedAfterLock)
                    }
                    return@synchronized if (limit in 1 until persistedAfterLock.size) {
                        persistedAfterLock.take(limit)
                    } else {
                        persistedAfterLock
                    }
                }
            }
            computeReviewSuggestionsForPersonLocked(
                personId = personId,
                engineId = engineId,
                v = vLocked,
                maxDistance = maxDistance,
                maxDistBits = maxDistBits,
                limit = limit,
                cacheKey = cacheKey,
                isDefaultDistance = isDefaultDistance
            )
        }
    }

    private fun computeReviewSuggestionsForPersonLocked(
        personId: String,
        engineId: String,
        v: Long,
        maxDistance: Double,
        maxDistBits: Long,
        limit: Int,
        cacheKey: String,
        isDefaultDistance: Boolean
    ): List<PersonReviewSuggestion> {
        val personProto = centroidCalculator.computePersonPrototypes(engineId, setOf(personId))[personId]
        if (personProto == null || personProto.centroid.isEmpty()) {
            if (isDefaultDistance && FaceStoreEvents.currentFaceMembershipVersion() == v) {
                persistence.persistReviewSuggestions(engineId, personId, maxDistBits, emptyList())
                cache.reviewSuggestionsCacheByPerson[cacheKey] = ReviewSuggestionsCacheEntry(v, engineId, maxDistBits, emptyList())
            }
            return emptyList()
        }

        val db = readableDb()
        val ownClusters = HashSet<String>()
        db.rawQuery(
            "SELECT cluster_id FROM cluster_person WHERE person_id = ? AND engine_id = ?",
            arrayOf(personId, engineId)
        ).use { c ->
            while (c.moveToNext()) ownClusters.add(c.getString(0))
        }

        val ownStillMediaUris = HashSet<String>()
        db.rawQuery(
            """
            SELECT DISTINCT f.media_uri
            FROM faces f
            JOIN face_clusters fc ON f.face_id = fc.face_id
            JOIN cluster_person cp ON fc.cluster_id = cp.cluster_id
            WHERE cp.person_id = ? AND cp.engine_id = ? AND f.engine_id = ?
            """.trimIndent(),
            arrayOf(personId, engineId, engineId)
        ).use { c ->
            while (c.moveToNext()) {
                val uri = c.getString(0) ?: continue
                if (!queryDao.looksLikeVideoUriString(uri)) ownStillMediaUris.add(uri)
            }
        }

        val dismissedFaceIds = HashSet<String>()
        db.rawQuery(
            "SELECT face_id FROM dismissed_person_review_faces WHERE person_id = ? AND engine_id = ?",
            arrayOf(personId, engineId)
        ).use { c ->
            while (c.moveToNext()) dismissedFaceIds.add(c.getString(0))
        }

        if (ownClusters.isNotEmpty()) {
            for (chunk in ownClusters.toList().chunked(FaceCentroidCalculator.SQL_CHUNK_SIZE)) {
                val placeholders = chunk.joinToString(",") { "?" }
                db.rawQuery(
                    "SELECT face_id FROM not_person_feedback WHERE cluster_id IN ($placeholders)",
                    chunk.toTypedArray()
                ).use { c ->
                    while (c.moveToNext()) {
                        dismissedFaceIds.add(c.getString(0))
                    }
                }
            }
        }

        val dismissedOtherPersonIds = HashSet<String>()
        db.rawQuery(
            "SELECT person_a, person_b FROM dismissed_merge_pairs WHERE engine_id = ? AND (person_a = ? OR person_b = ?)",
            arrayOf(engineId, personId, personId)
        ).use { c ->
            while (c.moveToNext()) {
                val a = c.getString(0)
                val b = c.getString(1)
                dismissedOtherPersonIds.add(if (a == personId) b else a)
            }
        }

        val faceCountsByPerson = loadFaceCountsByPerson(db, engineId)

        val minDot = (1.0 - maxDistance).toFloat()
        val dim = personProto.centroid.size
        val pruneMaxDistance = (maxDistance + CLUSTER_PRUNE_MARGIN).coerceAtMost(0.95)
        val pruneMinDot = (1.0 - pruneMaxDistance).toFloat()
        val candidateClusterIds = ArrayList<String>()
        db.rawQuery(
            """
            SELECT cs.cluster_id, cs.avg, cp.person_id, COALESCE(p.entity_type, 'human')
            FROM cluster_summary cs
            LEFT JOIN cluster_person cp ON cs.cluster_id = cp.cluster_id AND cp.engine_id = cs.engine_id
            LEFT JOIN people p ON cp.person_id = p.person_id AND p.engine_id = cs.engine_id
            WHERE cs.engine_id = ?
            """.trimIndent(),
            arrayOf(engineId)
        ).use { c ->
            while (c.moveToNext()) {
                val cid = c.getString(0) ?: continue
                if (cid in ownClusters) continue
                val pid = if (c.isNull(2)) null else c.getString(2)
                if (pid == personId) continue
                if (pid != null && pid in dismissedOtherPersonIds) continue
                if (c.getString(3) == "pet") continue
                val rawAvg = runCatching { FaceClusterStore.decodeFloatArray(c.getBlob(1)) }.getOrNull() ?: continue
                if (rawAvg.size != dim) continue
                val normAvg = FaceClusterStore.normalize(rawAvg)
                if (bestPrototypeDot(personProto, normAvg) >= pruneMinDot) {
                    candidateClusterIds.add(cid)
                }
            }
        }

        val bestByMedia = LinkedHashMap<String, PersonReviewSuggestion>()
        fun processFaceRow(c: Cursor) {
            val faceId = c.getString(0) ?: return
            if (faceId in dismissedFaceIds) return
            val sourcePid = if (c.isNull(13)) null else c.getString(13)
            if (sourcePid == personId) return
            if (sourcePid != null && sourcePid in dismissedOtherPersonIds) return
            val mediaUri = c.getString(1) ?: return
            if (mediaUri in ownStillMediaUris) return
            val rawEmb = runCatching { FaceClusterStore.decodeFloatArray(c.getBlob(7)) }.getOrNull() ?: return
            if (rawEmb.size != dim) return
            val normEmb = FaceClusterStore.normalize(rawEmb)
            val dot = bestPrototypeDot(personProto, normEmb)
            if (dot < minDot) return
            val dist = (1f - dot).coerceAtLeast(0f)
            val existing = bestByMedia[mediaUri]
            if (existing != null && existing.distance <= dist) return

            val faceIndex = c.getInt(2)
            val clusterId = c.getString(12).orEmpty()
            val sourceName = c.getString(14).orEmpty()
            val storedFace = StoredFace(
                mediaUri = mediaUri,
                faceIndex = faceIndex,
                clusterId = clusterId,
                embedding = FaceSuggestionsPersistence.EMPTY_EMBEDDING,
                personId = sourcePid,
                boxLeft = c.getFloat(3),
                boxTop = c.getFloat(4),
                boxRight = c.getFloat(5),
                boxBottom = c.getFloat(6),
                confidence = c.getFloat(8),
                blurValue = c.getFloat(9),
                isSideways = c.getInt(10) != 0,
                engineId = engineId,
                modelVersion = c.getString(11).orEmpty()
            )
            bestByMedia[mediaUri] = PersonReviewSuggestion(
                personId = personId,
                face = storedFace,
                sourcePersonId = sourcePid,
                sourcePersonName = sourceName,
                sourcePersonFaceCount = if (sourcePid != null) (faceCountsByPerson[sourcePid] ?: 1) else 1,
                distance = dist
            )
        }

        if (candidateClusterIds.isNotEmpty()) {
            for (chunk in candidateClusterIds.chunked(FaceCentroidCalculator.SQL_CHUNK_SIZE)) {
                val placeholders = chunk.joinToString(",") { "?" }
                val sql = """
                    $BASE_FACE_SELECT
                    WHERE f.engine_id = ?
                      AND fc.cluster_id IN ($placeholders)
                      AND (cp.person_id IS NULL OR cp.person_id != ?)
                      AND COALESCE(p.entity_type, 'human') != 'pet'
                """.trimIndent()
                val args = Array(chunk.size + 2) { idx ->
                    when (idx) {
                        0 -> engineId
                        chunk.size + 1 -> personId
                        else -> chunk[idx - 1]
                    }
                }
                db.rawQuery(sql, args).use { c ->
                    while (c.moveToNext()) processFaceRow(c)
                }
            }
        }

        // Uncapped keyset-paginated scan for unsummarized faces (no OFFSET O(N^2), no 4,000 cap)
        var lastRowId = 0L
        while (true) {
            var rowsRead = 0
            db.rawQuery(
                """
                $BASE_FACE_SELECT_WITH_ROWID
                LEFT JOIN cluster_summary cs ON fc.cluster_id = cs.cluster_id AND cs.engine_id = f.engine_id
                WHERE f.engine_id = ?
                  AND cs.cluster_id IS NULL
                  AND (cp.person_id IS NULL OR cp.person_id != ?)
                  AND COALESCE(p.entity_type, 'human') != 'pet'
                  AND f.rowid > ?
                ORDER BY f.rowid ASC
                LIMIT $UNSUMMARIZED_PAGE_SIZE
                """.trimIndent(),
                arrayOf(engineId, personId, lastRowId.toString())
            ).use { c ->
                while (c.moveToNext()) {
                    rowsRead++
                    lastRowId = c.getLong(16)
                    processFaceRow(c)
                }
            }
            if (rowsRead < UNSUMMARIZED_PAGE_SIZE) break
        }

        val seenFaceKeys = HashSet<String>(bestByMedia.size * 2)
        val sortedAll = bestByMedia.values
            .sortedBy { it.distance }
            .filter { seenFaceKeys.add("${it.face.mediaUri}#${it.face.faceIndex}") }
        if (isDefaultDistance && FaceStoreEvents.currentFaceMembershipVersion() == v) {
            persistence.persistReviewSuggestions(engineId, personId, maxDistBits, sortedAll)
            cache.reviewSuggestionsCacheByPerson[cacheKey] = ReviewSuggestionsCacheEntry(v, engineId, maxDistBits, sortedAll)
        }
        return if (limit in 1 until sortedAll.size) sortedAll.take(limit) else sortedAll
    }

    private fun bestPrototypeDot(proto: PersonPrototypes, normVec: FloatArray): Float {
        var best = FaceCentroidCalculator.fastDot(proto.centroid, normVec)
        val protos = proto.prototypes
        if (protos.size > 1) {
            for (i in 1 until protos.size) {
                val d = FaceCentroidCalculator.fastDot(protos[i], normVec) - PROTO_MATCH_MARGIN
                best = max(best, d)
            }
        }
        return best
    }

    private fun loadFaceCountsByPerson(db: SQLiteDatabase, engineId: String): HashMap<String, Int> {
        val faceCountsByPerson = HashMap<String, Int>()
        db.rawQuery(
            """
            SELECT cp.person_id, COUNT(DISTINCT fc.face_id)
            FROM cluster_person cp
            JOIN face_clusters fc ON cp.cluster_id = fc.cluster_id
            WHERE cp.engine_id = ? AND fc.engine_id = ?
            GROUP BY cp.person_id
            """.trimIndent(),
            arrayOf(engineId, engineId)
        ).use { c ->
            while (c.moveToNext()) {
                faceCountsByPerson[c.getString(0)] = c.getInt(1)
            }
        }
        return faceCountsByPerson
    }

    companion object {
        private const val UNSUMMARIZED_PAGE_SIZE = 500
        private const val CLUSTER_PRUNE_MARGIN = 0.18
        private const val PROTO_MATCH_MARGIN = 0.025f

        private const val BASE_FACE_SELECT = """
            SELECT
                f.face_id,
                f.media_uri,
                f.face_index,
                f.box_left,
                f.box_top,
                f.box_right,
                f.box_bottom,
                f.embedding,
                f.score,
                f.blur,
                f.is_sideways,
                f.model_version,
                COALESCE(fc.cluster_id, ''),
                cp.person_id,
                COALESCE(p.display_name, ''),
                COALESCE(p.entity_type, 'human')
            FROM faces f
            LEFT JOIN face_clusters fc ON f.face_id = fc.face_id AND fc.engine_id = f.engine_id
            LEFT JOIN cluster_person cp ON fc.cluster_id = cp.cluster_id AND cp.engine_id = f.engine_id
            LEFT JOIN people p ON cp.person_id = p.person_id AND p.engine_id = f.engine_id
        """

        private const val BASE_FACE_SELECT_WITH_ROWID = """
            SELECT
                f.face_id,
                f.media_uri,
                f.face_index,
                f.box_left,
                f.box_top,
                f.box_right,
                f.box_bottom,
                f.embedding,
                f.score,
                f.blur,
                f.is_sideways,
                f.model_version,
                COALESCE(fc.cluster_id, ''),
                cp.person_id,
                COALESCE(p.display_name, ''),
                COALESCE(p.entity_type, 'human'),
                f.rowid
            FROM faces f
            LEFT JOIN face_clusters fc ON f.face_id = fc.face_id AND fc.engine_id = f.engine_id
            LEFT JOIN cluster_person cp ON fc.cluster_id = cp.cluster_id AND cp.engine_id = f.engine_id
            LEFT JOIN people p ON cp.person_id = p.person_id AND p.engine_id = f.engine_id
        """
    }
}
