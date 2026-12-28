package com.amresalehin.emregallery.people.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase

/**
 * Computes and caches Merge Suggestions across people and Review Suggestions for
 * individual people, including confirm/dismiss persistence.
 */
internal class FaceSuggestionsEngine(
    private val appContext: Context,
    private val readableDb: () -> SQLiteDatabase,
    private val writableDb: () -> SQLiteDatabase,
    private val cache: FaceClusterCache,
    private val queryDao: FacePeopleQueryDao,
    private val mutationDao: FacePersonMutationDao
) {
    internal fun defaultMergeMaxDistance(engineId: String): Double =
        FaceRecognitionSettings.recognitionDistance(appContext, engineId).toDouble() * 1.18

    internal fun defaultReviewMaxDistance(engineId: String): Double =
        (FaceRecognitionSettings.recognitionDistance(appContext, engineId).toDouble() * 1.32).coerceAtMost(0.78)

    /**
     * Computes L2-normalized centroids for [targetPersonIds], reading precomputed cluster summaries
     * first and automatically backfilling any person missing from `cluster_summary` (for example
     * after manual split/assign/create/undo) directly from `faces` embeddings.
     */
    private fun computePersonCentroids(
        engineId: String,
        targetPersonIds: Set<String>
    ): Map<String, FloatArray> {
        if (targetPersonIds.isEmpty()) return emptyMap()
        val sums = HashMap<String, FloatArray>(targetPersonIds.size * 2)
        val summarySql = """
            SELECT cp.person_id, cs.avg, cs.count
            FROM cluster_person cp
            JOIN cluster_summary cs ON cp.cluster_id = cs.cluster_id
            WHERE cp.engine_id = ? AND cs.engine_id = ?
        """.trimIndent()
        readableDb().rawQuery(summarySql, arrayOf(engineId, engineId)).use { c ->
            while (c.moveToNext()) {
                val pid = c.getString(0)
                if (pid !in targetPersonIds) continue
                val vec = FaceClusterStore.decodeFloatArray(c.getBlob(1))
                val weight = c.getInt(2).coerceAtLeast(1)
                if (vec.isEmpty()) continue
                val acc = sums[pid]
                if (acc == null) {
                    sums[pid] = FloatArray(vec.size) { i -> vec[i] * weight }
                } else if (acc.size == vec.size) {
                    for (i in acc.indices) acc[i] += vec[i] * weight
                }
            }
        }

        val missingIds = targetPersonIds.filterTo(HashSet()) { it !in sums }
        if (missingIds.isNotEmpty()) {
            val faceSql = """
                SELECT cp.person_id, f.embedding
                FROM cluster_person cp
                JOIN face_clusters fc ON cp.cluster_id = fc.cluster_id
                JOIN faces f ON fc.face_id = f.face_id
                WHERE cp.engine_id = ? AND fc.engine_id = ? AND f.engine_id = ?
            """.trimIndent()
            readableDb().rawQuery(faceSql, arrayOf(engineId, engineId, engineId)).use { c ->
                while (c.moveToNext()) {
                    val pid = c.getString(0)
                    if (pid !in missingIds) continue
                    val rawVec = FaceClusterStore.decodeFloatArray(c.getBlob(1))
                    if (rawVec.isEmpty()) continue
                    val normVec = FaceClusterStore.normalize(rawVec)
                    val acc = sums[pid]
                    if (acc == null) {
                        sums[pid] = normVec.copyOf()
                    } else if (acc.size == normVec.size) {
                        for (i in acc.indices) acc[i] += normVec[i]
                    }
                }
            }
        }

        val normalized = HashMap<String, FloatArray>(sums.size * 2)
        for ((pid, vec) in sums) {
            var sumSq = 0.0
            for (k in vec.indices) {
                val x = vec[k].toDouble()
                sumSq += x * x
            }
            val norm = kotlin.math.sqrt(sumSq).toFloat()
            if (norm > 1e-6f) {
                for (k in vec.indices) vec[k] /= norm
                normalized[pid] = vec
            }
        }
        return normalized
    }

    fun getCachedMergeSuggestions(
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ): List<MergeSuggestion>? {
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
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext),
        maxDistance: Double = defaultMergeMaxDistance(engineId),
        limit: Int = Int.MAX_VALUE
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
        val visible = queryDao.loadVisiblePeopleCached(engineId).filter { it.entityType != "pet" }
        if (visible.size < 2) {
            if (isDefaultQuery && FaceStoreEvents.currentVersion() == v) {
                cache.mergeSuggestionsCacheByEngine[engineId] = MergeSuggestionsCacheEntry(v, minFaces, maxDistBits, emptyList())
            }
            return emptyList()
        }
        val byId = visible.associateBy { it.id }

        val dismissed = HashSet<String>()
        readableDb().rawQuery(
            "SELECT person_a, person_b FROM dismissed_merge_pairs WHERE engine_id = ?",
            arrayOf(engineId)
        ).use { c ->
            while (c.moveToNext()) {
                dismissed.add("${c.getString(0)}\u0000${c.getString(1)}")
            }
        }

        val personCentroids = computePersonCentroids(engineId, byId.keys)
        val n = personCentroids.size
        if (n < 2) {
            if (isDefaultQuery && FaceStoreEvents.currentVersion() == v) {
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
                    // Prefer keeping named / higher-count person as target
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
        val sorted = suggestions.sortedBy { it.distance }
        if (isDefaultQuery && FaceStoreEvents.currentVersion() == v) {
            cache.mergeSuggestionsCacheByEngine[engineId] = MergeSuggestionsCacheEntry(v, minFaces, maxDistBits, sorted)
        }
        return if (limit in 1 until Int.MAX_VALUE) sorted.take(limit) else sorted
    }

    fun dismissMergeSuggestion(
        personAId: String,
        personBId: String,
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ) {
        val (a, b) = if (personAId <= personBId) personAId to personBId else personBId to personAId
        writableDb().insertWithOnConflict(
            "dismissed_merge_pairs",
            null,
            ContentValues().apply {
                put("person_a", a)
                put("person_b", b)
                put("engine_id", engineId)
            },
            SQLiteDatabase.CONFLICT_REPLACE
        )
        // Update cached suggestions in-place without triggering a full People reload storm
        val cached = cache.mergeSuggestionsCacheByEngine[engineId]
        if (cached != null) {
            val filtered = cached.items.filterNot { s ->
                (s.source.id == a && s.target.id == b) || (s.source.id == b && s.target.id == a)
            }
            cache.mergeSuggestionsCacheByEngine[engineId] = cached.copy(items = filtered)
        }
    }

    fun getCachedReviewSuggestionsForPerson(
        personId: String,
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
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

    /**
     * Finds candidate faces outside [personId] (including 1-face singletons and borderline matches)
     * that closely resemble [personId]'s centroid, excluding same-photo conflicts, pets,
     * dismissed review faces, dismissed merge pairs, and `not_person_feedback` rejections.
     */
    fun findReviewSuggestionsForPerson(
        personId: String,
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext),
        maxDistance: Double = defaultReviewMaxDistance(engineId),
        limit: Int = Int.MAX_VALUE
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
        }

        val personCentroid = computePersonCentroids(engineId, setOf(personId))[personId]
        if (personCentroid == null || personCentroid.isEmpty()) {
            if (isDefaultQuery && FaceStoreEvents.currentVersion() == v) {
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
                val uri = c.getString(0)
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
            db.rawQuery("SELECT face_id, cluster_id FROM not_person_feedback", null).use { c ->
                while (c.moveToNext()) {
                    if (c.getString(1) in ownClusters) {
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
        val bestByMedia = LinkedHashMap<String, PersonReviewSuggestion>()
        val sql = """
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
            WHERE f.engine_id = ?
              AND (cp.person_id IS NULL OR cp.person_id != ?)
              AND COALESCE(p.entity_type, 'human') != 'pet'
        """.trimIndent()

        db.rawQuery(sql, arrayOf(engineId, personId)).use { c ->
            while (c.moveToNext()) {
                val faceId = c.getString(0)
                if (faceId in dismissedFaceIds) continue
                val sourcePid = if (c.isNull(13)) null else c.getString(13)
                if (sourcePid != null && sourcePid in dismissedOtherPersonIds) continue
                val mediaUri = c.getString(1)
                if (mediaUri in ownStillMediaUris) continue
                val rawEmb = FaceClusterStore.decodeFloatArray(c.getBlob(7))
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
                    embedding = normEmb,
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

        val sorted = bestByMedia.values.sortedBy { it.distance }
        if (isDefaultQuery && FaceStoreEvents.currentVersion() == v) {
            cache.reviewSuggestionsCacheByPerson[cacheKey] = ReviewSuggestionsCacheEntry(v, engineId, maxDistBits, sorted)
        }
        return if (limit in 1 until Int.MAX_VALUE) sorted.take(limit) else sorted
    }

    fun confirmReviewSuggestion(
        personId: String,
        mediaUri: String,
        faceIndex: Int,
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ) {
        mutationDao.assignFaceToPerson(mediaUri, faceIndex, personId, engineId)
    }

    fun dismissReviewSuggestion(
        personId: String,
        mediaUri: String,
        faceIndex: Int,
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ) {
        val db = writableDb()
        val faceId = faceKey(engineId, mediaUri, faceIndex)
        db.beginTransaction()
        try {
            db.insertWithOnConflict(
                "dismissed_person_review_faces",
                null,
                ContentValues().apply {
                    put("person_id", personId)
                    put("face_id", faceId)
                    put("engine_id", engineId)
                    put("created_at", System.currentTimeMillis())
                },
                SQLiteDatabase.CONFLICT_REPLACE
            )
            db.rawQuery(
                "SELECT cluster_id FROM cluster_person WHERE person_id = ? AND engine_id = ?",
                arrayOf(personId, engineId)
            ).use { c ->
                while (c.moveToNext()) {
                    db.insertWithOnConflict(
                        "not_person_feedback",
                        null,
                        ContentValues().apply {
                            put("face_id", faceId)
                            put("cluster_id", c.getString(0))
                        },
                        SQLiteDatabase.CONFLICT_IGNORE
                    )
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        val cacheKey = "$engineId|$personId"
        val cached = cache.reviewSuggestionsCacheByPerson[cacheKey]
        if (cached != null) {
            val filtered = cached.items.filterNot {
                it.face.mediaUri == mediaUri && it.face.faceIndex == faceIndex
            }
            cache.reviewSuggestionsCacheByPerson[cacheKey] = cached.copy(items = filtered)
        }
    }

    // ---- Undo / Correction History ----

}
