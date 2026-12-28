package com.amresalehin.emre.people.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase

/**
 * Computes, persists, and caches Merge Suggestions across people and Review Suggestions for
 * individual people, including confirm/dismiss persistence.
 *
 * Precomputed suggestions are persisted in SQLite (`precomputed_merge_suggestions` and
 * `precomputed_review_suggestions`) after indexing/clustering and pruned in-place on merge,
 * confirm, or dismiss so opening the Merge tab or a person's Review tab is instant and never
 * triggers an O(N^2) or full-table BLOB scan on the UI path.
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
     * Returns true if precomputed merge suggestions for [engineId] are already persisted in SQLite
     * for the current `minFaces` and `defaultMergeMaxDistance` settings.
     */
    fun hasPersistedMergeSuggestions(
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ): Boolean {
        val minFaces = FaceRecognitionSettings.minGroupFaces(appContext, engineId)
        val maxDistBits = defaultMergeMaxDistance(engineId).toBits()
        val expected = "$minFaces|$maxDistBits"
        return runCatching {
            getFaceMeta(readableDb(), metaKey(engineId, META_MERGE_SUGGESTIONS)) == expected
        }.getOrDefault(false)
    }

    /**
     * Returns true if precomputed per-person review suggestions are already persisted in SQLite
     * for all visible human people in [engineId] (up to [MAX_BATCH_PRECOMPUTE_PEOPLE]).
     */
    fun hasPersistedReviewSuggestions(
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ): Boolean {
        return runCatching {
            val visible = queryDao.loadVisiblePeopleCached(engineId)
                .filter { it.entityType != "pet" }
                .take(MAX_BATCH_PRECOMPUTE_PEOPLE)
            if (visible.isEmpty()) return@runCatching true
            val maxDistBits = defaultReviewMaxDistance(engineId).toBits().toString()
            val readyIds = HashSet<String>()
            readableDb().rawQuery(
                "SELECT person_id FROM precomputed_review_meta WHERE engine_id = ? AND max_distance_bits = ?",
                arrayOf(engineId, maxDistBits)
            ).use { c ->
                while (c.moveToNext()) {
                    c.getString(0)?.let { readyIds.add(it) }
                }
            }
            visible.all { it.id in readyIds }
        }.getOrDefault(false)
    }

    /**
     * Warms persisted merge and per-person review suggestions from SQLite into memory in a single
     * fast pass (zero embedding BLOB reads) so opening the Merge tab or any person's Review tab
     * renders synchronously on the first frame.
     */
    fun warmPersistedSuggestionsIntoMemory(
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ) {
        val v = FaceStoreEvents.currentVersion()
        runCatching {
            val minFaces = FaceRecognitionSettings.minGroupFaces(appContext, engineId)
            val mergeDistBits = defaultMergeMaxDistance(engineId).toBits()
            val expectedMerge = "$minFaces|$mergeDistBits"
            if (cache.mergeSuggestionsCacheByEngine[engineId]?.version != v &&
                getFaceMeta(readableDb(), metaKey(engineId, META_MERGE_SUGGESTIONS)) == expectedMerge
            ) {
                val visible = queryDao.loadVisiblePeopleCached(engineId)
                val byId = visible.associateBy { it.id }
                val persistedMerges = readPersistedMergeSuggestions(engineId, minFaces, mergeDistBits, byId)
                if (persistedMerges != null && FaceStoreEvents.currentVersion() == v) {
                    cache.mergeSuggestionsCacheByEngine[engineId] =
                        MergeSuggestionsCacheEntry(v, minFaces, mergeDistBits, persistedMerges)
                }
            }
        }
        runCatching {
            val reviewDistBits = defaultReviewMaxDistance(engineId).toBits()
            val db = readableDb()
            val readyPeople = HashSet<String>()
            db.rawQuery(
                "SELECT person_id FROM precomputed_review_meta WHERE engine_id = ? AND max_distance_bits = ?",
                arrayOf(engineId, reviewDistBits.toString())
            ).use { c ->
                while (c.moveToNext()) {
                    c.getString(0)?.let { readyPeople.add(it) }
                }
            }
            if (readyPeople.isEmpty()) return@runCatching
            val grouped = HashMap<String, ArrayList<PersonReviewSuggestion>>(readyPeople.size)
            for (pid in readyPeople) {
                grouped[pid] = ArrayList()
            }
            val seenKeys = HashSet<String>()
            db.rawQuery(
                """
                SELECT
                    person_id,
                    media_uri,
                    face_index,
                    cluster_id,
                    source_person_id,
                    source_person_name,
                    source_person_face_count,
                    box_left,
                    box_top,
                    box_right,
                    box_bottom,
                    score,
                    blur,
                    is_sideways,
                    model_version,
                    distance
                FROM precomputed_review_suggestions
                WHERE engine_id = ?
                ORDER BY person_id ASC, distance ASC
                """.trimIndent(),
                arrayOf(engineId)
            ).use { c ->
                while (c.moveToNext()) {
                    val pid = c.getString(0) ?: continue
                    val list = grouped[pid] ?: continue
                    if (list.size >= MAX_REVIEW_SUGGESTIONS_PER_PERSON) continue
                    val mediaUri = c.getString(1) ?: continue
                    val faceIndex = c.getInt(2)
                    if (!seenKeys.add("$pid|$mediaUri#$faceIndex")) continue
                    val clusterId = c.getString(3).orEmpty()
                    val sourcePid = if (c.isNull(4)) null else c.getString(4)
                    val sourceName = c.getString(5).orEmpty()
                    val sourceFaceCount = c.getInt(6).coerceAtLeast(1)
                    val storedFace = StoredFace(
                        mediaUri = mediaUri,
                        faceIndex = faceIndex,
                        clusterId = clusterId,
                        embedding = EMPTY_EMBEDDING,
                        personId = sourcePid,
                        boxLeft = c.getFloat(7),
                        boxTop = c.getFloat(8),
                        boxRight = c.getFloat(9),
                        boxBottom = c.getFloat(10),
                        confidence = c.getFloat(11),
                        blurValue = c.getFloat(12),
                        isSideways = c.getInt(13) != 0,
                        engineId = engineId,
                        modelVersion = c.getString(14).orEmpty()
                    )
                    list.add(
                        PersonReviewSuggestion(
                            personId = pid,
                            face = storedFace,
                            sourcePersonId = sourcePid,
                            sourcePersonName = sourceName,
                            sourcePersonFaceCount = sourceFaceCount,
                            distance = c.getFloat(15).coerceAtLeast(0f)
                        )
                    )
                }
            }
            if (FaceStoreEvents.currentVersion() == v) {
                for ((pid, items) in grouped) {
                    val key = "$engineId|$pid"
                    cache.reviewSuggestionsCacheByPerson[key] =
                        ReviewSuggestionsCacheEntry(v, engineId, reviewDistBits, items)
                }
            }
        }
    }

    /**
     * Precomputes and persists both Merge Suggestions and per-person Review Suggestions for
     * [engineId] so the Merge tab and individual person Review tabs open with ready data.
     */
    fun precomputeAllSuggestions(
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ) {
        runCatching {
            findMergeSuggestions(engineId = engineId)
        }
        runCatching {
            precomputeReviewSuggestionsForEngine(engineId = engineId)
        }
    }

    /**
     * Computes L2-normalized centroids for [targetPersonIds], reading precomputed cluster summaries
     * first and backfilling any person missing from `cluster_summary` using bounded chunked queries
     * (never scanning the entire `faces` table).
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
                val pid = c.getString(0) ?: continue
                if (pid !in targetPersonIds) continue
                val vec = runCatching { FaceClusterStore.decodeFloatArray(c.getBlob(1)) }.getOrNull() ?: continue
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

        val missingIds = targetPersonIds.filter { it !in sums }
        if (missingIds.isNotEmpty()) {
            val db = readableDb()
            for (chunk in missingIds.chunked(SQL_CHUNK_SIZE)) {
                val placeholders = chunk.joinToString(",") { "?" }
                val faceSql = """
                    SELECT cp.person_id, f.embedding
                    FROM cluster_person cp
                    JOIN face_clusters fc ON cp.cluster_id = fc.cluster_id AND fc.engine_id = cp.engine_id
                    JOIN faces f ON fc.face_id = f.face_id AND f.engine_id = cp.engine_id
                    WHERE cp.engine_id = ? AND cp.person_id IN ($placeholders)
                """.trimIndent()
                val args = Array(chunk.size + 1) { idx -> if (idx == 0) engineId else chunk[idx - 1] }
                db.rawQuery(faceSql, args).use { c ->
                    while (c.moveToNext()) {
                        val pid = c.getString(0) ?: continue
                        val rawVec = runCatching { FaceClusterStore.decodeFloatArray(c.getBlob(1)) }.getOrNull() ?: continue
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

    private fun readPersistedMergeSuggestions(
        engineId: String,
        minFaces: Int,
        maxDistBits: Long,
        byId: Map<String, PersonSummary>
    ): List<MergeSuggestion>? {
        val db = readableDb()
        val expectedMeta = "$minFaces|$maxDistBits"
        if (getFaceMeta(db, metaKey(engineId, META_MERGE_SUGGESTIONS)) != expectedMeta) {
            return null
        }
        val out = ArrayList<MergeSuggestion>()
        val seenKeys = HashSet<String>()
        db.rawQuery(
            """
            SELECT source_person_id, target_person_id, distance
            FROM precomputed_merge_suggestions
            WHERE engine_id = ? AND min_faces = ? AND max_distance_bits = ?
            ORDER BY distance ASC
            LIMIT $MAX_PERSISTED_MERGE_SUGGESTIONS
            """.trimIndent(),
            arrayOf(engineId, minFaces.toString(), maxDistBits.toString())
        ).use { c ->
            while (c.moveToNext()) {
                val srcId = c.getString(0) ?: continue
                val tgtId = c.getString(1) ?: continue
                if (srcId == tgtId) continue
                val src = byId[srcId] ?: continue
                val tgt = byId[tgtId] ?: continue
                val dist = c.getFloat(2).coerceAtLeast(0f)
                val key = "${tgt.id}\u0000${src.id}"
                if (seenKeys.add(key)) {
                    out.add(MergeSuggestion(source = src, target = tgt, distance = dist))
                }
            }
        }
        return out
    }

    private fun persistMergeSuggestions(
        engineId: String,
        minFaces: Int,
        maxDistBits: Long,
        suggestions: List<MergeSuggestion>
    ) {
        runCatching {
            val db = writableDb()
            val now = System.currentTimeMillis()
            db.beginTransaction()
            try {
                db.delete("precomputed_merge_suggestions", "engine_id = ?", arrayOf(engineId))
                val toSave = suggestions.take(MAX_PERSISTED_MERGE_SUGGESTIONS)
                for (s in toSave) {
                    db.insertWithOnConflict(
                        "precomputed_merge_suggestions",
                        null,
                        ContentValues().apply {
                            put("engine_id", engineId)
                            put("source_person_id", s.source.id)
                            put("target_person_id", s.target.id)
                            put("distance", s.distance.toDouble())
                            put("min_faces", minFaces)
                            put("max_distance_bits", maxDistBits)
                            put("updated_at", now)
                        },
                        SQLiteDatabase.CONFLICT_REPLACE
                    )
                }
                setFaceMeta(db, metaKey(engineId, META_MERGE_SUGGESTIONS), "$minFaces|$maxDistBits")
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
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
                persistMergeSuggestions(engineId, minFaces, maxDistBits, emptyList())
                cache.mergeSuggestionsCacheByEngine[engineId] = MergeSuggestionsCacheEntry(v, minFaces, maxDistBits, emptyList())
            }
            return emptyList()
        }
        val byId = visible.associateBy { it.id }

        // Fast path: serve precomputed persisted merge suggestions from SQLite in ~1-2ms
        if (isDefaultQuery) {
            val persisted = readPersistedMergeSuggestions(engineId, minFaces, maxDistBits, byId)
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

        val personCentroids = computePersonCentroids(engineId, byId.keys)
        val n = personCentroids.size
        if (n < 2) {
            if (isDefaultQuery && FaceStoreEvents.currentVersion() == v) {
                persistMergeSuggestions(engineId, minFaces, maxDistBits, emptyList())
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
        val cap = if (limit in 1 until Int.MAX_VALUE) limit else MAX_PERSISTED_MERGE_SUGGESTIONS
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
        val seenKeys = HashSet<String>(suggestions.size * 2)
        val sorted = suggestions
            .sortedBy { it.distance }
            .filter { seenKeys.add("${it.target.id}\u0000${it.source.id}") }
            .take(cap)

        if (isDefaultQuery && FaceStoreEvents.currentVersion() == v) {
            persistMergeSuggestions(engineId, minFaces, maxDistBits, sorted)
            cache.mergeSuggestionsCacheByEngine[engineId] = MergeSuggestionsCacheEntry(v, minFaces, maxDistBits, sorted)
        }
        return sorted
    }

    fun dismissMergeSuggestion(
        personAId: String,
        personBId: String,
        engineId: String = FaceRecognitionSettings.getActiveEngine(appContext)
    ) {
        val (a, b) = if (personAId <= personBId) personAId to personBId else personBId to personAId
        val db = writableDb()
        db.beginTransaction()
        try {
            db.insertWithOnConflict(
                "dismissed_merge_pairs",
                null,
                ContentValues().apply {
                    put("person_a", a)
                    put("person_b", b)
                    put("engine_id", engineId)
                },
                SQLiteDatabase.CONFLICT_REPLACE
            )
            db.delete(
                "precomputed_merge_suggestions",
                "engine_id = ? AND ((source_person_id = ? AND target_person_id = ?) OR (source_person_id = ? AND target_person_id = ?))",
                arrayOf(engineId, a, b, b, a)
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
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

    private fun readPersistedReviewSuggestions(
        engineId: String,
        personId: String,
        maxDistBits: Long
    ): List<PersonReviewSuggestion>? {
        val db = readableDb()
        val readyBits = db.rawQuery(
            "SELECT max_distance_bits FROM precomputed_review_meta WHERE engine_id = ? AND person_id = ? LIMIT 1",
            arrayOf(engineId, personId)
        ).use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null }
        if (readyBits != maxDistBits) return null

        val out = ArrayList<PersonReviewSuggestion>()
        val seenKeys = HashSet<String>()
        db.rawQuery(
            """
            SELECT
                media_uri,
                face_index,
                cluster_id,
                source_person_id,
                source_person_name,
                source_person_face_count,
                box_left,
                box_top,
                box_right,
                box_bottom,
                score,
                blur,
                is_sideways,
                model_version,
                distance
            FROM precomputed_review_suggestions
            WHERE engine_id = ? AND person_id = ?
            ORDER BY distance ASC
            LIMIT $MAX_REVIEW_SUGGESTIONS_PER_PERSON
            """.trimIndent(),
            arrayOf(engineId, personId)
        ).use { c ->
            while (c.moveToNext()) {
                val mediaUri = c.getString(0) ?: continue
                val faceIndex = c.getInt(1)
                val key = "$mediaUri#$faceIndex"
                if (!seenKeys.add(key)) continue
                val clusterId = c.getString(2).orEmpty()
                val sourcePid = if (c.isNull(3)) null else c.getString(3)
                val sourceName = c.getString(4).orEmpty()
                val sourceFaceCount = c.getInt(5).coerceAtLeast(1)
                val storedFace = StoredFace(
                    mediaUri = mediaUri,
                    faceIndex = faceIndex,
                    clusterId = clusterId,
                    embedding = EMPTY_EMBEDDING,
                    personId = sourcePid,
                    boxLeft = c.getFloat(6),
                    boxTop = c.getFloat(7),
                    boxRight = c.getFloat(8),
                    boxBottom = c.getFloat(9),
                    confidence = c.getFloat(10),
                    blurValue = c.getFloat(11),
                    isSideways = c.getInt(12) != 0,
                    engineId = engineId,
                    modelVersion = c.getString(13).orEmpty()
                )
                out.add(
                    PersonReviewSuggestion(
                        personId = personId,
                        face = storedFace,
                        sourcePersonId = sourcePid,
                        sourcePersonName = sourceName,
                        sourcePersonFaceCount = sourceFaceCount,
                        distance = c.getFloat(14).coerceAtLeast(0f)
                    )
                )
            }
        }
        return out
    }

    private fun persistReviewSuggestions(
        engineId: String,
        personId: String,
        maxDistBits: Long,
        suggestions: List<PersonReviewSuggestion>
    ) {
        runCatching {
            val db = writableDb()
            val now = System.currentTimeMillis()
            db.beginTransaction()
            try {
                db.delete(
                    "precomputed_review_suggestions",
                    "engine_id = ? AND person_id = ?",
                    arrayOf(engineId, personId)
                )
                val toSave = suggestions.take(MAX_REVIEW_SUGGESTIONS_PER_PERSON)
                for (s in toSave) {
                    val f = s.face
                    val fid = faceKey(engineId, f.mediaUri, f.faceIndex)
                    db.insertWithOnConflict(
                        "precomputed_review_suggestions",
                        null,
                        ContentValues().apply {
                            put("engine_id", engineId)
                            put("person_id", personId)
                            put("face_id", fid)
                            put("media_uri", f.mediaUri)
                            put("face_index", f.faceIndex)
                            put("cluster_id", f.clusterId)
                            if (s.sourcePersonId != null) put("source_person_id", s.sourcePersonId) else putNull("source_person_id")
                            put("source_person_name", s.sourcePersonName)
                            put("source_person_face_count", s.sourcePersonFaceCount)
                            put("box_left", f.boxLeft.toDouble())
                            put("box_top", f.boxTop.toDouble())
                            put("box_right", f.boxRight.toDouble())
                            put("box_bottom", f.boxBottom.toDouble())
                            put("score", f.confidence.toDouble())
                            put("blur", f.blurValue.toDouble())
                            put("is_sideways", if (f.isSideways) 1 else 0)
                            put("model_version", f.modelVersion)
                            put("distance", s.distance.toDouble())
                            put("updated_at", now)
                        },
                        SQLiteDatabase.CONFLICT_REPLACE
                    )
                }
                db.insertWithOnConflict(
                    "precomputed_review_meta",
                    null,
                    ContentValues().apply {
                        put("engine_id", engineId)
                        put("person_id", personId)
                        put("max_distance_bits", maxDistBits)
                        put("updated_at", now)
                    },
                    SQLiteDatabase.CONFLICT_REPLACE
                )
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
    }

    /**
     * Batch-precomputes review suggestions for visible human people in [engineId] so opening any
     * person's detail screen serves precomputed suggestions immediately from SQLite.
     */
    private fun precomputeReviewSuggestionsForEngine(
        engineId: String,
        maxPeople: Int = MAX_BATCH_PRECOMPUTE_PEOPLE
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
                    maxDistance = maxDistance
                )
            }
        }
    }

    /**
     * Finds candidate faces outside [personId] (including 1-face singletons and borderline matches)
     * that closely resemble [personId]'s centroid, excluding same-photo conflicts, pets,
     * dismissed review faces, dismissed merge pairs, and `not_person_feedback` rejections.
     *
     * Uses persisted precomputed results when available, and otherwise prunes candidate clusters via
     * `cluster_summary` before reading face embeddings so large libraries never OOM or freeze.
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
            // Fast path: serve precomputed persisted review suggestions from SQLite (<1ms, 0 BLOBs)
            val persisted = readPersistedReviewSuggestions(engineId, personId, maxDistBits)
            if (persisted != null) {
                if (FaceStoreEvents.currentVersion() == v) {
                    cache.reviewSuggestionsCacheByPerson[cacheKey] = ReviewSuggestionsCacheEntry(v, engineId, maxDistBits, persisted)
                }
                return persisted
            }
        }

        val personCentroid = computePersonCentroids(engineId, setOf(personId))[personId]
        if (personCentroid == null || personCentroid.isEmpty()) {
            if (isDefaultQuery && FaceStoreEvents.currentVersion() == v) {
                persistReviewSuggestions(engineId, personId, maxDistBits, emptyList())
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
            for (chunk in ownClusters.toList().chunked(SQL_CHUNK_SIZE)) {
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
        // Stage 1: Prune candidate clusters via cluster_summary (1 row per cluster instead of scanning all faces)
        val pruneMaxDistance = (maxDistance + CLUSTER_PRUNE_MARGIN).coerceAtMost(0.95)
        val pruneMinDot = (1.0 - pruneMaxDistance).toFloat()
        val candidateClusterIds = ArrayList<String>()
        var summarizedClusterCount = 0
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
                summarizedClusterCount++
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
        fun processFaceCursor(c: android.database.Cursor) {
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
                    embedding = EMPTY_EMBEDDING,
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

        // Stage 2A: Query faces ONLY in candidate clusters (chunked to stay well under SQLite CursorWindow limits)
        if (candidateClusterIds.isNotEmpty()) {
            for (chunk in candidateClusterIds.chunked(SQL_CHUNK_SIZE)) {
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

        // Stage 2B: Also check faces missing from cluster_summary (e.g., manual splits/unassigned faces), paginated safely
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

        val cap = if (limit in 1 until Int.MAX_VALUE) limit else MAX_REVIEW_SUGGESTIONS_PER_PERSON
        val seenFaceKeys = HashSet<String>(bestByMedia.size * 2)
        val sorted = bestByMedia.values
            .sortedBy { it.distance }
            .filter { seenFaceKeys.add("${it.face.mediaUri}#${it.face.faceIndex}") }
            .take(cap)

        if (isDefaultQuery && FaceStoreEvents.currentVersion() == v) {
            persistReviewSuggestions(engineId, personId, maxDistBits, sorted)
            cache.reviewSuggestionsCacheByPerson[cacheKey] = ReviewSuggestionsCacheEntry(v, engineId, maxDistBits, sorted)
        }
        return sorted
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
            db.delete(
                "precomputed_review_suggestions",
                "engine_id = ? AND person_id = ? AND face_id = ?",
                arrayOf(engineId, personId, faceId)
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

    companion object {
        private const val META_MERGE_SUGGESTIONS = "merge_suggestions_meta"
        private const val MAX_PERSISTED_MERGE_SUGGESTIONS = 500
        private const val MAX_REVIEW_SUGGESTIONS_PER_PERSON = 120
        private const val MAX_BATCH_PRECOMPUTE_PEOPLE = 500
        private const val SQL_CHUNK_SIZE = 100
        private const val UNSUMMARIZED_PAGE_SIZE = 500
        private const val MAX_UNSUMMARIZED_SCAN = 4_000
        private const val CLUSTER_PRUNE_MARGIN = 0.18
        private val EMPTY_EMBEDDING = FloatArray(0)
    }
}
