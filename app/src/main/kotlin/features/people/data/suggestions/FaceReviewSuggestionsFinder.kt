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

/**
 * Computes and batch-precomputes per-person Review Suggestions using two-stage cluster-summary
 * pruning plus paginated unsummarized fallback scans.
 */
internal class FaceReviewSuggestionsFinder(
    private val readableDb: () -> SQLiteDatabase,
    private val cache: FaceClusterCache,
    private val queryDao: FacePeopleQueryDao,
    private val centroidCalculator: FaceCentroidCalculator,
    private val persistence: FaceSuggestionsPersistence,
    private val defaultReviewMaxDistance: (String) -> Double
) {
    fun getCachedReviewSuggestionsForPerson(
        personId: String,
        engineId: String
    ): List<PersonReviewSuggestion>? {
        val entry = cache.reviewSuggestionsCacheByPerson["$engineId|$personId"] ?: return null
        val v = FaceStoreEvents.currentVersion()
        val maxDistBits = defaultReviewMaxDistance(engineId).toBits()
        return if (entry.version == v && entry.engineId == engineId && entry.maxDistanceBits == maxDistBits) {
            entry.items
        } else {
            null
        }
    }

    fun precomputeReviewSuggestionsForEngine(
        engineId: String,
        maxPeople: Int = FaceSuggestionsPersistence.MAX_BATCH_PRECOMPUTE_PEOPLE
    ) {
        val visible = queryDao.loadVisiblePeopleCached(engineId)
            .filter { it.entityType != "pet" }
            .take(maxPeople)
        if (visible.isEmpty()) return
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

        for (person in toCompute) {
            runCatching {
                findReviewSuggestionsForPerson(
                    personId = person.id,
                    engineId = engineId,
                    maxDistance = maxDistance,
                    limit = Int.MAX_VALUE
                )
            }
        }
    }

    fun findReviewSuggestionsForPerson(
        personId: String,
        engineId: String,
        maxDistance: Double,
        limit: Int
    ): List<PersonReviewSuggestion> {
        val v = FaceStoreEvents.currentVersion()
        val maxDistBits = maxDistance.toBits()
        val cacheKey = "$engineId|$personId"
        val isDefaultQuery = limit == Int.MAX_VALUE && maxDistBits == defaultReviewMaxDistance(engineId).toBits()
        if (isDefaultQuery) {
            val cached = cache.reviewSuggestionsCacheByPerson[cacheKey]
            if (cached != null &&
                cached.version == v &&
                cached.engineId == engineId &&
                cached.maxDistanceBits == maxDistBits
            ) {
                return cached.items
            }
            val persisted = persistence.readPersistedReviewSuggestions(engineId, personId, maxDistBits)
            if (persisted != null) {
                if (FaceStoreEvents.currentVersion() == v) {
                    cache.reviewSuggestionsCacheByPerson[cacheKey] = ReviewSuggestionsCacheEntry(v, engineId, maxDistBits, persisted)
                }
                return persisted
            }
        }

        val personCentroid = centroidCalculator.computePersonCentroids(engineId, setOf(personId))[personId]
        if (personCentroid == null || personCentroid.isEmpty()) {
            if (isDefaultQuery && FaceStoreEvents.currentVersion() == v) {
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

        val minDot = (1.0 - maxDistance).toFloat()
        val dim = personCentroid.size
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
                var dot = 0f
                var k = 0
                while (k < dim) {
                    dot += personCentroid[k] * normAvg[k]
                    k++
                }
                if (dot >= pruneMinDot) {
                    candidateClusterIds.add(cid)
                }
            }
        }

        val bestByMedia = LinkedHashMap<String, PersonReviewSuggestion>()
        fun processFaceCursor(c: Cursor) {
            while (c.moveToNext()) {
                val faceId = c.getString(0) ?: continue
                if (faceId in dismissedFaceIds) continue
                val sourcePid = if (c.isNull(13)) null else c.getString(13)
                if (sourcePid == personId) continue
                if (sourcePid != null && sourcePid in dismissedOtherPersonIds) continue
                val mediaUri = c.getString(1) ?: continue
                if (mediaUri in ownStillMediaUris) continue
                val rawEmb = runCatching { FaceClusterStore.decodeFloatArray(c.getBlob(7)) }.getOrNull() ?: continue
                if (rawEmb.size != dim) continue
                val normEmb = FaceClusterStore.normalize(rawEmb)
                var dot = 0f
                var k = 0
                while (k < dim) {
                    dot += personCentroid[k] * normEmb[k]
                    k++
                }
                if (dot < minDot) continue
                val dist = (1f - dot).coerceAtLeast(0f)
                val existing = bestByMedia[mediaUri]
                if (existing != null && existing.distance <= dist) continue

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
        }

        val baseSelect = """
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
        """.trimIndent()

        if (candidateClusterIds.isNotEmpty()) {
            for (chunk in candidateClusterIds.chunked(FaceCentroidCalculator.SQL_CHUNK_SIZE)) {
                val placeholders = chunk.joinToString(",") { "?" }
                val sql = """
                    $baseSelect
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
                db.rawQuery(sql, args).use { c -> processFaceCursor(c) }
            }
        }

        val unsummarizedSql = """
            $baseSelect
            LEFT JOIN cluster_summary cs ON fc.cluster_id = cs.cluster_id AND cs.engine_id = f.engine_id
            WHERE f.engine_id = ?
              AND cs.cluster_id IS NULL
              AND (cp.person_id IS NULL OR cp.person_id != ?)
              AND COALESCE(p.entity_type, 'human') != 'pet'
            LIMIT $UNSUMMARIZED_PAGE_SIZE OFFSET ?
        """.trimIndent()
        var offset = 0
        while (offset < MAX_UNSUMMARIZED_SCAN) {
            var rowsRead = 0
            db.rawQuery(unsummarizedSql, arrayOf(engineId, personId, offset.toString())).use { c ->
                rowsRead = c.count
                processFaceCursor(c)
            }
            if (rowsRead < UNSUMMARIZED_PAGE_SIZE) break
            offset += UNSUMMARIZED_PAGE_SIZE
        }

        val cap = if (limit in 1 until Int.MAX_VALUE) limit else FaceSuggestionsPersistence.MAX_REVIEW_SUGGESTIONS_PER_PERSON
        val seenFaceKeys = HashSet<String>(bestByMedia.size * 2)
        val sorted = bestByMedia.values
            .sortedBy { it.distance }
            .filter { seenFaceKeys.add("${it.face.mediaUri}#${it.face.faceIndex}") }
            .take(cap)

        if (isDefaultQuery && FaceStoreEvents.currentVersion() == v) {
            persistence.persistReviewSuggestions(engineId, personId, maxDistBits, sorted)
            cache.reviewSuggestionsCacheByPerson[cacheKey] = ReviewSuggestionsCacheEntry(v, engineId, maxDistBits, sorted)
        }
        return sorted
    }

    companion object {
        private const val UNSUMMARIZED_PAGE_SIZE = 500
        private const val MAX_UNSUMMARIZED_SCAN = 4_000
        private const val CLUSTER_PRUNE_MARGIN = 0.18
    }
}
